/*
 * 役割: E2E テストの「通し」(テスト計画書の T-3)のうち、知らせと知らせ直しの分。本物のサーバーに HTTP で送り、
 * 本物の PostgreSQL を直接読む。メール送信は偽の部品を使う。
 * 存在理由: 知らせの記録が申請の更新とまとめて確定すること、送れなくても成立すること、知らせ直しを確かめるため。
 */
package com.example.expense.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.example.expense.mail.SendResult;
import com.example.expense.repository.UserRepository;
import com.example.expense.service.JobService;
import com.example.expense.support.FakeMailSender;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

/** 知らせの通し。 */
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
@ExtendWith(OutputCaptureExtension.class)
class NotificationFlowIT {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private FakeMailSender mail;

    @Autowired
    private JobService job;

    /** 時計は偽物にして、テストから時刻を進める。 */
    @MockitoBean
    private Clock clock;

    private volatile Instant now;

    /** Cookie と CSRF トークンを覚えて送る。 */
    private final class Browser {

        private final HttpClient client = HttpClient.newHttpClient();

        private String cookie;

        private String token;

        private HttpResponse<String> send(String method, String path, String body)
                throws IOException, InterruptedException {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .method(method, body == null
                            ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body))
                    .header("Content-Type", "application/json");
            if (cookie != null) {
                request.header("Cookie", cookie);
            }
            if (token != null) {
                request.header("X-CSRF-TOKEN", token);
            }
            HttpResponse<String> response =
                    client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            response.headers().allValues("Set-Cookie").stream()
                    .filter(value -> value.startsWith("SESSION="))
                    .forEach(value -> cookie = value.substring(0, value.indexOf(';')));
            return response;
        }

        private void fetchToken() throws IOException, InterruptedException {
            token = JsonPath.read(send("GET", "/api/csrf-token", null).body(), "$.token");
        }
    }

    /** ほかのテストの知らせを片付けて、時刻と偽の部品を初めに戻す。 */
    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM notifications");
        mail.reset();
        now = Instant.parse("2030-03-01T00:03:00Z");
        when(clock.instant()).thenAnswer(call -> now);
    }

    /** 役割を指定した人を入れて、ログインし、CSRF トークンを受け取る。 */
    private Browser person(boolean applicant, boolean approver) throws Exception {
        Browser browser = new Browser();
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.account(name, password, applicant, approver));
        browser.fetchToken();
        assertEquals(200, browser.send("POST", "/api/login", JsonMapper.shared()
                .writeValueAsString(Map.of("loginName", name, "password", password))).statusCode());
        browser.fetchToken();
        return browser;
    }

    private static long apply(Browser browser) throws Exception {
        HttpResponse<String> response =
                browser.send("POST", "/api/applications", "{\"amount\":1,\"content\":\"secret-content\"}");
        assertEquals(201, response.statusCode(), response.body());
        return ((Number) JsonPath.read(response.body(), "$.id")).longValue();
    }

    private static HttpResponse<String> handle(Browser browser, long id, String action) throws Exception {
        return browser.send("POST", "/api/applications/" + id + "/" + action, null);
    }

    private int count(long id) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE application_id = ?", Integer.class, id);
    }

    private Map<String, Object> notification(long id) {
        return jdbc.queryForMap("SELECT * FROM notifications WHERE application_id = ?", id);
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM applications WHERE id = ?", String.class, id);
    }

    /**
     * 承認と却下で知らせが1件できて送られ、本文に申請と人の番号があり、記録にも同じ番号が出て、
     * 表示の名前、メールアドレス、内容が出ないことを確かめる。
     */
    @Test
    void approveAndRejectSendNotification(CapturedOutput output) throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);

        for (String action : new String[] {"approve", "reject"}) {
            mail.reset();
            long id = apply(me);

            assertEquals(200, handle(approver, id, action).statusCode());

            assertEquals(1, count(id));
            assertEquals("SENT", notification(id).get("status"));
            assertEquals(1, mail.sent().size());
            Map<String, Object> people = jdbc.queryForMap(
                    "SELECT applicant_id, handled_by FROM applications WHERE id = ?", id);
            String text = mail.sent().get(0).text();
            assertTrue(text.contains("\n申請の番号: " + id + "\n申請者: 表示の名前 "), text);
            assertTrue(text.contains("（番号 " + people.get("applicant_id") + "）\n金額: 1円\n"), text);
            assertTrue(text.contains("（番号 " + people.get("handled_by") + "）\n扱った日時: 2030-03-01 09:03"), text);
            assertTrue(output.getAll().contains("操作=知らせを送れた 利用する人=" + people.get("handled_by")
                    + " 申請=" + id + " 申請者=" + people.get("applicant_id")
                    + " 扱った承認者=" + people.get("handled_by")
                    + " 結果=" + (action.equals("approve") ? "承認" : "却下")
                    + " 扱った日時=2030-03-01 09:03"));
        }
        assertFalse(output.getAll().contains("表示の名前"));
        assertFalse(output.getAll().contains("secret-content"));
        assertFalse(output.getAll().contains("@example.com"));
    }

    /** 1回目が失敗しても承認は成立し、次の区切りのジョブで送れることを確かめる。 */
    @Test
    void failsOnceThenSentByJob() throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);
        long id = apply(me);
        mail.respondWith(sent -> SendResult.failure(500, "x"));

        assertEquals(200, handle(approver, id, "approve").statusCode());
        assertEquals("UNSENT", notification(id).get("status"));
        mail.reset();
        now = Instant.parse("2030-03-01T00:09:59Z");
        job.run();
        assertEquals(0, mail.sent().size());
        now = Instant.parse("2030-03-01T00:10:00Z");
        job.run();

        assertEquals(1, mail.sent().size());
        assertEquals("SENT", notification(id).get("status"));
        assertEquals(2, notification(id).get("send_count"));
    }

    /** 知らせの記録が失敗したら、申請は申請中のままになることを確かめる(先に同じ申請の知らせを入れて失敗させる)。 */
    @Test
    void recordFailureRollsBackDecision() throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);
        long id = apply(me);
        jdbc.update("INSERT INTO notifications (application_id, status, next_send_at)"
                + " VALUES (?, 'UNSENT', CURRENT_TIMESTAMP + INTERVAL '1000 days')", id);
        Map<String, Object> before = notification(id);

        assertEquals(500, handle(approver, id, "approve").statusCode());

        assertEquals("PENDING", status(id));
        assertEquals(before, notification(id));
        assertEquals(0, mail.sent().size());
    }

    /** 2人の承認者が同時に扱っても、知らせは1件で、送るのも1回になることを確かめる。 */
    @Test
    void concurrentDecisionsMakeOneNotification() throws Exception {
        Browser me = person(true, false);
        Browser first = person(false, true);
        Browser second = person(false, true);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 10; round++) {
                mail.reset();
                long id = apply(me);
                CyclicBarrier start = new CyclicBarrier(2);
                Future<HttpResponse<String>> one = executor.submit(() -> {
                    start.await();
                    return handle(first, id, "approve");
                });
                Future<HttpResponse<String>> two = executor.submit(() -> {
                    start.await();
                    return handle(second, id, "reject");
                });
                assertEquals(200 + 404, one.get().statusCode() + two.get().statusCode());
                assertEquals(1, count(id));
                assertEquals(1, mail.sent().size());
            }
        }
    }
}
