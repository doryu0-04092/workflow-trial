/*
 * 役割: E2E テストの「通し」(テスト計画書の T-3)のうち、画面のファイルの配り方の分。本物のサーバーに HTTP で送る。
 * 存在理由: 本物のサーバーでも、画面のファイルはログインなしで読め、ほかは拒むことを確かめるため。
 */
package com.example.expense.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.repository.UserRepository;
import com.example.expense.support.ScreenFiles;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

/** 画面のファイルの通し。 */
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
class ScreenFileIT {

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    /** 画面のファイルの応答に付く、守りのヘッダーの値。 */
    private static final Map<String, String> SCREEN_HEADERS = Map.of(
            "Cache-Control", "no-cache, no-store, max-age=0, must-revalidate",
            "Pragma", "no-cache",
            "Expires", "0",
            "X-Content-Type-Options", "nosniff",
            "X-Frame-Options", "DENY",
            "X-XSS-Protection", "0",
            "Content-Security-Policy",
            "default-src 'self'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    private HttpResponse<byte[]> send(String method, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    /** すべての画面のファイルと / が、ログインなしで中身のとおり読めることを確かめる。 */
    @Test
    void everyScreenFileCanBeReadWithoutLogin() throws Exception {
        Path root = Path.of("src/main/resources/static");
        for (String path : ScreenFiles.screenFiles()) {
            HttpResponse<byte[]> response = send("GET", path);
            assertEquals(200, response.statusCode(), path);
            assertArrayEquals(Files.readAllBytes(root.resolve(path.substring(1))), response.body(), path);
        }
        HttpResponse<byte[]> top = send("GET", "/");
        assertEquals(200, top.statusCode());
        assertArrayEquals(Files.readAllBytes(root.resolve("index.html")), top.body());
    }

    /**
     * ログインしている人が画面のファイルをすべて読んでも、ログインの状態の最後に使った時刻が変わらず、
     * 応答のヘッダーが決めたとおりで、Cookie を返さないことを確かめる。続く API では時刻が進む。
     */
    @Test
    void loggedInReadingScreenFilesDoesNotTouchSession() throws Exception {
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.applicant(name, password));
        HttpResponse<String> first = client.send(api("/api/csrf-token", null).build(),
                HttpResponse.BodyHandlers.ofString());
        HttpRequest login = api("/api/login", sessionCookie(first))
                .header("Content-Type", "application/json")
                .header("X-CSRF-TOKEN", JsonPath.read(first.body(), "$.token"))
                .POST(HttpRequest.BodyPublishers.ofString(
                        JsonMapper.shared().writeValueAsString(Map.of("loginName", name, "password", password))))
                .build();
        HttpResponse<String> loggedIn = client.send(login, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, loggedIn.statusCode());
        String cookie = sessionCookie(loggedIn);
        String sessionId = new String(Base64.getDecoder().decode(cookie.substring("SESSION=".length())),
                StandardCharsets.UTF_8);
        // 読み書きされれば時刻が変わると分かるように、過去にずらしておく
        assertEquals(1, jdbc.update("UPDATE spring_session SET last_access_time = last_access_time - ?"
                + " WHERE session_id = ?", 10L * 60 * 1000, sessionId));
        long before = lastAccessTime(sessionId);

        List<String> paths = new ArrayList<>(ScreenFiles.screenFiles());
        paths.add("/");
        paths.add("/s5-detail.html?id=1");
        for (String path : paths) {
            HttpResponse<Void> response =
                    client.send(api(path, cookie).build(), HttpResponse.BodyHandlers.discarding());
            assertEquals(200, response.statusCode(), path);
            assertTrue(response.headers().allValues("Set-Cookie").isEmpty(), path);
            SCREEN_HEADERS.forEach((header, value) ->
                    assertEquals(List.of(value), response.headers().allValues(header), path + " " + header));
        }
        assertEquals(before, lastAccessTime(sessionId));

        assertEquals(200, client.send(api("/api/me", cookie).build(), HttpResponse.BodyHandlers.discarding())
                .statusCode());
        assertTrue(lastAccessTime(sessionId) > before);
    }

    /** Cookie(あるとき)を付けた GET の要求。 */
    private HttpRequest.Builder api(String path, String cookie) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return request;
    }

    /** 応答が返した、ログインの状態の Cookie(名前=値)。 */
    private static String sessionCookie(HttpResponse<?> response) {
        String value = response.headers().allValues("Set-Cookie").stream()
                .filter(header -> header.startsWith("SESSION=")).findFirst().orElseThrow();
        return value.substring(0, value.indexOf(';'));
    }

    private long lastAccessTime(String sessionId) {
        return jdbc.queryForObject(
                "SELECT last_access_time FROM spring_session WHERE session_id = ?", Long.class, sessionId);
    }

    /** 挙げていない URL と、画面のファイルへの GET 以外が拒まれることを確かめる。 */
    @Test
    void unlistedUrlsAndOtherMethodsAreDenied() throws Exception {
        for (String path : new String[] {"/css/none.css", "/js/none.js", "/favicon.ico"}) {
            assertEquals(401, send("GET", path).statusCode(), path);
        }
        for (String path : ScreenFiles.screenFiles()) {
            assertEquals(403, send("POST", path).statusCode(), path);
            assertEquals(401, send("HEAD", path).statusCode(), path);
        }
    }
}
