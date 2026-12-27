/*
 * 役割: E2E テストの「通し」(テスト計画書の T-3)のうち、画面のファイルの配り方の分。本物のサーバーに HTTP で送る。
 * 存在理由: 本物のサーバーでも、画面のファイルはログインなしで読め、ほかは拒むことを確かめるため。
 */
package com.example.expense.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.expense.support.ScreenFiles;
import com.example.expense.support.UseFakeMail;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/** 画面のファイルの通し。 */
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
class ScreenFileIT {

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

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
