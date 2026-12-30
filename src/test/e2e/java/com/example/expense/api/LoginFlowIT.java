/*
 * 役割: E2E テストの「通し」(テスト計画書の T-3)。本物のサーバーに HTTP で送り、本物の PostgreSQL を直接読む。
 * 存在理由: ログインから自分の確認とログアウトまでの流れと、拒む操作が、本物の動きで仕様のとおりになることを確かめるため。
 * 利用する人の一覧とパスワードは、テストが動くときに作る。
 */
package com.example.expense.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import com.example.expense.service.UserListException;
import com.example.expense.service.UserRegistrationService;
import com.example.expense.support.SerializedProbe;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** 通し。 */
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
class LoginFlowIT {

    /** 起動のときに登録する人。名前とパスワードは、テストが動くときに作る。 */
    private static final String STARTUP_NAME = TestUsers.uniqueName();

    private static final String STARTUP_PASSWORD = TestUsers.newPassword();

    private static final UserAccount STARTUP_USER =
            TestUsers.account(STARTUP_NAME, STARTUP_PASSWORD, true, true);

    /** 起動のときに渡す一覧を、設定の値として足す。 */
    @DynamicPropertySource
    static void userList(DynamicPropertyRegistry registry) {
        registry.add("app.users-json", () -> list(STARTUP_USER));
    }

    /** 指定した順の人の一覧を JSON にする。 */
    // UserAccount... は、引数をいくつでも並べて渡せる書き方
    private static String list(UserAccount... accounts) {
        return JsonMapper.shared().writeValueAsString(Stream.of(accounts).map(user -> Map.of(
                "loginName", user.loginName(),
                "displayName", user.displayName(),
                "roles", List.of("APPLICANT", "APPROVER"),
                "email", user.email(),
                "passwordHash", user.passwordHash())).toList());
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRegistrationService registration;

    @Autowired
    private UserRepository users;

    /** Cookie と CSRF トークンを覚えて送る。Secure の Cookie は http では自動で送られないので、自分で付ける。 */
    private final class Browser {

        private final HttpClient client = HttpClient.newHttpClient();

        private String cookie;

        private String token;

        /** 覚えている Cookie と CSRF トークンを付けて送り、返った Cookie を覚える。 */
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

        /** 本文の送り方と形式を指定して、覚えている Cookie と CSRF トークン(あるとき)を付けて送る。headers は、ほかに足すヘッダー。 */
        private HttpResponse<String> exchange(String method, String path, HttpRequest.BodyPublisher body,
                String contentType, Map<String, String> headers) throws IOException, InterruptedException {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .method(method, body)
                    .header("Content-Type", contentType);
            headers.forEach(request::header);
            if (cookie != null) {
                request.header("Cookie", cookie);
            }
            if (token != null) {
                request.header("X-CSRF-TOKEN", token);
            }
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }

        /** JSON の本文を送る。chunked が真なら、大きさを知らせずに分割して送る。 */
        private HttpResponse<String> post(String path, String body, boolean chunked)
                throws IOException, InterruptedException {
            return exchange("POST", path, chunked ? unknownLength(body) : HttpRequest.BodyPublishers.ofString(body),
                    "application/json", Map.of());
        }

        /** GET で送る。 */
        private HttpResponse<String> get(String path) throws IOException, InterruptedException {
            return send("GET", path, null);
        }

        /** CSRF トークンを受け取って覚える。 */
        private String fetchToken() throws IOException, InterruptedException {
            token = JsonPath.read(get("/api/csrf-token").body(), "$.token");
            return token;
        }

        /** CSRF トークンを受け取ってから、ログインする。 */
        private HttpResponse<String> login(String name, String password)
                throws IOException, InterruptedException {
            fetchToken();
            return send("POST", "/api/login", JsonMapper.shared()
                    .writeValueAsString(Map.of("loginName", name, "password", password)));
        }

        /** Cookie の値から、ログインの状態の番号を取り出す。 */
        private String sessionId() {
            return new String(Base64.getDecoder().decode(cookie.substring("SESSION=".length())),
                    StandardCharsets.UTF_8);
        }
    }

    /** 新しい申請者を入れて、ログインの名前を返す。 */
    private String register(String password) {
        String name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.applicant(name, password));
        return name;
    }

    /** その番号のログインの状態の行の数。 */
    private int sessions(String sessionId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM spring_session WHERE session_id = ?", Integer.class, sessionId);
    }

    /** users の表の行を、直接読む。 */
    private Map<String, Object> row(String name) {
        return jdbc.queryForMap("SELECT * FROM users WHERE login_name = ?", name);
    }

    /** 起動で登録した人が、ログインからログアウトまで通ることを確かめる。 */
    @Test
    void startupRegisteredUserCanLoginAndLogout() throws Exception {
        Browser browser = new Browser();
        browser.fetchToken();
        String anonymousId = browser.sessionId();
        String oldToken = browser.token;

        HttpResponse<String> login = browser.login(STARTUP_NAME, STARTUP_PASSWORD);

        assertEquals(200, login.statusCode());
        assertEquals(List.of("APPLICANT", "APPROVER"), JsonPath.read(login.body(), "$.roles"));
        // ログインの状態は作り直され、30分の指定と、ログインしている人の名前が入る
        String sessionId = browser.sessionId();
        assertNotEquals(anonymousId, sessionId);
        assertEquals(0, sessions(anonymousId));
        Map<String, Object> session =
                jdbc.queryForMap("SELECT * FROM spring_session WHERE session_id = ?", sessionId);
        assertEquals(1800, session.get("max_inactive_interval"));
        assertEquals(STARTUP_NAME, session.get("principal_name"));
        assertEquals(login.body(), browser.get("/api/me").body());

        // ログインの前の CSRF トークンは使えない
        browser.token = oldToken;
        assertEquals(403, browser.send("POST", "/api/logout", null).statusCode());
        browser.fetchToken();
        assertEquals(204, browser.send("POST", "/api/logout", null).statusCode());

        assertEquals(0, sessions(sessionId));
        assertEquals(401, browser.get("/api/me").statusCode());
    }

    /** 30分使っていないログインの状態が、使えないことを確かめる。 */
    @Test
    void sessionUnusedFor30MinutesIsNotAccepted() throws Exception {
        String password = TestUsers.newPassword();
        Browser browser = new Browser();
        browser.login(register(password), password);
        jdbc.update("UPDATE spring_session SET last_access_time = last_access_time - ? WHERE session_id = ?",
                30L * 60 * 1000, browser.sessionId());

        assertEquals(401, browser.get("/api/me").statusCode());
    }

    /**
     * 本物の PostgreSQL で、ログインした人の値を直列化した部品に書き換えても組み立てず、ログインしていない人と
     * 同じになり、同じ Cookie のままログインし直せることを確かめる。決まった形でログインの名前に U+0000
     * (PostgreSQL の文字の列に入れられない文字)を入れた値でも、同じになることを確かめる。
     */
    @Test
    void rewrittenStateIsNotBuiltAndCanLoginAgain() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        Browser browser = new Browser();
        browser.login(name, password);
        byte[] probe = SerializedProbe.resetAndSerialize();
        // \\u0000 は、JSON の中で U+0000 を表す書き方
        byte[] nulName = ("{\"kind\":\"loginUser\",\"id\":1,\"loginName\":\"a\\u0000\","
                + "\"displayName\":\"b\",\"roles\":[\"APPLICANT\"]}").getBytes(StandardCharsets.UTF_8);

        for (byte[] value : List.of(probe, nulName)) {
            String cookie = browser.cookie;
            assertEquals(1, jdbc.update("UPDATE spring_session_attributes SET attribute_bytes = ?"
                    + " WHERE attribute_name = 'SPRING_SECURITY_CONTEXT' AND session_primary_id ="
                    + " (SELECT primary_id FROM spring_session WHERE session_id = ?)", value, browser.sessionId()));

            HttpResponse<String> refused = browser.get("/api/me");

            assertEquals(401, refused.statusCode());
            assertEquals("E-2", JsonPath.read(refused.body(), "$.code"));
            assertTrue(!SerializedProbe.built());
            browser.fetchToken();
            assertEquals(cookie, browser.cookie);
            assertEquals(200, browser.login(name, password).statusCode());
            assertEquals(200, browser.get("/api/me").statusCode());
            assertTrue(!SerializedProbe.built());
        }
        // 同じ値を Java の初めの読み方で読めば印が立つので、このテストは危険を見つけられる
        SerializedProbe.readWithJavaDefault(probe);
        assertTrue(SerializedProbe.built());
    }

    /** CSRF トークンのない送信で、何も変わらないことを確かめる。 */
    @Test
    void requestWithoutTokenChangesNothing() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        Browser browser = new Browser();

        HttpResponse<String> login = browser.send("POST", "/api/login",
                "{\"loginName\":\"" + name + "\",\"password\":\"wrong\"}");

        assertEquals(403, login.statusCode());
        assertEquals("E-1", JsonPath.read(login.body(), "$.code"));
        assertEquals(0, row(name).get("failed_login_count"));

        browser.login(name, password);
        browser.token = null;
        assertEquals(403, browser.send("POST", "/api/logout", null).statusCode());
        assertEquals(1, sessions(browser.sessionId()));
        assertEquals(200, browser.get("/api/me").statusCode());
    }

    /** 続けた失敗でログインできなくなり、応答は変わらず、期限のあとは入れることを確かめる。 */
    @Test
    void repeatedFailuresLockWithSameResponse() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        Browser browser = new Browser();
        HttpResponse<String> unknown = browser.login(TestUsers.uniqueName(), password);
        HttpResponse<String> wrong = browser.login(name, "wrong");
        for (int i = 0; i < 4; i++) {
            browser.login(name, "wrong");
        }
        Object deadline = row(name).get("locked_until");

        HttpResponse<String> locked = browser.login(name, password);
        browser.login(name, "wrong");

        assertEquals(401, locked.statusCode());
        assertEquals(unknown.body(), wrong.body());
        assertEquals(unknown.body(), locked.body());
        assertTrue(deadline != null);
        // ログインできない間の失敗では、期限が延びず、回数も増えない
        assertEquals(deadline, row(name).get("locked_until"));
        assertEquals(0, row(name).get("failed_login_count"));

        jdbc.update("UPDATE users SET locked_until = now() - interval '1 second' WHERE login_name = ?", name);
        assertEquals(200, browser.login(name, password).statusCode());
        assertEquals(null, row(name).get("locked_until"));
    }

    /** 同時の失敗を、1つずつ数えることを確かめる。 */
    @Test
    void concurrentFailuresAreCountedOneByOne()throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            calls.add(() -> new Browser().login(name, "wrong").statusCode());
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (Future<Integer> future : pool.invokeAll(calls)) {
                assertEquals(401, future.get());
            }
        }
        assertEquals(4, row(name).get("failed_login_count"));

        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            pool.invokeAll(calls);
        }
        // 5回目で期限が決まり、そのあとの送信は数えない
        assertTrue(row(name).get("locked_until") != null);
        assertEquals(0, row(name).get("failed_login_count"));
        assertEquals(401, new Browser().login(name, password).statusCode());
    }

    /** 本物のサーバーで、挙げていない URL の拒み方とエラーの形を確かめる。 */
    @Test
    void unlistedUrlsAreDeniedAndErrorsKeepTheirShape() throws Exception {
        Browser anonymous = new Browser();
        String password = TestUsers.newPassword();
        Browser loggedIn = new Browser();
        loggedIn.login(register(password), password);

        assertEquals(401, anonymous.get("/error").statusCode());
        assertEquals(403, loggedIn.get("/error").statusCode());
        // 部品が用意するログインの画面と、ログアウトの URL は使われない
        assertEquals(401, anonymous.get("/login").statusCode());
        assertEquals(403, loggedIn.get("/logout").statusCode());
        // ログインしていない人は、CSRF トークンがあってもログアウトできない
        anonymous.fetchToken();
        assertEquals(401, anonymous.send("POST", "/api/logout", null).statusCode());
        anonymous.token = null;
        assertEquals(401, anonymous.get("/api/applications").statusCode());
        assertEquals("E-2", JsonPath.read(anonymous.get("/api/me").body(), "$.code"));
        // サーバーの守りが断る URL は、内部の回し先(/error)を通っても、401 に化けず 400 のまま返る
        HttpResponse<String> rejected = anonymous.get("/api/me;x=1");
        assertEquals(400, rejected.statusCode());
        assertEquals("", rejected.body());
    }

    /** 2つの登録が同時でも、行が重ならないことを確かめる。 */
    @Test
    void registrationByTwoInstancesAtOnceDoesNotDuplicate() throws Exception {
        UserAccount user = TestUsers.applicant(TestUsers.uniqueName(), TestUsers.newPassword());
        String json = list(user);
        List<Callable<Void>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            calls.add(() -> {
                registration.register(json);
                return null;
            });
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (Future<Void> future : pool.invokeAll(calls)) {
                future.get();
            }
        }

        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE login_name = ?", Integer.class, user.loginName()));
    }

    /**
     * 登録の途中でデータベースの失敗が起きたら、それより前の人も登録されないことを確かめる。
     * 2番目の人の名前だけを断る一時の制約を表に足して、本当に失敗させる。
     */
    @Test
    void registrationFailureMidwayRegistersNobody() {
        UserAccount first = TestUsers.applicant(TestUsers.uniqueName(), TestUsers.newPassword());
        UserAccount second = TestUsers.applicant(TestUsers.uniqueName(), TestUsers.newPassword());
        String json = list(first, second);
        String count = "SELECT COUNT(*) FROM users WHERE login_name = ?";
        // 表の定義を変える文では、値をプレースホルダーで渡せないので、テストが作った名前を文に直接入れる
        jdbc.execute("ALTER TABLE users ADD CONSTRAINT users_test_reject_name CHECK (login_name <> '"
                + second.loginName() + "')");
        try {
            UserListException failure = assertThrows(UserListException.class, () -> registration.register(json));

            // 一覧の読み取りではなく、2番目の人の書き込みで失敗したことを確かめる
            assertTrue(failure.getMessage().contains(" 2 番目を登録できません"), failure.getMessage());
            assertEquals(0, jdbc.queryForObject(count, Integer.class, first.loginName()));
        } finally {
            // 同じデータベースを使うほかのテストに、制約も行も残さない
            jdbc.execute("ALTER TABLE users DROP CONSTRAINT users_test_reject_name");
            jdbc.update("DELETE FROM users WHERE login_name = ?", first.loginName());
        }
    }

    /** 大きさを知らせない(分割して送る)本文。 */
    private static HttpRequest.BodyPublisher unknownLength(String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes));
    }

    /** JSON の後ろに空白を足して、指定のバイト数にする。 */
    private static String padded(String json, int bytes) {
        return json + " ".repeat(bytes - json.getBytes(StandardCharsets.UTF_8).length);
    }

    /** ログインの本文。 */
    private static String loginJson(String name, String password) {
        return JsonMapper.shared().writeValueAsString(Map.of("loginName", name, "password", password));
    }

    /** ログインの状態の表の中身を、すべて読む。 */
    private List<Map<String, Object>> allSessions() {
        return jdbc.queryForList(
                "SELECT session_id, last_access_time FROM spring_session ORDER BY session_id");
    }

    /** ログインの本文が、5,120 バイトまでは扱われ、5,121 バイトからは何も変えずに E-9 になることを確かめる。 */
    @Test
    void loginBodyLimitIsCountedInBytes() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        for (boolean chunked : new boolean[] {false, true}) {
            Browser browser = new Browser();
            browser.fetchToken();
            assertEquals(401, browser.post("/api/login", padded(loginJson(name, "wrong"), 5120), chunked)
                    .statusCode());
            List<Map<String, Object>> sessions = allSessions();
            Map<String, Object> user = row(name);

            // 1つ目は 5,121 バイト。2つ目は、文字の数は 5,120 より少なく、バイトの数だけが超える
            for (String body : new String[] {padded(loginJson(name, "wrong"), 5121),
                loginJson(name, "あ".repeat(2000))}) {
                HttpResponse<String> over = browser.post("/api/login", body, chunked);

                assertEquals(413, over.statusCode());
                assertEquals("E-9", JsonPath.read(over.body(), "$.code"));
                assertEquals(List.of(), over.headers().allValues("Set-Cookie"));
            }
            assertEquals(sessions, allSessions());
            assertEquals(user, row(name));
            assertEquals(200, browser.post("/api/login", padded(loginJson(name, password), 5120), chunked)
                    .statusCode());
        }
    }

    /** ログインしていない人、CSRF トークンのない要求、ない URL、GET の本文でも、超えたら E-9 になることを確かめる。 */
    @Test
    void oversizedIsRefusedBeforeLoginAndForgeryChecks() throws Exception {
        Browser anonymous = new Browser();
        String body = "a".repeat(5121);
        List<Map<String, Object>> sessions = allSessions();

        for (String[] target : new String[][] {{"POST", "/api/login"}, {"POST", "/api/logout"},
            {"POST", "/api/applications"}, {"PUT", "/no/such/url"}, {"GET", "/api/me"}, {"GET", "/index.html"}}) {
            HttpResponse<String> response = anonymous.exchange(target[0], target[1],
                    HttpRequest.BodyPublishers.ofString(body), "text/plain", Map.of());

            assertEquals(413, response.statusCode(), target[1]);
            assertEquals("E-9", JsonPath.read(response.body(), "$.code"));
        }
        assertEquals(sessions, allSessions());
    }

    /** E-9 の応答のセキュリティヘッダーが、ほかのエラーの応答と同じで、暗号化した通信なら HSTS も付くことを確かめる。 */
    @Test
    void oversizedResponseHasSameSecurityHeaders() throws Exception {
        for (Map<String, String> forwarded : List.of(Map.<String, String>of(),
                Map.of("X-Forwarded-Proto", "https"))) {
            Browser anonymous = new Browser();
            HttpResponse<String> forged = anonymous.exchange("POST", "/api/login",
                    HttpRequest.BodyPublishers.ofString("{}"), "application/json", forwarded);
            HttpResponse<String> over = anonymous.exchange("POST", "/api/login",
                    HttpRequest.BodyPublishers.ofString("a".repeat(5121)), "application/json", forwarded);

            assertEquals(403, forged.statusCode());
            assertEquals(413, over.statusCode());
            for (String header : new String[] {"Cache-Control", "Pragma", "Expires", "X-Content-Type-Options",
                "X-Frame-Options", "X-XSS-Protection", "Content-Security-Policy", "Strict-Transport-Security"}) {
                assertEquals(forged.headers().allValues(header), over.headers().allValues(header), header);
            }
            assertEquals(forwarded.isEmpty(), over.headers().allValues("Strict-Transport-Security").isEmpty());
            assertEquals(List.of(), over.headers().allValues("Set-Cookie"));
        }
    }

    /** 途中まで送って、応答の最初の行を読む。 */
    private String statusLineAfterSending(String headers, String partialBody) throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("POST /api/login HTTP/1.1\r\nHost: localhost\r\n"
                    + "Content-Type: application/json\r\n" + headers + "\r\n\r\n" + partialBody)
                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            StringBuilder line = new StringBuilder();
            for (int c = in.read(); c >= 0 && c != '\r'; c = in.read()) {
                line.append((char) c);
            }
            return line.toString();
        }
    }

    /** 本文を送り終える前に 413 が返ることを確かめる。 */
    @Test
    void oversizedIsRefusedBeforeWholeBodyArrives() throws Exception {
        // 大きさだけを知らせて、本文を送らない
        assertTrue(statusLineAfterSending("Content-Length: 1000000", "").startsWith("HTTP/1.1 413"));
        // 分割して送り、終わりの印(大きさ0の区切り)を送らない。1401 は 16 進の 5,121
        assertTrue(statusLineAfterSending("Transfer-Encoding: chunked", "1401\r\n" + "a".repeat(5121) + "\r\n")
                .startsWith("HTTP/1.1 413"));
    }

    /**
     * 大きさの欄が上限以下なら、フィルターは読まずに通す。これは、知らせた大きさより多くは後ろの処理に届かない
     * (サーバーの部品が守る)ことが前提なので、本物のサーバーで確かめる。
     */
    @Test
    void onlyDeclaredLengthReachesTheApplication() throws Exception {
        String password = TestUsers.newPassword();
        String json = loginJson(register(password), password);
        Browser browser = new Browser();
        browser.fetchToken();

        // 後ろの余分な文字が届くと、JSON として読めずに 200 にならない
        String status = statusLineAfterSending("Content-Length: " + json.getBytes(StandardCharsets.UTF_8).length
                + "\r\nCookie: " + browser.cookie + "\r\nX-CSRF-TOKEN: " + browser.token, json + "x".repeat(6000));

        assertTrue(status.startsWith("HTTP/1.1 200"), status);
    }

    /** 生の要求を送り、応答の全体を読む。 */
    private String rawExchange(String request) throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 区切りの崩れた本文の 400 にも、ほかの応答と同じセキュリティヘッダーがすべて付くことを確かめる。 */
    @Test
    void brokenChunkResponseHasSameSecurityHeaders() throws Exception {
        for (Map<String, String> forwarded : List.of(Map.<String, String>of(),
                Map.of("X-Forwarded-Proto", "https"))) {
            HttpResponse<String> other = new Browser().exchange("POST", "/api/login",
                    HttpRequest.BodyPublishers.ofString("{}"), "application/json", forwarded);
            String extra = forwarded.isEmpty() ? "" : "X-Forwarded-Proto: https\r\n";

            String response = rawExchange("POST /api/login HTTP/1.1\r\nHost: localhost\r\n"
                    + "Content-Type: application/json\r\n" + extra + "Transfer-Encoding: chunked\r\n\r\nzz\r\n");

            assertTrue(response.startsWith("HTTP/1.1 400"), response);
            assertTrue(response.endsWith("\r\n\r\n"), response);
            for (String header : new String[] {"Cache-Control", "Pragma", "Expires", "X-Content-Type-Options",
                "X-Frame-Options", "X-XSS-Protection", "Content-Security-Policy", "Strict-Transport-Security"}) {
                for (String value : other.headers().allValues(header)) {
                    assertTrue(response.contains("\r\n" + header + ": " + value + "\r\n"), header + " " + response);
                }
                assertEquals(!other.headers().allValues(header).isEmpty(),
                        response.contains("\r\n" + header + ": "), header);
            }
        }
    }

    /** 毎回変わる日時を除いた、応答のヘッダー。 */
    private static Map<String, List<String>> stableHeaders(HttpResponse<String> response) {
        Map<String, List<String>> headers = new TreeMap<>(response.headers().map());
        headers.remove("date");
        return headers;
    }

    /**
     * 上限の中の同じ本文は、大きさの欄があるときとないときで、状態コード、本文、ヘッダーが同じことを確かめる。
     * フォームの値の読み分けと、値の数の上限(サーバーの部品の初めの値)も、この比べで確かめる。
     */
    @Test
    void responsesAreTheSameWithAndWithoutLength() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        Browser browser = new Browser();
        browser.login(name, password);
        browser.fetchToken();
        String token = browser.token;
        String csrf = "_csrf=" + token;
        String form = "application/x-www-form-urlencoded";
        String missing = "/api/applications/999999999/approve";
        // { URL, 形式, 本文, CSRF トークンをヘッダーに付けるか, 期待する状態コード }
        Object[][] cases = {
            {missing, form, csrf, false, 403},
            {missing, "Application/X-WWW-Form-Urlencoded", csrf, false, 403},
            {missing + "?_csrf=bad", form, csrf, false, 403},
            {missing + "?" + csrf, form, "_csrf=bad", false, 403},
            {missing, form, "a=%zz&" + csrf, false, 500},
            {missing, form, "a=%FF&" + csrf, false, 500},
            {missing, form, "a&".repeat(999) + csrf, false, 403},
            {missing, form, "a&".repeat(1000) + csrf, false, 500},
            {missing + "?a=1", form, "a&".repeat(999) + csrf, false, 500},
            {"/api/applications", form, "{\"amount\":5,\"content\":\"交通費\"}", true, 415},
            {"/api/login", form, "交通費=交通費", true, 415},
            {"/api/login", "application/json", loginJson(name, "wrong"), true, 401},
        };

        for (Object[] target : cases) {
            String path = (String) target[0];
            String body = (String) target[2];
            browser.token = (boolean) target[3] ? token : null;
            HttpResponse<String> declared = browser.exchange(
                    "POST", path, HttpRequest.BodyPublishers.ofString(body), (String) target[1], Map.of());
            HttpResponse<String> chunked =
                    browser.exchange("POST", path, unknownLength(body), (String) target[1], Map.of());
            String label = path + " " + target[1] + " " + body.substring(0, Math.min(20, body.length()));

            assertEquals(target[4], declared.statusCode(), label);
            assertEquals(declared.statusCode(), chunked.statusCode(), label);
            assertEquals(withoutInquiryId(declared.body()), withoutInquiryId(chunked.body()), label);
            assertEquals(stableHeaders(declared), stableHeaders(chunked), label);
        }
    }

    /** 毎回変わる問い合わせ番号を除いた本文。 */
    private static String withoutInquiryId(String body) {
        return body.replaceAll("\"inquiryId\":\"[^\"]*\"", "\"inquiryId\":X");
    }

    /** ファイルを送る形式の要求が、ファイルとして受け取られず、形が崩れていても 500 にならないことを確かめる。 */
    @Test
    void multipartIsNotAccepted() throws Exception {
        Browser browser = new Browser();
        browser.fetchToken();
        String token = browser.token;

        // { 形式, 本文 }。区切りの指定がなく本文が崩れた形と、区切りの指定があり本文が正しい形
        for (String[] target : new String[][] {{"multipart/form-data", "{broken"},
            {"multipart/form-data; boundary=x",
                "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\nb\r\n--x--\r\n"}}) {
            String type = target[0];
            String body = target[1];
            browser.token = token;
            HttpResponse<String> login = browser.exchange(
                    "POST", "/api/login", HttpRequest.BodyPublishers.ofString(body), type, Map.of());
            browser.token = null;
            HttpResponse<String> noToken = browser.exchange(
                    "POST", "/api/login", HttpRequest.BodyPublishers.ofString(body), type, Map.of());

            assertEquals(415, login.statusCode(), type);
            assertEquals("", login.body());
            assertEquals(403, noToken.statusCode(), type);
            assertEquals("E-1", JsonPath.read(noToken.body(), "$.code"));
        }
    }
}
