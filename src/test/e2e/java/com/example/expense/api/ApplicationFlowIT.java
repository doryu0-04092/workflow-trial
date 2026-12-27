/*
 * 役割: E2E テストの「通し」(テスト計画書の T-3)のうち、経費の申請の分。本物のサーバーに HTTP で送り、本物の PostgreSQL を直接読む。
 * 存在理由: 申請、一覧、詳細、承認と却下、拒む操作が、本物の動きで仕様のとおりになり、応答、表、記録が食い違わないことを確かめるため。
 */
package com.example.expense.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.repository.UserRepository;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
@UseFakeMail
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

        for (HttpResponse<String> notAllowed : List.of(me.get(PENDING_PATH),
                me.send("POST", "/api/applications/1/approve", null),
                me.send("POST", "/api/applications/1/reject", null))) {
            assertEquals(403, notAllowed.statusCode());
            assertEquals("E-3", JsonPath.read(notAllowed.body(), "$.code"));
        }
        for (HttpResponse<String> denied : List.of(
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

    /** 承認(approve)か却下(reject)を送る。 */
    private static HttpResponse<String> handle(Browser browser, Object id, String action) throws Exception {
        return browser.send("POST", "/api/applications/" + id + "/" + action, null);
    }

    /** 申請の行。 */
    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", id);
    }

    /** 申請、別の人が承認か却下、申請者が結果を見る、の流れで、応答と表と記録が合うことを確かめる。 */
    @Test
    void applyDecideAndSeeResult(CapturedOutput output) throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);

        for (String[] action : new String[][] {{"approve", "APPROVED", "承認"}, {"reject", "REJECTED", "却下"}}) {
            long id = id(me.apply("{\"amount\":1,\"content\":\"secret-content\"}"));
            assertEquals(id, ((Number) JsonPath.read(approver.get(PENDING_PATH).body(), "$[0].id")).longValue());
            assertEquals(200, approver.get("/api/applications/" + id).statusCode());

            HttpResponse<String> result = handle(approver, id, action[0]);

            assertEquals(200, result.statusCode(), result.body());
            assertEquals(action[1], JsonPath.read(result.body(), "$.status"));
            assertEquals(action[1], row(id).get("status"));
            assertEquals(approver.userId, row(id).get("handled_by"));
            Instant at = jdbc.queryForObject(
                    "SELECT handled_at FROM applications WHERE id = ?", OffsetDateTime.class, id).toInstant();
            String detail = me.get("/api/applications/" + id).body();
            assertEquals(action[1], JsonPath.read(detail, "$.status"));
            assertEquals("表示の名前 " + approver.name, JsonPath.read(detail, "$.handledByName"));
            assertEquals(at, Instant.parse(JsonPath.read(detail, "$.handledAt")));
            String mine = me.get("/api/applications/mine").body();
            assertEquals(action[1], JsonPath.read(mine, "$[0].status"));
            assertEquals(404, approver.get("/api/applications/" + id).statusCode());
            assertTrue(output.getOut().contains(
                    "操作=" + action[2] + " 利用する人=" + approver.userId + " 申請=" + id));
        }
        assertFalse(output.getAll().contains("secret-content"));
    }

    /** 扱えない操作が仕様の形で返り、行が変わらず、記録が残ることを確かめる。 */
    @Test
    void refusedDecisionsChangeNothing(CapturedOutput output) throws Exception {
        Browser both = person(true, true);
        Browser other = person(true, false);
        Browser approver = person(false, true);
        long ownPending = id(both.apply("{\"amount\":1,\"content\":\"a\"}"));
        long ownDone = id(both.apply("{\"amount\":1,\"content\":\"a\"}"));
        long othersDone = id(other.apply("{\"amount\":1,\"content\":\"a\"}"));
        assertEquals(200, handle(approver, ownDone, "approve").statusCode());
        assertEquals(200, handle(approver, othersDone, "reject").statusCode());
        Map<String, Object> pendingRow = row(ownPending);
        Map<String, Object> ownDoneRow = row(ownDone);
        Map<String, Object> othersDoneRow = row(othersDone);

        HttpResponse<String> ownRefused = handle(both, ownPending, "approve");
        HttpResponse<String> notPending = handle(both, ownDone, "reject");

        assertEquals(403, ownRefused.statusCode());
        assertEquals("E-6", JsonPath.read(ownRefused.body(), "$.code"));
        assertEquals(409, notPending.statusCode());
        assertEquals("E-5", JsonPath.read(notPending.body(), "$.code"));
        for (Object id : new Object[] {othersDone, 999999999, "abc", "0", "-1", "99999999999999999999"}) {
            HttpResponse<String> hidden = handle(approver, id, "approve");
            assertEquals(404, hidden.statusCode(), String.valueOf(id));
            assertEquals("E-4", JsonPath.read(hidden.body(), "$.code"));
        }
        assertEquals(pendingRow, row(ownPending));
        assertEquals(ownDoneRow, row(ownDone));
        assertEquals(othersDoneRow, row(othersDone));
        assertTrue(output.getOut().contains("(E-6) 入口=POST /api/applications/{番号}/approve 利用する人="
                + both.userId + " 申請=" + ownPending));
        assertTrue(output.getOut().contains("(E-4) 入口=POST /api/applications/{番号}/approve 利用する人="
                + approver.userId + " 申請=" + othersDone));
    }

    /** 2人の承認者が同じ申請を同時に扱うと、決まるのは1回だけで、行は成功した側の内容になることを確かめる。 */
    @Test
    void concurrentDecisionsDecideOnlyOnce() throws Exception {
        Browser me = person(true, false);
        Browser first = person(false, true);
        Browser second = person(false, true);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // 重なる時機はそのつど変わるので、何度も繰り返す
            for (int round = 0; round < 20; round++) {
                long id = id(me.apply("{\"amount\":1,\"content\":\"a\"}"));
                String secondAction = round % 2 == 0 ? "approve" : "reject";
                CyclicBarrier start = new CyclicBarrier(2);
                Future<HttpResponse<String>> one = executor.submit(() -> {
                    start.await();
                    return handle(first, id, "approve");
                });
                Future<HttpResponse<String>> two = executor.submit(() -> {
                    start.await();
                    return handle(second, id, secondAction);
                });
                HttpResponse<String> a = one.get();
                HttpResponse<String> b = two.get();

                assertEquals(Set.of(200, 404), Set.of(a.statusCode(), b.statusCode()), a.body() + b.body());
                Browser winner = a.statusCode() == 200 ? first : second;
                HttpResponse<String> won = a.statusCode() == 200 ? a : b;
                assertEquals("E-4", JsonPath.read((a.statusCode() == 200 ? b : a).body(), "$.code"));
                assertEquals(winner.userId, row(id).get("handled_by"));
                assertEquals(JsonPath.<String>read(won.body(), "$.status"), row(id).get("status"));
            }
        }
    }

    /**
     * 書き換えが失敗したら、問い合わせ番号だけを返し、行が変わらないことを確かめる。
     * ログインしたあとに承認者の行を消して、表の結び付きの制約で本当に失敗させる。
     */
    @Test
    void handleFailureReturnsOnlyInquiryNumber() throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);
        long id = id(me.apply("{\"amount\":1,\"content\":\"a\"}"));
        Map<String, Object> before = row(id);
        jdbc.update("DELETE FROM users WHERE id = ?", approver.userId);

        for (String action : new String[] {"approve", "reject"}) {
            HttpResponse<String> response = handle(approver, id, action);
            assertEquals(500, response.statusCode());
            assertEquals(Set.of("inquiryId"),
                    JsonPath.<Map<String, Object>>read(response.body(), "$").keySet());
        }
        assertEquals(before, row(id));
    }

    /** 承認と却下の入口でも、偽の送信とログインしていない人を、この順に拒み、行が変わらないことを確かめる。 */
    @Test
    void forgedAndAnonymousDecisionsChangeNothing(CapturedOutput output) throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);
        long id = id(me.apply("{\"amount\":1,\"content\":\"a\"}"));
        Map<String, Object> before = row(id);
        Browser anonymous = new Browser();
        anonymous.fetchToken();
        String token = approver.token;

        for (String action : new String[] {"approve", "reject"}) {
            approver.token = null;
            HttpResponse<String> noToken = handle(approver, id, action);
            approver.token = "bad";
            HttpResponse<String> forged = handle(approver, id, action);
            HttpResponse<String> notLoggedIn = handle(anonymous, id, action);

            for (HttpResponse<String> response : List.of(noToken, forged)) {
                assertEquals(403, response.statusCode());
                assertEquals("E-1", JsonPath.read(response.body(), "$.code"));
            }
            assertEquals(401, notLoggedIn.statusCode());
            assertEquals("E-2", JsonPath.read(notLoggedIn.body(), "$.code"));
        }
        approver.token = token;

        assertEquals(before, row(id));
        assertEquals(401, anonymous.get(PENDING_PATH).statusCode());
        assertTrue(output.getOut().contains("(E-1) 入口=POST /api/applications/{番号}/approve 利用する人="
                + approver.userId + " 申請=" + id));
        assertTrue(output.getOut().contains(
                "(E-2) 入口=POST /api/applications/{番号}/reject 利用する人=番号なし(ログインしていない) 申請=" + id));
    }

    /** 承認者の一覧に、自分の申請と扱い終わった申請が出ないことを確かめる。 */
    @Test
    void pendingListHasOnlyOthersPending() throws Exception {
        Browser both = person(true, true);
        Browser other = person(true, false);
        long own = id(both.apply("{\"amount\":1,\"content\":\"a\"}"));
        long done = id(other.apply("{\"amount\":2,\"content\":\"b\"}"));
        long open = id(other.apply("{\"amount\":3,\"content\":\"c\"}"));
        assertEquals(200, handle(both, done, "approve").statusCode());

        String list = both.get(PENDING_PATH).body();

        List<Long> ids = JsonPath.<List<Number>>read(list, "$[*].id").stream().map(Number::longValue).toList();
        assertEquals(open, ids.get(0));
        assertFalse(ids.contains(own));
        assertFalse(ids.contains(done));
        assertEquals("表示の名前 " + other.name, JsonPath.read(list, "$[0].applicantName"));
        assertEquals(3, (int) JsonPath.read(list, "$[0].amount"));
    }

    /** 承認と却下に本文を送っても、形や種類にかかわらず無視することを、本物のサーバーで確かめる。 */
    @Test
    void decisionIgnoresAnyBody() throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);

        for (String type : new String[] {"multipart/form-data", "multipart/form-data; boundary=x",
            "application/x-www-form-urlencoded", "text/plain", "application/json"}) {
            for (String action : new String[] {"approve", "reject"}) {
                long id = id(me.apply("{\"amount\":1,\"content\":\"a\"}"));
                HttpRequest request = HttpRequest.newBuilder(
                                URI.create("http://localhost:" + port + "/api/applications/" + id + "/" + action))
                        .POST(HttpRequest.BodyPublishers.ofString("{broken"))
                        .header("Content-Type", type)
                        .header("Cookie", approver.cookie)
                        .header("X-CSRF-TOKEN", approver.token)
                        .build();

                HttpResponse<String> response =
                        approver.client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

                assertEquals(200, response.statusCode(), type + " " + response.body());
                assertEquals(approver.userId, row(id).get("handled_by"));
            }
        }
    }

    /** 本文を指定のバイト数にするための空白を足す。 */
    private static String padded(String json, int bytes) {
        return json + " ".repeat(bytes - json.getBytes(StandardCharsets.UTF_8).length);
    }

    /** 覚えている Cookie と合言葉を付けて POST を送る。chunked が真なら、大きさを知らせずに分割して送る。 */
    private HttpResponse<String> post(Browser browser, String path, String body, boolean chunked)
            throws IOException, InterruptedException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .POST(chunked
                        ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes))
                        : HttpRequest.BodyPublishers.ofByteArray(bytes))
                .header("Content-Type", "application/json")
                .header("Cookie", browser.cookie)
                .header("X-CSRF-TOKEN", browser.token)
                .build();
        return browser.client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** ログインの状態の表の中身を、すべて読む。 */
    private List<Map<String, Object>> allSessions() {
        return jdbc.queryForList(
                "SELECT session_id, last_access_time FROM spring_session ORDER BY session_id");
    }

    /** 知らせの表の中身を、すべて読む。 */
    private List<Map<String, Object>> allNotifications() {
        return jdbc.queryForList("SELECT * FROM notifications ORDER BY application_id");
    }

    /** 申請の本文が、5,120 バイトまでは扱われ、5,121 バイトからは行もログインの状態も変えないことを確かめる。 */
    @Test
    void applicationBodyLimit(CapturedOutput output) throws Exception {
        Browser me = person(true, false);
        String json = "{\"amount\":1,\"content\":\"a\",\"note\":\"secret-marker\"}";

        for (boolean chunked : new boolean[] {false, true}) {
            assertEquals(201, post(me, "/api/applications", padded(json, 5120), chunked).statusCode());
            int rows = count(me.userId);
            List<Map<String, Object>> sessions = allSessions();

            HttpResponse<String> over = post(me, "/api/applications", padded(json, 5121), chunked);

            assertEquals(413, over.statusCode());
            assertEquals("E-9", JsonPath.read(over.body(), "$.code"));
            assertEquals(List.of(), over.headers().allValues("Set-Cookie"));
            assertEquals(rows, count(me.userId));
            assertEquals(sessions, allSessions());
        }
        assertTrue(output.getOut().contains(
                "操作=大きすぎる要求を拒んだ(E-9) 入口=POST /api/applications 利用する人=番号なし(確かめる前)"));
        assertFalse(output.getAll().contains("secret-marker"));
        assertFalse(output.getAll().contains("予期しないエラー"));
    }

    /** 値の文字を符号の形で書いた200文字の内容の申請が、受け付けられることを確かめる。 */
    @Test
    void largestValidApplicationBodyIsAccepted() throws Exception {
        Browser me = person(true, false);

        HttpResponse<String> response = me.apply(
                "{\"amount\":1000000,\"content\":\"" + "\\uD842\\uDFB7".repeat(200) + "\"}");

        assertEquals(201, response.statusCode(), response.body());
    }

    /** 承認と却下は、上限の中の本文なら無視して扱い、超えたら E-9 で申請も知らせも変えないことを確かめる。 */
    @Test
    void decisionBodyLimit() throws Exception {
        Browser me = person(true, false);
        Browser approver = person(false, true);

        for (String action : new String[] {"approve", "reject"}) {
            for (boolean chunked : new boolean[] {false, true}) {
                long id = id(me.apply("{\"amount\":1,\"content\":\"a\"}"));
                String path = "/api/applications/" + id + "/" + action;
                Map<String, Object> before = row(id);
                List<Map<String, Object>> notifications = allNotifications();

                HttpResponse<String> over = post(approver, path, "a".repeat(5121), chunked);

                assertEquals(413, over.statusCode());
                assertEquals("E-9", JsonPath.read(over.body(), "$.code"));
                assertEquals(before, row(id));
                assertEquals(notifications, allNotifications());
                assertEquals(200, post(approver, path, "a".repeat(5120), chunked).statusCode());
            }
        }
    }

    /** ファイルを送る形式の申請が、受け付けられないことを確かめる。 */
    @Test
    void multipartApplicationIsNotAccepted() throws Exception {
        Browser me = person(true, false);

        for (String type : new String[] {"multipart/form-data", "multipart/form-data; boundary=x"}) {
            for (String body : new String[] {
                "{broken", "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\nb\r\n--x--\r\n"}) {
                HttpRequest request = HttpRequest.newBuilder(
                                URI.create("http://localhost:" + port + "/api/applications"))
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .header("Content-Type", type)
                        .header("Cookie", me.cookie)
                        .header("X-CSRF-TOKEN", me.token)
                        .build();

                HttpResponse<String> response =
                        me.client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

                assertEquals(415, response.statusCode(), type);
                assertEquals("", response.body());
            }
        }
        assertEquals(0, count(me.userId));
    }

    /** 1 MB の要求を続けて送っても、そのあとにログインと申請が成功することを確かめる。 */
    @Test
    void stillWorksAfterHugeRequests() throws Exception {
        Browser me = person(true, false);
        String huge = "a".repeat(1024 * 1024);

        for (boolean chunked : new boolean[] {false, true}) {
            for (int i = 0; i < 3; i++) {
                try {
                    assertEquals(413, post(me, "/api/applications", huge, chunked).statusCode());
                } catch (IOException disconnected) {
                    // 送る途中で接続が切れることがある。受け入れる(処理の設計書の「受け入れること」)
                }
            }
        }

        Browser after = person(true, false);
        assertEquals(201, after.apply("{\"amount\":1,\"content\":\"a\"}").statusCode());
    }
}
