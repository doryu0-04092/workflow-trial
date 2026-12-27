/*
 * 役割: 拒んだときの扱い(E-1、E-2、E-3、本文のない 403)の単体のテスト。
 * 存在理由: 拒んだ理由ごとに応答を分けて記録することと、URL に打たれた文字が記録に出ないことを確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.expense.dto.LoginUser;
import com.example.expense.service.OperationLog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import tools.jackson.databind.json.JsonMapper;

/** 拒んだときの扱い。 */
@ExtendWith(OutputCaptureExtension.class)
class SecurityErrorHandlersTest {

    private final OperationLog log = mock(OperationLog.class);

    private final ErrorResponseWriter writer = new ErrorResponseWriter(JsonMapper.shared());

    /** 呼び出しを確かめるための、偽物の記録を使う扱い。 */
    private final SecurityErrorHandlers handlers = new SecurityErrorHandlers(writer, log);

    /** 記録の文を確かめるための、本物の記録を使う扱い。 */
    private final SecurityErrorHandlers recordingHandlers =
            new SecurityErrorHandlers(writer, new OperationLog());

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/logout");

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    /** テストで入れたログインの情報を、ほかのテストに残さない。 */
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** 指定の値の人が、ログインしていることにする。 */
    private void loggedInAs(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    /** 拒む処理を動かして、応答を返す。 */
    private MockHttpServletResponse deny(String method, String uri) throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        recordingHandlers.handle(new MockHttpServletRequest(method, uri), response, new AccessDeniedException("x"));
        assertEquals(403, response.getStatus());
        return response;
    }

    /** ログインしていない人の要求は E-2 になり、記録されることを確かめる。 */
    @Test
    void entryPointReturnsE2() throws Exception {
        handlers.commence(request, response, new BadCredentialsException("x"));

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("\"E-2\""));
        verify(log).unauthenticatedRejected("POST", "/api/logout");
    }

    /** 合言葉の失敗は E-1 になり、記録されることを確かめる。 */
    @Test
    void csrfFailureReturnsE1() throws Exception {
        handlers.handle(request, response, new MissingCsrfTokenException("x"));

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("\"E-1\""));
        verify(log).forgedRequestRejected(null, "POST", "/api/logout");
    }

    /** ほかの拒否は本文のない 403 で、利用する人の番号を記録することを確かめる。 */
    @Test
    void otherDenialHasNoBodyAndRecordsUser() throws Exception {
        loggedInAs(new LoginUser(9, "n", "d", List.of()));

        handlers.handle(request, response, new AccessDeniedException("x"));

        assertEquals(403, response.getStatus());
        assertEquals("", response.getContentAsString());
        verify(log).forbiddenRejected(9L, "POST", "/api/logout");
    }

    /** ログインの情報が決めた形でないときは、番号なしで記録することを確かめる。 */
    @Test
    void unknownPrincipalHasNoNumber() throws Exception {
        loggedInAs("someone");

        handlers.handle(request, response, new AccessDeniedException("x"));

        verify(log).forbiddenRejected(null, "POST", "/api/logout");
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
