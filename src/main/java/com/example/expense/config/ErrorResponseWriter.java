/*
 * 役割: 受け口より手前(フィルター)で出すエラーの応答を書く。
 * 存在理由: Spring Security などが出すエラーも、受け口と同じ JSON の形にするため。
 */
package com.example.expense.config;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** エラーの応答を書く部品。 */
@Component
public class ErrorResponseWriter {

    private final JsonMapper jsonMapper;

    /** 本文を JSON にする部品を受け取る。 */
    public ErrorResponseWriter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    /** 状態コードと JSON の本文を書く。 */
    public void write(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        byte[] json = jsonMapper.writeValueAsBytes(body);
        try {
            response.getOutputStream().write(json);
        } catch (IllegalStateException e) {
            // 途中で失敗した処理が、すでに文字の出口(getWriter)を取っているときは、そちらに書く
            response.getWriter().write(new String(json, StandardCharsets.UTF_8));
        }
    }
}
