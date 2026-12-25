/*
 * 役割: 設定の部品(拒んだときの扱い、予期しないエラーのフィルター、登録の呼び出し、時計と合言葉)の単体のテスト。
 * 存在理由: 呼ぶ先が失敗したときや、応答を送り始めたあとの扱いを、アプリを起こさずに確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.expense.dto.LoginUser;
import com.example.expense.service.ErrorRecorder;
import com.example.expense.service.OperationLog;
import com.example.expense.service.UserRegistrationService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import tools.jackson.databind.json.JsonMapper;

/** 設定の部品。 */
class ConfigPartsTest {

    private final OperationLog log = mock(OperationLog.class);

    private final ErrorResponseWriter writer = new ErrorResponseWriter(JsonMapper.shared());

    private final SecurityErrorHandlers handlers = new SecurityErrorHandlers(writer, log);

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/logout");

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void loggedInAs(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    @Test
    void entryPointReturnsE2() throws Exception {
        handlers.commence(request, response, new BadCredentialsException("x"));

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("\"E-2\""));
        verify(log).unauthenticatedRejected("POST", "/api/logout");
    }

    @Test
    void csrfFailureReturnsE1() throws Exception {
        handlers.handle(request, response, new MissingCsrfTokenException("x"));

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("\"E-1\""));
        verify(log).forgedRequestRejected(null, "POST", "/api/logout");
    }

    @Test
    void otherDenialHasNoBodyAndRecordsUser() throws Exception {
        loggedInAs(new LoginUser(9, "n", "d", List.of()));

        handlers.handle(request, response, new AccessDeniedException("x"));

        assertEquals(403, response.getStatus());
        assertEquals("", response.getContentAsString());
        verify(log).forbiddenRejected(9L, "POST", "/api/logout");
    }

    @Test
    void unknownPrincipalHasNoNumber() throws Exception {
        loggedInAs("someone");

        handlers.handle(request, response, new AccessDeniedException("x"));

        verify(log).forbiddenRejected(null, "POST", "/api/logout");
    }

    @Test
    void filterTurnsExceptionIntoInquiryNumber() throws Exception {
        ErrorRecorder recorder = mock(ErrorRecorder.class);
        when(recorder.record(any())).thenReturn("id-1");
        UnexpectedErrorFilter filter = new UnexpectedErrorFilter(recorder, writer);

        filter.doFilter(request, response, (req, res) -> {
            res.getWriter();
            throw new IllegalStateException("secret");
        });

        assertEquals(500, response.getStatus());
        assertEquals("{\"inquiryId\":\"id-1\"}", response.getContentAsString());
    }

    @Test
    void filterOnlyRecordsAfterResponseIsSent() throws Exception {
        ErrorRecorder recorder = mock(ErrorRecorder.class);
        UnexpectedErrorFilter filter = new UnexpectedErrorFilter(recorder, writer);

        filter.doFilter(request, response, (req, res) -> {
            res.flushBuffer();
            throw new IllegalStateException();
        });

        assertEquals(200, response.getStatus());
        assertEquals("", response.getContentAsString());
        verify(recorder).record(any());
    }

    @Test
    void filterPassesNormalRequest() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        new UnexpectedErrorFilter(mock(ErrorRecorder.class), writer).doFilter(request, response, chain);

        assertEquals(request, chain.getRequest());
    }

    @Test
    void runnerPassesRawValue() {
        UserRegistrationService registration = mock(UserRegistrationService.class);
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(
                new MapPropertySource("test", Map.of("app.users-json", "[\"${unknown}\"]")));

        new UserRegistrationRunner(environment, registration).run(null);

        verify(registration).register("[\"${unknown}\"]");
    }

    @Test
    void runnerPassesNullWhenNotSet() {
        UserRegistrationService registration = mock(UserRegistrationService.class);

        new UserRegistrationRunner(new StandardEnvironment(), registration).run(null);

        verify(registration).register(null);
    }

    @Test
    void securityParts() {
        SecurityConfig config = new SecurityConfig();

        assertInstanceOf(HttpSessionCsrfTokenRepository.class, config.csrfTokenRepository());
        assertEquals(java.time.ZoneOffset.UTC, config.clock().getZone());
        org.springframework.mock.web.MockHttpServletResponse cookieResponse = new MockHttpServletResponse();
        config.cookieSerializer().writeCookieValue(
                new org.springframework.session.web.http.CookieSerializer.CookieValue(
                        request, cookieResponse, "value"));
        String cookie = cookieResponse.getHeader("Set-Cookie");
        // 暗号化していない通信の要求でも、Secure を付ける
        assertTrue(cookie.contains("; Secure"));
        assertTrue(cookie.contains("; HttpOnly"));
        assertTrue(cookie.contains("; SameSite=Lax"));
    }
}
