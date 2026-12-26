/*
 * 役割: E2E テストの「通し」(テスト計画書の T-3)。本物のサーバーに HTTP で送り、本物の PostgreSQL を直接読む。
 * 存在理由: ログインから自分の確認とログアウトまでの流れと、拒む操作が、本物の動きで仕様のとおりになることを確かめるため。
 * 利用する人の一覧とパスワードは、テストが動くときに作る。
 */
package com.example.expense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import com.example.expense.service.UserRegistrationService;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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

    /** 1人だけの一覧を JSON にする。 */
    private static String list(UserAccount user) {
        return JsonMapper.shared().writeValueAsString(List.of(Map.of(
                "loginName", user.loginName(),
                "displayName", user.displayName(),
                "roles", List.of("APPLICANT", "APPROVER"),
                "email", user.email(),
                "passwordHash", user.passwordHash())));
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRegistrationService registration;

    @MockitoSpyBean
    private UserRepository users;

    /** Cookie と合言葉を覚えて送る。Secure の Cookie は http では自動で送られないので、自分で付ける。 */
    private final class Browser {

        private final HttpClient client = HttpClient.newHttpClient();

        private String cookie;

        private String token;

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

        /** 合言葉を受け取って覚える。 */
        private String fetchToken() throws IOException, InterruptedException {
            token = JsonPath.read(get("/api/csrf-token").body(), "$.token");
            return token;
        }

        /** 合言葉を受け取ってから、ログインする。 */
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

        // ログインの前の合言葉は使えない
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

    /** 合言葉のない送信で、何も変わらないことを確かめる。 */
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

    /** ログインした人の再ログインで、失敗なら状態が残り、成功なら入れ替わることを確かめる。 */
    @Test
    void loggedInPersonCanLoginAgain() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        Browser browser = new Browser();
        browser.login(name, password);
        String first = browser.sessionId();

        assertEquals(401, browser.login(name, "wrong").statusCode());
        assertEquals(first, browser.sessionId());
        assertEquals(200, browser.get("/api/me").statusCode());

        assertEquals(200, browser.login(name, password).statusCode());
        assertNotEquals(first, browser.sessionId());
        assertEquals(0, sessions(first));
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
        // ログインしていない人は、合言葉があってもログアウトできない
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

    /** 予期しないエラーは問い合わせ番号だけを返し、ログインしないことを確かめる。 */
    @Test
    void unexpectedErrorReturnsOnlyInquiryNumber() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password);
        doThrow(new DataAccessResourceFailureException("内部の文"))
                .when(users).updateLoginFailure(anyLong(), anyInt(), any());
        Browser browser = new Browser();

        HttpResponse<String> response = browser.login(name, password);

        assertEquals(500, response.statusCode());
        assertEquals(java.util.Set.of("inquiryId"),
                JsonPath.<Map<String, Object>>read(response.body(), "$").keySet());
        assertEquals(401, browser.get("/api/me").statusCode());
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
}
