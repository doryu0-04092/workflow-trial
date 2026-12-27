/*
 * 役割: ログインに関わる API を、受け口、守りの設定、サービス、H2 のデータベースまでつないで確かめる(T-1b)。
 * 存在理由: 仕様の順と形でエラーが返ること、ログインの状態と合言葉の扱い、記録に出してはいけない値を確かめるため。
 */
package com.example.expense.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import com.example.expense.support.ApiClient;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** ログイン、ログアウト、自分の確認、合言葉の流れ。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class AuthFlowIntegrationTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    /** 役割を指定して、新しい人をデータベースに入れ、ログインの名前を返す。 */
    private String register(String password, boolean applicant, boolean approver) {
        String name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.account(name, password, applicant, approver));
        return name;
    }

    /** ログインの名前の人を、データベースから読み直す。 */
    private UserAccount account(String name) {
        return users.findByLoginName(name).orElseThrow();
    }

    /** 応答の状態コード。 */
    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    /** 応答の本文を UTF-8 の文字にする。 */
    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** 応答の JSON にある項目の名前の一覧。 */
    private static Set<String> keys(MvcResult result) throws Exception {
        return JsonPath.<java.util.Map<String, Object>>read(body(result), "$").keySet();
    }

    /** ログイン、自分の確認、ログアウトの順に通り、ログアウトの後は前の状態と合言葉が使えないことを確かめる。 */
    @Test
    void loginMeLogout() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, true);
        ApiClient client = new ApiClient(mockMvc);

        MvcResult login = client.login(name, password);

        assertEquals(200, status(login));
        assertEquals(Set.of("displayName", "roles"), keys(login));
        assertEquals("表示の名前 " + name, JsonPath.read(body(login), "$.displayName"));
        assertEquals(List.of("APPLICANT", "APPROVER"), JsonPath.read(body(login), "$.roles"));
        MvcResult me = client.send(get("/api/me"));
        assertEquals(200, status(me));
        assertEquals(body(login), body(me));

        String oldToken = client.fetchToken();
        var oldSession = client.session;
        MvcResult logout = client.send(client.postWithToken("/api/logout"));

        assertEquals(204, status(logout));
        assertEquals("", body(logout));
        client.session = oldSession;
        assertEquals(401, status(client.send(get("/api/me"))));
        client.token = oldToken;
        assertEquals(403, status(client.send(client.postWithToken("/api/logout"))));
        assertNotEquals(oldToken, client.fetchToken());
    }

    /** 合言葉の応答が合言葉とヘッダーの名前だけを持ち、ログインの前の状態ができることを確かめる。 */
    @Test
    void csrfTokenResponseHasTokenAndHeaderName() throws Exception {
        ApiClient client = new ApiClient(mockMvc);

        MvcResult result = client.send(get("/api/csrf-token"));

        assertEquals(200, status(result));
        assertEquals(Set.of("token", "headerName"), keys(result));
        assertEquals("X-CSRF-TOKEN", JsonPath.read(body(result), "$.headerName"));
        assertTrue(client.session != null);
    }

    /** ログインで状態と合言葉が作り直され、前のものが使えないことを確かめる。 */
    @Test
    void loginRecreatesSessionAndToken() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);
        String before = client.fetchToken();
        var beforeSession = client.session;

        client.send(client.postWithToken("/api/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginName\":\"" + name + "\",\"password\":\"" + password + "\"}"));

        assertNotEquals(beforeSession.getValue(), client.session.getValue());
        // 前の合言葉は使えない
        client.token = before;
        assertEquals(403, status(client.send(client.postWithToken("/api/logout"))));
        client.fetchToken();
        assertEquals(204, status(client.send(client.postWithToken("/api/logout"))));
        // 前の状態は残っていない
        client.session = beforeSession;
        assertEquals(401, status(client.send(get("/api/me"))));
    }

    /** ログインしたまま別の人でログインすると、状態が入れ替わることを確かめる。 */
    @Test
    void loginWhileLoggedInSucceedsAndReplacesState() throws Exception {
        String first = TestUsers.newPassword();
        String second = TestUsers.newPassword();
        String firstName = register(first, true, false);
        String secondName = register(second, false, true);
        ApiClient client = new ApiClient(mockMvc);
        client.login(firstName, first);
        var firstSession = client.session;
        String firstToken = client.fetchToken();

        MvcResult result = client.login(secondName, second);

        assertEquals(200, status(result));
        assertNotEquals(firstSession.getValue(), client.session.getValue());
        assertEquals("表示の名前 " + secondName, JsonPath.read(body(client.send(get("/api/me"))), "$.displayName"));
        client.token = firstToken;
        assertEquals(403, status(client.send(client.postWithToken("/api/logout"))));
        client.session = firstSession;
        assertEquals(401, status(client.send(get("/api/me"))));
    }

    /** ログインしたままログインに失敗しても、今の状態と合言葉が残ることを確かめる。 */
    @Test
    void failedLoginWhileLoggedInKeepsState() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);
        client.login(name, password);
        String token = client.fetchToken();
        var session = client.session;

        assertEquals(401, status(client.login(name, password + "x")));
        assertEquals(400, status(client.login(name, "")));

        assertEquals(session.getValue(), client.session.getValue());
        assertEquals(200, status(client.send(get("/api/me"))));
        client.token = token;
        assertEquals(204, status(client.send(client.postWithToken("/api/logout"))));
    }

    /** 入力の形が違うときは欄の名前だけを返し、失敗の回数に数えないことを確かめる。 */
    @Test
    void invalidInputReturnsFieldNamesOnlyAndIsNotCounted() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);
        String tooLongPassword = WIDE.repeat(129);

        assertFields(client.login("", password), "loginName");
        assertFields(client.login("　 　", password), "loginName");
        assertFields(client.login(WIDE.repeat(101), password), "loginName");
        assertFields(client.loginRaw("{\"loginName\":\"" + name + "\"}"), "password");
        assertFields(client.login(name, ""), "password");
        MvcResult tooLong = client.login(name, tooLongPassword);
        assertFields(tooLong, "password");
        assertFields(client.loginRaw("{}"), "loginName", "password");

        assertFalse(body(tooLong).contains(WIDE));
        assertEquals(0, account(name).failedLoginCount());
    }

    /** 応答が E-7 で、指定の欄の名前を持つことを確かめる。 */
    private static void assertFields(MvcResult result, String... fields) throws Exception {
        assertEquals(400, status(result));
        assertEquals(Set.of("code", "message", "fields"), keys(result));
        assertEquals("E-7", JsonPath.read(body(result), "$.code"));
        assertEquals(List.of(fields), JsonPath.read(body(result), "$.fields"));
    }

    /** 長さの上限を、コードポイントで数えることを確かめる。 */
    @Test
    void lengthLimitsAreCountedInCodePoints() throws Exception {
        String password = WIDE.repeat(128);
        String name = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);

        assertEquals(200, status(client.login(name, password)));
        // 100文字の名前は入力の形としては正しく、いない人なので E-8
        assertEquals(401, status(client.login(WIDE.repeat(100), password)));
    }

    /** 名前とパスワードの前後の空白を削らないことを確かめる。 */
    @Test
    void spacesAreNotTrimmed() throws Exception {
        String spaced = "  " + TestUsers.newPassword() + "　";
        String name = register(spaced, true, false);
        String blankPassword = "   　 ";
        String blankName = register(blankPassword, true, false);
        ApiClient client = new ApiClient(mockMvc);

        assertEquals(401, status(client.login(name, spaced.strip())));
        assertEquals(200, status(client.login(name, spaced)));
        assertEquals(200, status(client.login(blankName, blankPassword)));
        assertEquals(401, status(client.login(" " + blankName, blankPassword)));
        assertEquals(401, status(client.login(blankName + "　", blankPassword)));
    }

    /** NUL の文字を含む名前が、いない人と同じ扱いになることを確かめる。 */
    @Test
    void nameWithNulIsTreatedAsUnknown() throws Exception {
        assertEquals(401, status(new ApiClient(mockMvc).login("a\0b", "x")));
    }

    /** JSON として読めない本文、null、組でない本文は、両方の欄の E-7 になることを確かめる。 */
    @Test
    void unreadableOrNullBodyIsInvalidInput() throws Exception {
        ApiClient client = new ApiClient(mockMvc);

        for (String json : new String[] {"{broken", "", "null", "[]", "1", "\"text\""}) {
            assertFields(client.loginRaw(json), "loginName", "password");
        }
    }

    /** 数、真偽の値、組、並びは、文字に置き換えずに、その欄の E-7 になることを確かめる。 */
    @Test
    void nonTextValuesAreInvalidInputAndNotCounted() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);

        for (String value : new String[] {"1", "1.5", "true", "{}", "{\"a\":\"b\"}", "[]", "[\"a\"]"}) {
            assertFields(client.loginRaw("{\"loginName\":" + value + ",\"password\":\"x\"}"), "loginName");
            assertFields(client.loginRaw("{\"loginName\":\"" + name + "\",\"password\":" + value + "}"), "password");
        }

        assertEquals(0, account(name).failedLoginCount());
    }

    /** 対になっていないサロゲートは、照合の前に E-7 になり、失敗の回数に数えないことを確かめる。 */
    @Test
    void unpairedSurrogateIsInvalidInputAndNotCounted() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);

        assertFields(client.loginRaw("{\"loginName\":\"a\\ud800\",\"password\":\"x\"}"), "loginName");
        assertFields(client.loginRaw("{\"loginName\":\"" + name + "\",\"password\":\"\\udc00\"}"), "password");

        assertEquals(0, account(name).failedLoginCount());
    }

    /** 違う形式の要求は、本文のない 415 になることを確かめる。 */
    @Test
    void wrongContentTypeHasNoBody() throws Exception {
        ApiClient client = new ApiClient(mockMvc);
        client.fetchToken();

        MvcResult form = client.send(client.postWithToken("/api/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("loginName=a&password=b"));

        assertEquals(415, status(form));
        assertEquals("", body(form));
    }

    /** ログインの失敗の理由が違っても、応答が同じになることを確かめる。 */
    @Test
    void failureResponsesAreTheSame() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        String locked = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);
        for (int i = 0; i < 5; i++) {
            client.login(locked, "wrong");
        }

        MvcResult unknown = client.login(TestUsers.uniqueName(), password);
        MvcResult wrong = client.login(name, "wrong");
        MvcResult lockedResult = client.login(locked, password);

        for (MvcResult result : List.of(unknown, wrong, lockedResult)) {
            assertEquals(401, status(result));
            assertEquals(body(unknown), body(result));
            assertEquals(Set.of("code", "message"), keys(result));
            assertEquals("E-8", JsonPath.read(body(result), "$.code"));
            assertNull(result.getResponse().getCookie("SESSION"));
        }
    }

    /** 同時の失敗も漏れなく数え、ログインできなくなることを確かめる。 */
    @Test
    void concurrentFailuresLockTheAccount() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            calls.add(() -> status(new ApiClient(mockMvc).login(name, "wrong")));
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(5)) {
            for (Future<Integer> future : pool.invokeAll(calls)) {
                assertEquals(401, future.get());
            }
        }

        assertTrue(account(name).lockedUntil() != null);
        assertEquals(401, status(new ApiClient(mockMvc).login(name, password)));
    }

    /** 合言葉がないか違う送信は E-1 で拒み、何も変えないことを確かめる。 */
    @Test
    void missingOrWrongTokenIsRejectedWithoutChange() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        ApiClient client = new ApiClient(mockMvc);
        String json = "{\"loginName\":\"" + name + "\",\"password\":\"wrong\"}";

        MvcResult missing = client.send(post("/api/login").contentType(MediaType.APPLICATION_JSON).content(json));
        client.fetchToken();
        MvcResult wrong = client.send(post("/api/login").header("X-CSRF-TOKEN", "bad")
                .contentType(MediaType.APPLICATION_JSON).content(json));

        for (MvcResult result : List.of(missing, wrong)) {
            assertEquals(403, status(result));
            assertEquals("E-1", JsonPath.read(body(result), "$.code"));
            assertEquals(Set.of("code", "message"), keys(result));
        }
        assertEquals(0, account(name).failedLoginCount());

        client.login(name, password);
        assertEquals(403, status(client.send(post("/api/logout"))));
        assertEquals(200, status(client.send(get("/api/me"))));
    }

    /** 合言葉の確かめが、ログインの確かめより先であることを確かめる。 */
    @Test
    void forgedCheckComesBeforeLoginCheck() throws Exception {
        ApiClient client = new ApiClient(mockMvc);

        MvcResult withoutToken = client.send(post("/api/logout"));
        client.fetchToken();
        MvcResult withToken = client.send(client.postWithToken("/api/logout"));
        MvcResult me = new ApiClient(mockMvc).send(get("/api/me"));

        assertEquals(403, status(withoutToken));
        assertEquals("E-1", JsonPath.read(body(withoutToken), "$.code"));
        assertEquals(401, status(withToken));
        assertEquals("E-2", JsonPath.read(body(withToken), "$.code"));
        assertEquals(401, status(me));
        assertNull(me.getResponse().getCookie("SESSION"));
    }

    /** 挙げていない URL は、ログインの有無に応じて 401 か 403 で拒むことを確かめる。 */
    @Test
    void unlistedUrlsAreDenied() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, true);
        ApiClient anonymous = new ApiClient(mockMvc);
        ApiClient loggedIn = new ApiClient(mockMvc);
        loggedIn.login(name, password);
        loggedIn.fetchToken();
        anonymous.fetchToken();

        // 画面のファイル(/ と /index.html など)はログインなしで読めるので、ここには入れない(ScreenFileIntegrationTest)
        for (String path : List.of("/login", "/logout", "/error", "/api/login", "/api/logout", "/api/me/",
                "/api/applications")) {
            assertEquals(401, status(anonymous.send(get(path))), path);
            MvcResult denied = loggedIn.send(get(path));
            assertEquals(403, status(denied), path);
            assertEquals("", body(denied));
        }
        for (String path : List.of("/login", "/logout", "/error")) {
            assertEquals(401, status(anonymous.send(anonymous.postWithToken(path))), path);
            assertEquals(403, status(loggedIn.send(loggedIn.postWithToken(path))), path);
        }
    }

    /** 守りのヘッダーが付き、ほかのサイトからの読み取りを許さないことを確かめる。 */
    @Test
    void securityHeadersAndNoCors() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/csrf-token").secure(true)
                .header("Origin", "https://other.example.com")).andReturn();
        var response = result.getResponse();

        assertEquals("max-age=31536000 ; includeSubDomains", response.getHeader("Strict-Transport-Security"));
        assertEquals("default-src 'self'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'",
                response.getHeader("Content-Security-Policy"));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", response.getHeader("X-Frame-Options"));
        assertEquals("0", response.getHeader("X-XSS-Protection"));
        assertEquals("no-cache, no-store, max-age=0, must-revalidate", response.getHeader("Cache-Control"));
        assertEquals("no-cache", response.getHeader("Pragma"));
        assertEquals("0", response.getHeader("Expires"));
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
        MvcResult preflight = mockMvc.perform(options("/api/login")
                .header("Origin", "https://other.example.com")
                .header("Access-Control-Request-Method", "POST")).andReturn();
        assertNull(preflight.getResponse().getHeader("Access-Control-Allow-Origin"));
        assertNotEquals(200, status(preflight));
    }

    /** ログインの状態の Cookie に、HttpOnly、Secure、SameSite=Lax が付くことを確かめる。 */
    @Test
    void sessionCookieAttributes() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/csrf-token")).andReturn();

        String cookie = result.getResponse().getHeader("Set-Cookie");

        assertTrue(cookie.startsWith("SESSION="));
        assertTrue(cookie.contains("; HttpOnly"), cookie);
        assertTrue(cookie.contains("; Secure"), cookie);
        assertTrue(cookie.contains("; SameSite=Lax"), cookie);
    }

    /** 保存したログインの状態に、パスワードもハッシュも入らないことを確かめる。 */
    @Test
    void sessionHoldsNeitherPasswordNorHash() throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        new ApiClient(mockMvc).login(name, password);

        String primaryId = jdbc.queryForObject(
                "SELECT PRIMARY_ID FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?", String.class, name);
        List<byte[]> values = jdbc.query(
                "SELECT ATTRIBUTE_BYTES FROM SPRING_SESSION_ATTRIBUTES WHERE SESSION_PRIMARY_ID = ?",
                (row, number) -> row.getBytes(1), primaryId);

        assertFalse(values.isEmpty());
        for (byte[] value : values) {
            String text = new String(value, StandardCharsets.ISO_8859_1);
            assertFalse(text.contains(password));
            assertFalse(text.contains("argon2"));
        }
    }

    /** 操作が記録に残り、書かないと決めた値が出ないことを確かめる。 */
    @Test
    void operationsAreRecordedWithoutSecrets(CapturedOutput output) throws Exception {
        String password = TestUsers.newPassword();
        String name = register(password, true, false);
        long id = account(name).id();
        String unknown = TestUsers.uniqueName();
        ApiClient client = new ApiClient(mockMvc);
        client.login(unknown, password);
        for (int i = 0; i < 5; i++) {
            client.login(name, "wrong-" + password);
        }
        String other = TestUsers.uniqueName();
        String otherPassword = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.applicant(other, otherPassword));
        long otherId = account(other).id();
        client.login(other, otherPassword);
        String token = client.fetchToken();
        String sessionCookie = client.session.getValue();
        String sessionId = new String(java.util.Base64.getDecoder().decode(sessionCookie), StandardCharsets.UTF_8);
        client.send(post("/api/logout"));
        client.send(get("/api/" + other + "@example.com"));
        client.send(client.postWithToken("/api/logout"));
        new ApiClient(mockMvc).send(get("/api/me"));

        String log = output.getOut();
        assertTrue(log.contains("操作=ログインの失敗 利用する人=" + id));
        assertTrue(log.lines().anyMatch(line -> line.endsWith("操作=ログインの失敗")));
        assertTrue(log.contains("操作=しばらくログインできなくした 利用する人=" + id));
        assertTrue(log.contains("操作=ログインの成功 利用する人=" + otherId));
        assertTrue(log.contains("(E-1) 入口=POST /api/logout 利用する人=" + otherId));
        assertTrue(log.contains("操作=権限がなく拒んだ 入口=挙げていない URL 利用する人=" + otherId));
        assertTrue(log.contains("操作=ログアウト 利用する人=" + otherId));
        assertTrue(log.contains("(E-2) 入口=GET /api/me 利用する人=番号なし(ログインしていない)"));
        // 各行の先頭に日時が付く
        assertTrue(log.lines().filter(line -> line.contains("操作="))
                .allMatch(line -> line.matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}.*")));
        for (String secret : List.of(password, otherPassword, token, sessionCookie, sessionId, name, other,
                unknown, "@example.com", "argon2")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
    }

    /**
     * 対になっていないサロゲート(JSON の \ud800)のパスワードを送っても、予期しないエラーの 500 にならず、
     * 入力の誤り(E-7)か失敗(E-8)になることを確かめる。
     */
    @Test
    void unpairedSurrogatePasswordIsNotAnUnexpectedError() throws Exception {
        String name = register(TestUsers.newPassword(), true, false);
        for (String loginName : new String[] {name, TestUsers.uniqueName()}) {
            MvcResult result = new ApiClient(mockMvc)
                    .loginRaw("{\"loginName\":\"" + loginName + "\",\"password\":\"\\ud800\"}");

            int status = result.getResponse().getStatus();
            assertEquals(true, status == 400 || status == 401, "status=" + status + " body=" + body(result));
        }
    }

    /**
     * 改行できない空白(U+00A0)、細い空白(U+2009)、全角の空白だけのログインの名前は、空欄とみなして E-7 になることを
     * 確かめる(API の仕様書「入力の扱い」)。
     */
    @Test
    void loginNameOfOtherSpacesOnlyIsBlank() throws Exception {
        String password = TestUsers.newPassword();
        register(password, true, false);
        for (String blank : new String[] {"\u00A0", "\u00A0\u3000", "\u2009"}) {
            MvcResult result = new ApiClient(mockMvc).login(blank, password);

            assertEquals(400, result.getResponse().getStatus(), "U+" + Integer.toHexString(blank.charAt(0)));
            assertEquals("E-7", JsonPath.read(body(result), "$.code"));
        }
    }
}
