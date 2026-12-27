/*
 * 役割: 画面のファイルの入口の許可を、守りの設定とつないで確かめる(T-1b)。
 * 存在理由: 画面のファイルはログインなしで読め、挙げていない URL と GET 以外は今までどおり拒むことを確かめるため。
 */
package com.example.expense;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.example.expense.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 画面のファイルの入口。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ScreenFileIntegrationTest {

    private static final Path ROOT = Path.of("src/main/resources/static");

    /** 挙げていない URL。css と js の下の、ないファイルの名前を含む。 */
    private static final List<String> UNLISTED = List.of("/css/", "/js/", "/css/none.css", "/js/none.js",
            "/favicon.ico", "/static/index.html", "/s2-my-applications", "/index.html/", "/INDEX.HTML");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    /** 画面のファイルの URL(static の下のすべてのファイル)。 */
    static List<String> screenFiles() throws IOException {
        try (Stream<Path> paths = Files.walk(ROOT)) {
            return paths.filter(Files::isRegularFile)
                    .map(path -> "/" + ROOT.relativize(path).toString().replace('\\', '/'))
                    .sorted().toList();
        }
    }

    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    /** ログインしている人を作る。 */
    private ApiClient loggedIn() throws Exception {
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.account(name, password, true, true));
        ApiClient client = new ApiClient(mockMvc);
        client.login(name, password);
        client.fetchToken();
        return client;
    }

    /** static の下のすべてのファイルが、ログインなしで、状態を作らずに、中身のとおり読めることを確かめる。 */
    @Test
    void everyScreenFileCanBeReadWithoutLogin() throws Exception {
        for (String path : screenFiles()) {
            MvcResult result = mockMvc.perform(get(path)).andReturn();

            assertEquals(200, status(result), path);
            assertArrayEquals(Files.readAllBytes(ROOT.resolve(path.substring(1))),
                    result.getResponse().getContentAsByteArray(), path);
            assertNull(result.getResponse().getCookie("SESSION"), path);
            assertNotNull(result.getResponse().getHeader("Content-Security-Policy"), path);
        }
        MvcResult root = mockMvc.perform(get("/")).andReturn();
        assertEquals(200, status(root));
        assertEquals("index.html", root.getResponse().getForwardedUrl());
    }

    /** ログインした人も、画面のファイルを読めることを確かめる。 */
    @Test
    void loggedInPersonCanReadScreenFiles() throws Exception {
        ApiClient client = loggedIn();
        for (String path : screenFiles()) {
            assertEquals(200, status(client.send(get(path))), path);
        }
    }

    /** 挙げていない URL は、ログインしていなければ 401、ログインしていれば本文のない 403 になることを確かめる。 */
    @Test
    void unlistedFilesAreDenied() throws Exception {
        ApiClient anonymous = new ApiClient(mockMvc);
        ApiClient client = loggedIn();

        for (String path : UNLISTED) {
            assertEquals(401, status(anonymous.send(get(path))), path);
            MvcResult denied = client.send(get(path));
            assertEquals(403, status(denied), path);
            assertEquals("", denied.getResponse().getContentAsString(StandardCharsets.UTF_8), path);
        }
    }

    /** 画面のファイルへの GET 以外は、合言葉がなければ E-1、合言葉があれば 401 か 403 になることを確かめる。 */
    @Test
    void otherMethodsOnScreenFilesAreDenied() throws Exception {
        ApiClient anonymous = new ApiClient(mockMvc);
        anonymous.fetchToken();
        ApiClient client = loggedIn();
        List<String> paths = Stream.concat(Stream.of("/"), screenFiles().stream()).toList();

        for (String path : paths) {
            for (HttpMethod method : new HttpMethod[] {
                HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE}) {
                MvcResult forged = mockMvc.perform(request(method, path)).andReturn();
                assertEquals(403, status(forged), method + " " + path);
                assertEquals("E-1", JsonPath.read(
                        forged.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code"));
                assertEquals(401, status(anonymous.send(
                        request(method, path).header("X-CSRF-TOKEN", anonymous.token))), method + " " + path);
                assertEquals(403, status(client.send(
                        request(method, path).header("X-CSRF-TOKEN", client.token))), method + " " + path);
            }
            // HEAD は合言葉の確かめの対象ではないので、許可の確かめで拒む
            assertEquals(401, status(mockMvc.perform(head(path)).andReturn()), path);
            assertEquals(403, status(client.send(head(path))), path);
        }
    }
}
