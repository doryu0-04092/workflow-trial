/*
 * 役割: E2E テストの「通し」(テスト計画書の T-3)のうち、経費の申請の分。本物のサーバーに HTTP で送り、本物の PostgreSQL を直接読む。
 * 存在理由: 申請、自分の一覧、詳細と、拒む操作が、本物の動きで仕様のとおりになり、応答、表、記録が食い違わないことを確かめるため。
 */
package com.example.expense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

/** 申請の通し。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
@ExtendWith(OutputCaptureExtension.class)
class ApplicationFlowIT {

    private static final String PENDING_PATH = "/api/applications/pending";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    /** Cookie と合言葉を覚えて送る。Secure の Cookie は http では自動で送られないので、自分で付ける。 */
    private final class Browser {

        private final HttpClient client = HttpClient.newHttpClient();

        private String cookie;

        private String token;

        private long userId;

        private String name;

        /** 覚えている Cookie と合言葉を付けて送り、返った Cookie を覚える。 */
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

        /** GET で送る。 */
        private HttpResponse<String> get(String path) throws IOException, InterruptedException {
            return send("GET", path, null);
        }

        /** 申請を送る。 */
        private HttpResponse<String> apply(String json) throws IOException, InterruptedException {
            return send("POST", "/api/applications", json);
        }

        /** 合言葉を受け取って覚える。 */
        private void fetchToken() throws IOException, InterruptedException {
            token = JsonPath.read(get("/api/csrf-token").body(), "$.token");
        }
    }

    /** 役割を指定した人を入れて、ログインし、合言葉を受け取る。 */
    private Browser person(boolean applicant, boolean approver) throws Exception {
        Browser browser = new Browser();
        browser.name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.account(browser.name, password, applicant, approver));
        browser.userId = users.findByLoginName(browser.name).orElseThrow().id();
        browser.fetchToken();
        assertEquals(200, browser.send("POST", "/api/login", JsonMapper.shared()
                .writeValueAsString(Map.of("loginName", browser.name, "password", password))).statusCode());
        browser.fetchToken();
        return browser;
    }

    /** その申請者の申請の行の数。 */
    private int count(long applicantId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM applications WHERE applicant_id = ?", Integer.class, applicantId);
    }

    /** 申請して、番号を返す。 */
    private static long id(HttpResponse<String> response) {
        assertEquals(201, response.statusCode(), response.body());
        return ((Number) JsonPath.read(response.body(), "$.id")).longValue();
    }

    /** 申請から一覧と詳細まで通り、応答と表と記録が合うことを確かめる。 */
    @Test
    void applyListAndDetail(CapturedOutput output) throws Exception {
        Browser me = person(true, true);
        Browser other = person(true, false);
        Browser approver = person(false, true);
        assertEquals("[]", me.get("/api/applications/mine").body());

        long first = id(me.apply("{\"amount\":1,\"content\":\" 　secret-content \"}"));
        long others = id(other.apply("{\"amount\":2,\"content\":\"他人\"}"));
        long second = id(me.apply("{\"amount\":1000000,\"content\":\"" + "\uD842\uDFB7".repeat(200) + "\"}"));
        jdbc.update("UPDATE applications SET status = 'APPROVED', handled_by = ?, handled_at = ? WHERE id = ?",
                approver.userId, OffsetDateTime.of(2030, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC), first);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", first);
        assertEquals(me.userId, row.get("applicant_id"));
        assertEquals(" 　secret-content ", row.get("content"));
        HttpResponse<String> mine = me.get("/api/applications/mine");
        assertEquals(List.of(second, first), JsonPath.<List<Number>>read(mine.body(), "$[*].id").stream()
                .map(Number::longValue).toList());
        assertNull(JsonPath.read(mine.body(), "$[0].handledAt"));
        assertEquals("2030-01-02T03:04:05Z", JsonPath.read(mine.body(), "$[1].handledAt"));
        HttpResponse<String> detail = me.get("/api/applications/" + first);
        assertEquals(200, detail.statusCode());
        assertEquals("表示の名前 " + me.name, JsonPath.read(detail.body(), "$.applicantName"));
        assertEquals("表示の名前 " + approver.name, JsonPath.read(detail.body(), "$.handledByName"));
        assertEquals(" 　secret-content ", JsonPath.read(detail.body(), "$.content"));

        // 申請者の役割だけを持つ人にとって、他人の申請と、ない番号と、読めない番号は、同じ「ない」
        HttpResponse<String> missing = other.get("/api/applications/999999999");
        assertEquals(404, missing.statusCode());
        for (String path : new String[] {"/api/applications/" + first, "/api/applications/abc",
            "/api/applications/99999999999999999999"}) {
            HttpResponse<String> hidden = other.get(path);
            assertEquals(404, hidden.statusCode(), path);
            assertEquals(missing.body(), hidden.body(), path);
        }
        assertEquals(1, count(other.userId));

        String log = output.getOut();
        for (long applicationId : new long[] {first, others, second}) {
            assertTrue(log.contains(" 申請=" + applicationId));
        }
        assertTrue(log.contains("操作=申請 利用する人=" + me.userId + " 申請=" + first));
        assertTrue(log.contains(
                "(E-4) 入口=GET /api/applications/{番号} 利用する人=" + other.userId + " 申請=" + first));
        assertFalse(output.getAll().contains("secret-content"));
    }

    /** 合わない入力では書き込まれず、仕様の形の E-7 が返ることを確かめる。 */
    @Test
    void invalidInputIsNotWritten() throws Exception {
        Browser me = person(true, false);

        for (String json : new String[] {"{\"amount\":0,\"content\":\"a\"}", "{\"amount\":1000001,\"content\":\"a\"}",
            "{\"amount\":1.5,\"content\":\"a\"}", "{\"amount\":1,\"content\":\"　\"}",
            "{\"amount\":1,\"content\":\"" + "\uD842\uDFB7".repeat(201) + "\"}",
            "{\"amount\":1,\"content\":\"a\\u0000\"}", "{broken", "null"}) {
            HttpResponse<String> response = me.apply(json);
            assertEquals(400, response.statusCode(), json);
            assertEquals("E-7", JsonPath.read(response.body(), "$.code"));
        }

        assertEquals(0, count(me.userId));
    }

    /** E-1、E-2、E-3 の順と形、挙げていない入口を確かめる。 */
    @Test
    void deniedRequestsChangeNothing(CapturedOutput output) throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);
        Browser anonymous = new Browser();
        String json = "{\"amount\":1,\"content\":\"a\"}";

        HttpResponse<String> anonymousNoToken = anonymous.apply(json);
        anonymous.fetchToken();
        HttpResponse<String> anonymousWithToken = anonymous.apply(json);
        String token = approver.token;
        approver.token = "bad";
        HttpResponse<String> forged = approver.apply(json);
        approver.token = token;
        HttpResponse<String> role = approver.apply(json);

        assertEquals("E-1", JsonPath.read(anonymousNoToken.body(), "$.code"));
        assertEquals(403, forged.statusCode());
        assertEquals("E-1", JsonPath.read(forged.body(), "$.code"));
        assertEquals(401, anonymousWithToken.statusCode());
        assertEquals("E-2", JsonPath.read(anonymousWithToken.body(), "$.code"));
        assertEquals(403, role.statusCode());
        assertEquals("E-3", JsonPath.read(role.body(), "$.code"));
        assertEquals("E-3", JsonPath.read(approver.get("/api/applications/mine").body(), "$.code"));
        assertEquals(401, anonymous.get("/api/applications/mine").statusCode());
        assertEquals(401, anonymous.get("/api/applications/typed%20word").statusCode());

        for (HttpResponse<String> denied : List.of(approver.get(PENDING_PATH), me.get(PENDING_PATH),
                me.send("POST", "/api/applications/1/approve", null),
                me.send("POST", "/api/applications/1/reject", null),
                me.send("PUT", "/api/applications/1", json),
                me.send("PATCH", "/api/applications/1", json),
                me.send("DELETE", "/api/applications/1", null),
                me.get("/api/applications"))) {
            assertEquals(403, denied.statusCode());
            assertEquals("", denied.body());
        }
        assertEquals(0, count(me.userId) + count(approver.userId));
        assertTrue(output.getOut().contains("(E-3) 入口=POST /api/applications 利用する人=" + approver.userId));
        assertFalse(output.getAll().contains("typed"));
    }

    /**
     * 書き込みが失敗したら、問い合わせ番号だけを返し、行が残らないことを確かめる。
     * ログインしたあとに利用する人の行を消して、表の結び付きの制約で本当に失敗させる。
     */
    @Test
    void writeFailureReturnsOnlyInquiryNumber() throws Exception {
        Browser me = person(true, false);
        jdbc.update("DELETE FROM users WHERE id = ?", me.userId);

        HttpResponse<String> response = me.apply("{\"amount\":1,\"content\":\"a\"}");

        assertEquals(500, response.statusCode());
        assertEquals(Set.of("inquiryId"), JsonPath.<Map<String, Object>>read(response.body(), "$").keySet());
        assertEquals(0, count(me.userId));
    }
}
