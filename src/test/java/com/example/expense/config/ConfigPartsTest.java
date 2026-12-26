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

    /** テストで入れたログインの情報を、ほかのテストに残さない。 */
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** 指定の値の人が、ログインしていることにする。 */
    private void loggedInAs(Object principal) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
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

    /** 後ろの処理の例外が、問い合わせ番号だけの 500 になることを確かめる。 */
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

    /** 応答を送ったあとの例外は、記録だけにすることを確かめる。 */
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

    /** 例外がなければ、要求がそのまま後ろに渡ることを確かめる。 */
    @Test
    void filterPassesNormalRequest() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        new UnexpectedErrorFilter(mock(ErrorRecorder.class), writer).doFilter(request, response, chain);

        assertEquals(request, chain.getRequest());
    }

    /** 設定の値を、中の置き換えをせずに登録に渡すことを確かめる。 */
    @Test
    void runnerPassesRawValue() {
        UserRegistrationService registration = mock(UserRegistrationService.class);
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(
                new MapPropertySource("test", Map.of("app.users-json", "[\"${unknown}\"]")));

        new UserRegistrationRunner(environment, registration).run(null);

        verify(registration).register("[\"${unknown}\"]");
    }

    /** 設定がないときは、null を登録に渡すことを確かめる。 */
    @Test
    void runnerPassesNullWhenNotSet() {
        UserRegistrationService registration = mock(UserRegistrationService.class);

        new UserRegistrationRunner(new StandardEnvironment(), registration).run(null);

        verify(registration).register(null);
    }

    /** 合言葉の保存先、時計、Cookie の指定が、決めたとおりであることを確かめる。 */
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

    /** 承認と却下だけは multipart として読み分けず、ほかの入口は読み分けることを確かめる。 */
    @Test
    void decisionsAreNotReadAsMultipart() {
        org.springframework.web.multipart.MultipartResolver resolver = new MultipartConfig().multipartResolver();
        for (String[] entry : new String[][] {{"/api/applications/1/approve", "false"},
            {"/api/applications/abc/reject", "false"}, {"/api/applications", "true"}, {"/api/login", "true"}}) {
            MockHttpServletRequest multipart = new MockHttpServletRequest("POST", entry[0]);
            multipart.setContentType("multipart/form-data");
            assertEquals(Boolean.parseBoolean(entry[1]), resolver.isMultipart(multipart), entry[0]);
        }
        MockHttpServletRequest json = new MockHttpServletRequest("POST", "/api/applications");
        json.setContentType("application/json");
        org.junit.jupiter.api.Assertions.assertFalse(resolver.isMultipart(json));
    }
}
