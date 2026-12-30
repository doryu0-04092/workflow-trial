/*
 * 役割: 結合のテストで、ブラウザーのように Cookie と CSRF トークンを持って API を呼ぶ部品。
 * 存在理由: テスト用の部品で CSRF トークンを差し込まず、本物の受け取り(API-10)を通すため。
 */
package com.example.expense.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Cookie と CSRF トークンを覚えて要求を送る。 */
public class ApiClient {

    private final MockMvc mockMvc;

    /** 今のログインの状態の Cookie(ないときは null)。 */
    public Cookie session;

    /** 最後に受け取った CSRF トークン。 */
    public String token;

    /** 要求を送る先のテスト用の部品を受け取る。 */
    public ApiClient(MockMvc mockMvc) {
        this.mockMvc = mockMvc;
    }

    /** 要求を送り、応答が Cookie を付けていれば覚える。 */
    public MvcResult send(MockHttpServletRequestBuilder request) throws Exception {
        if (session != null) {
            request.cookie(session);
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        Cookie cookie = result.getResponse().getCookie("SESSION");
        if (cookie != null) {
            session = cookie.getValue().isEmpty() ? null : cookie;
        }
        return result;
    }

    /** CSRF トークンを受け取る。 */
    public String fetchToken() throws Exception {
        MvcResult result = send(get("/api/csrf-token"));
        token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");
        return token;
    }

    /** 覚えている CSRF トークンを付けた POST を作る。 */
    public MockHttpServletRequestBuilder postWithToken(String path) {
        return post(path).header("X-CSRF-TOKEN", token);
    }

    /** CSRF トークンを受け取ってから、本文をそのまま送ってログインする。 */
    public MvcResult loginRaw(String json) throws Exception {
        fetchToken();
        return send(postWithToken("/api/login").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** ログインする。 */
    public MvcResult login(String loginName, String password) throws Exception {
        return loginRaw(JsonMapper.shared().writeValueAsString(Map.of("loginName", loginName, "password", password)));
    }
}
