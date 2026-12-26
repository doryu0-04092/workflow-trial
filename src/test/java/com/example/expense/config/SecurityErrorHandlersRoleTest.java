/*
 * 役割: 役割が足りないとき(E-3)と、挙げていない入口の、拒む処理の単体のテスト。
 * 存在理由: 2つの応答を分けることと、URL に打たれた文字が記録に出ないことを確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.service.OperationLog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

/** 拒んだときの扱い(役割)。 */
@ExtendWith(OutputCaptureExtension.class)
class SecurityErrorHandlersRoleTest {

    private final SecurityErrorHandlers handlers =
            new SecurityErrorHandlers(new ErrorResponseWriter(JsonMapper.shared()), new OperationLog());

    /** 拒む処理を動かして、応答を返す。 */
    private MockHttpServletResponse deny(String method, String uri) throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        handlers.handle(new MockHttpServletRequest(method, uri), response, new AccessDeniedException("x"));
        assertEquals(403, response.getStatus());
        return response;
    }

    /** 役割で分ける入口は、E-3 の本文を返し、番号が読めるときだけ書くことを確かめる。 */
    @Test
    void roleRestrictedEntriesReturnE3(CapturedOutput output) throws IOException {
        for (String[] entry : new String[][] {{"POST", "/api/applications"}, {"GET", "/api/applications/mine"},
            {"GET", "/api/applications/12"}, {"GET", "/api/applications/pending"},
            {"POST", "/api/applications/12/approve"}, {"POST", "/api/applications/12/reject"}}) {
            String body = deny(entry[0], entry[1]).getContentAsString(StandardCharsets.UTF_8);
            assertEquals("{\"code\":\"E-3\",\"message\":\"その操作はできません。\"}", body);
        }

        String log = output.getOut();
        assertTrue(log.contains("(E-3) 入口=POST /api/applications 利用する人=番号なし"));
        assertTrue(log.contains("(E-3) 入口=GET /api/applications/mine "));
        assertTrue(log.lines().anyMatch(line -> line.contains("(E-3) 入口=GET /api/applications/{番号} ")
                && line.endsWith(" 申請=12")));
    }

    /** 読めない番号(記号、改行。符号にした形と戻した形)では、打たれた文字を書かないことを確かめる。 */
    @Test
    void unreadableNumberIsNotWritten(CapturedOutput output) throws IOException {
        for (String id : new String[] {"<secret>", "%3Csecret%3E", "secret\nsecret", "secret%0Asecret"}) {
            deny("GET", "/api/applications/" + id);
        }

        assertFalse(output.getOut().contains("secret"));
        assertFalse(output.getOut().contains("申請="));
        assertTrue(output.getOut().contains("(E-3) 入口=GET /api/applications/{番号} "));
    }

    /** 挙げていない入口は、本文のない 403 のままであることを確かめる。 */
    @Test
    void unlistedEntriesHaveNoBody() throws IOException {
        for (String[] entry : new String[][] {{"POST", "/api/applications/pending"},
            {"GET", "/api/applications/1/approve"}, {"PUT", "/api/applications/1"}, {"GET", "/api/applications"}}) {
            assertEquals("", deny(entry[0], entry[1]).getContentAsString(), entry[1]);
        }
    }
}
