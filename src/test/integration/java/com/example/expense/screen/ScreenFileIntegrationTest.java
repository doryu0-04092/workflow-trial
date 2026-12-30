/*
 * 役割: 画面のファイルの入口の許可を、守りの設定とつないで確かめる(T-1b)。
 * 存在理由: 画面のファイルはログインなしで読め、挙げていない URL と GET 以外は今までどおり拒むことを確かめるため。
 */
package com.example.expense.screen;

import static com.example.expense.support.ScreenFiles.ROOT;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.expense.repository.UserRepository;
import com.example.expense.support.ApiClient;
import com.example.expense.support.ScreenFiles;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 画面のファイルの入口。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ScreenFileIntegrationTest {

    /** 挙げていない URL。css と js の下の、ないファイルの名前を含む。 */
    private static final List<String> UNLISTED =
            List.of("/css/none.css", "/js/none.js", "/favicon.ico", "/static/index.html");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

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
        for (String path : ScreenFiles.screenFiles()) {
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

    /** 画面のファイルへの GET 以外は、CSRF トークンがなければ E-1、CSRF トークンがあれば 401 か 403 になることを確かめる。 */
    @Test
    void otherMethodsOnScreenFilesAreDenied() throws Exception {
        ApiClient anonymous = new ApiClient(mockMvc);
        anonymous.fetchToken();
        ApiClient client = loggedIn();

        for (String path : List.of("/", "/index.html")) {
            MvcResult forged = mockMvc.perform(post(path)).andReturn();
            assertEquals(403, status(forged), path);
            assertEquals("E-1", JsonPath.read(
                    forged.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code"));
            assertEquals(401, status(anonymous.send(post(path).header("X-CSRF-TOKEN", anonymous.token))), path);
            assertEquals(403, status(client.send(post(path).header("X-CSRF-TOKEN", client.token))), path);
            // HEAD は CSRF トークンの確かめの対象ではないので、許可の確かめで拒む
            assertEquals(401, status(mockMvc.perform(head(path)).andReturn()), path);
            assertEquals(403, status(client.send(head(path))), path);
        }
    }
}
