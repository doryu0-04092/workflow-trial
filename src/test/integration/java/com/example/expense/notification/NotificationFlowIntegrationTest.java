/*
 * 役割: 承認と却下の知らせと知らせ直しを、受け口から H2 のデータベースまでつないで確かめる(T-1b)。
 * 存在理由: 中身と宛先、送る順と数、時刻を進めた知らせ直し、失敗しても承認と却下が成立すること、記録を確かめるため。
 */
package com.example.expense.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.example.expense.mail.Mail;
import com.example.expense.mail.SendResult;
import com.example.expense.repository.NotificationRepository;
import com.example.expense.repository.UserRepository;
import com.example.expense.service.JobService;
import com.example.expense.support.ApiClient;
import com.example.expense.support.FakeMailSender;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 知らせの流れ。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class NotificationFlowIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FakeMailSender mail;

    @Autowired
    private JobService job;

    @MockitoSpyBean
    private NotificationRepository notifications;

    /** 時計は偽物にして、テストから時刻を進める。 */
    @MockitoBean
    private Clock clock;

    private volatile Instant now;

    private record Person(String name, long id, ApiClient client) {
    }

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM notifications");
        mail.reset();
        now = Instant.parse("2030-03-01T00:03:00Z");
        when(clock.instant()).thenAnswer(call -> now);
    }

    private Person person(boolean applicant, boolean approver) throws Exception {
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.account(name, password, applicant, approver));
        ApiClient client = new ApiClient(mockMvc);
        client.login(name, password);
        client.fetchToken();
        return new Person(name, users.findByLoginName(name).orElseThrow().id(), client);
    }

    private static long apply(Person person, String content) throws Exception {
        MvcResult result = person.client().send(person.client().postWithToken("/api/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":4321,\"content\":\"" + content + "\"}"));
        assertEquals(201, result.getResponse().getStatus());
        return ((Number) JsonPath.read(body(result), "$.id")).longValue();
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static MvcResult handle(Person person, long id, String action) throws Exception {
        return person.client().send(person.client().postWithToken("/api/applications/" + id + "/" + action));
    }

    private Map<String, Object> notification(long id) {
        return jdbc.queryForMap("SELECT * FROM notifications WHERE application_id = ?", id);
    }

    private int count(long id) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE application_id = ?", Integer.class, id);
    }

    private Instant nextSendAt(long id) {
        return jdbc.queryForObject("SELECT next_send_at FROM notifications WHERE application_id = ?",
                OffsetDateTime.class, id).toInstant();
    }

    /** 承認と却下で知らせが1件でき、決めた中身が、確定したあと(トランザクションの外)で送られる。 */
    @Test
    void approveAndRejectSendOneNotificationEach() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);

        for (String[] action : new String[][] {{"approve", "承認"}, {"reject", "却下"}}) {
            mail.reset();
            long id = apply(me, "交通費 <b>");
            List<Object> seen = new ArrayList<>();
            mail.respondWith(sent -> {
                seen.add(jdbc.queryForObject("SELECT status FROM applications WHERE id = ?", String.class, id));
                return SendResult.success();
            });

            assertEquals(200, handle(approver, id, action[0]).getResponse().getStatus());

            assertEquals(1, count(id));
            assertEquals("SENT", notification(id).get("status"));
            assertEquals(1, notification(id).get("send_count"));
            assertNull(notification(id).get("next_send_at"));
            Mail sent = mail.sent().get(0);
            assertEquals(1, mail.sent().size());
            assertEquals("経費の申請の結果", sent.subject());
            assertEquals("経費の申請の結果をお知らせします。\n\n申請の番号: " + id
                    + "\n申請者: 表示の名前 " + me.name() + "（番号 " + me.id() + "）"
                    + "\n金額: 4321円\n内容: 交通費 <b>\n結果: " + action[1]
                    + "\n扱った承認者: 表示の名前 " + approver.name() + "（番号 " + approver.id() + "）"
                    + "\n扱った日時: 2030-03-01 09:03（日本時間）\n", sent.text());
            assertEquals(List.of(false), mail.inTransaction());
            assertEquals(1, seen.size());
            assertTrue(!"PENDING".equals(seen.get(0)));

            // あとになった側の操作では、知らせは増えず、送られない
            assertEquals(404, handle(approver, id, action[0]).getResponse().getStatus());
            assertEquals(1, count(id));
            assertEquals(1, mail.sent().size());
        }
    }

    /**
     * 申請の内容の改行などは、知らせの本文では空白になって1行になり、保存した内容と詳細の応答は変わらないことを確かめる。
     */
    @Test
    void contentBreaksBecomeSpacesOnlyInMail() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        // 送る JSON の中の書き方(\n など)なので、バックスラッシュを2つ重ねる
        long id = apply(me, "a\\r\\n結果: 却下\\u0085b\\u2028c\\u2029d");
        String content = "a\r\n結果: 却下\u0085b\u2028c\u2029d";

        assertEquals(200, handle(approver, id, "approve").getResponse().getStatus());

        List<String> lines = List.of(mail.sent().get(0).text().split("\\R"));
        assertEquals(9, lines.size());
        assertEquals("内容: a  結果: 却下 b c d", lines.get(5));
        assertEquals("結果: 承認", lines.get(6));
        assertEquals(content,
                jdbc.queryForObject("SELECT content FROM applications WHERE id = ?", String.class, id));
        MvcResult detail = me.client().send(get("/api/applications/" + id));
        assertEquals(content, JsonPath.read(body(detail), "$.content"));
    }

    /** 送れなくても、例外でも、承認は成立して 200 になり、知らせは次の区切りで未送信のまま残る。 */
    @Test
    void sendFailureStillSucceeds() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        long first = apply(me, "a");
        long second = apply(me, "a");

        mail.respondWith(sent -> SendResult.failure(403, "validation_error"));
        assertEquals(200, handle(approver, first, "approve").getResponse().getStatus());
        mail.respondWith(sent -> {
            throw new IllegalStateException();
        });
        assertEquals(200, handle(approver, second, "reject").getResponse().getStatus());

        for (long id : new long[] {first, second}) {
            assertEquals("UNSENT", notification(id).get("status"));
            assertEquals(1, notification(id).get("send_count"));
            assertEquals(Instant.parse("2030-03-01T00:10:00Z"), nextSendAt(id));
        }
        assertEquals("REJECTED",
                jdbc.queryForObject("SELECT status FROM applications WHERE id = ?", String.class, second));
    }

    /** 送った結果の記録が失敗しても 200 で、申請は戻らず、知らせは未送信のまま残る。 */
    @Test
    void recordingFailureStillSucceeds() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        long id = apply(me, "a");
        doThrow(new DataAccessResourceFailureException("x")).when(notifications).markSent(anyLong());

        assertEquals(200, handle(approver, id, "approve").getResponse().getStatus());

        assertEquals("UNSENT", notification(id).get("status"));
        assertEquals(0, notification(id).get("send_count"));
        assertEquals("APPROVED",
                jdbc.queryForObject("SELECT status FROM applications WHERE id = ?", String.class, id));
    }

    /**
     * 未送信が7件あるとき、次の承認では、その知らせと、古いものから5件だけを送る。
     * 次に送る時刻が今より後のものは送らず、今ちょうどのものは送る。
     */
    @Test
    void sendsUpToFiveOldestDueWithNewOne() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        mail.respondWith(sent -> SendResult.failure(500, "x"));
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            long id = apply(me, "old-" + i);
            // 扱った日時が、番号の順と逆になるようにする
            now = Instant.parse("2030-03-01T00:03:00Z").minusSeconds(i);
            handle(approver, id, "approve");
            ids.add(id);
        }
        jdbc.update("UPDATE notifications SET next_send_at = TIMESTAMP WITH TIME ZONE '2030-03-01 00:10:00+00'");
        // いちばん古いものは、まだ時刻が来ていない
        jdbc.update("UPDATE notifications SET next_send_at = TIMESTAMP WITH TIME ZONE '2030-03-01 00:20:00+00'"
                + " WHERE application_id = ?", ids.get(6));
        now = Instant.parse("2030-03-01T00:10:00Z");
        long latest = apply(me, "latest");
        mail.reset();

        handle(approver, latest, "approve");

        assertEquals(List.of("latest", "old-5", "old-4", "old-3", "old-2", "old-1"),
                mail.sent().stream().map(sent -> sent.text().lines()
                        .filter(line -> line.startsWith("内容: ")).findFirst().orElseThrow().substring(4)).toList());
        assertEquals("UNSENT", notification(ids.get(0)).get("status"));
        assertEquals(1, notification(ids.get(0)).get("send_count"));
        assertEquals("UNSENT", notification(ids.get(6)).get("status"));
    }

    /** 時計を10分ずつ進めて、7回目まで送り、7回目の失敗で「送れない」になり、そのあとは送らない。 */
    @Test
    void retriesEveryTenMinutesUntilSeventhFailure() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        long id = apply(me, "a");
        mail.respondWith(sent -> SendResult.failure(500, "x"));
        handle(approver, id, "approve");

        for (int attempt = 2; attempt <= 7; attempt++) {
            Instant due = nextSendAt(id);
            now = due.minusSeconds(1);
            job.run();
            assertEquals(attempt - 1, mail.sent().size(), "時刻の前は送らない");
            now = due;
            job.run();
            assertEquals(attempt, mail.sent().size());
            assertEquals(attempt, notification(id).get("send_count"));
            assertEquals(attempt < 7 ? "UNSENT" : "FAILED", notification(id).get("status"));
        }
        assertNull(notification(id).get("next_send_at"));
        now = now.plusSeconds(3600);
        job.run();
        assertEquals(7, mail.sent().size());
        assertEquals(7, notification(id).get("send_count"));
    }

    /**
     * 送れた、送れなかった、送れないにした、の記録に、申請と人の番号、結果、扱った日時が残り、
     * 表示の名前、メールアドレス、金額、申請の内容、例外の文が出ないことを確かめる。
     */
    @Test
    void logsResultsWithoutAddressOrContent(CapturedOutput output) throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        long good = apply(me, "secret-content");
        handle(approver, good, "approve");
        long bad = apply(me, "secret-content");
        mail.respondWith(sent -> {
            throw new IllegalStateException("失敗 " + me.name() + "@example.com secret-content");
        });
        handle(approver, bad, "approve");
        long record = apply(me, "secret-content");
        doThrow(new DataAccessResourceFailureException(me.name() + "@example.com secret-content"))
                .when(notifications).markNotSent(org.mockito.ArgumentMatchers.eq(record),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt());
        handle(approver, record, "reject");
        jdbc.update("UPDATE notifications SET send_count = 6 WHERE application_id = ?", bad);
        now = Instant.parse("2030-03-01T01:00:00Z");
        job.run();

        String log = output.getOut();
        String people = " 申請者=" + me.id() + " 扱った承認者=" + approver.id();
        String at = " 扱った日時=2030-03-01 09:03";
        String approved = people + " 結果=承認" + at;
        assertTrue(log.contains("操作=知らせを送れた 利用する人=" + approver.id() + " 申請=" + good + approved));
        assertTrue(log.contains("操作=知らせを送れなかった 利用する人=" + approver.id() + " 申請=" + bad + approved
                + " 状態コード=なし 種類=IllegalStateException"));
        assertTrue(log.contains("操作=知らせを送れなかった 利用する人=" + approver.id() + " 申請=" + record
                + people + " 結果=却下" + at));
        assertTrue(log.contains("操作=知らせを送れなかった 利用する人=番号なし(ジョブ) 申請=" + bad + approved));
        assertTrue(log.contains("操作=知らせを送れないにした 利用する人=番号なし(ジョブ) 申請=" + bad + approved));
        assertTrue(log.contains("予期しないエラー"));
        // 表示の名前には、ログインの名前が入っている
        for (String secret : List.of("表示の名前", me.name(), approver.name(), "@example.com", "secret-content",
                "4321円")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
        // 金額は「円」を付けない形でも、知らせの記録の行に出ない
        // 行の頭の時刻やプロセスの番号は、数に入れない
        assertTrue(log.lines().filter(line -> line.contains("操作=知らせを"))
                .noneMatch(line -> line.substring(line.indexOf("操作=")).contains("4321")));
    }
}
