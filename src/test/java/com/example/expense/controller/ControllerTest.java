/*
 * 役割: 受け口(コントローラー)の単体のテスト。
 * 存在理由: 呼ぶ順(入力の確かめ、サービス、ログインの状態の作り直し)と、呼んだ先が失敗したときの動きを確かめるため。
 */
package com.example.expense.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.dto.ErrorResponse;
import com.example.expense.dto.LoginRequest;
import com.example.expense.dto.LoginUser;
import com.example.expense.dto.Role;
import com.example.expense.dto.UserResponse;
import com.example.expense.service.ErrorRecorder;
import com.example.expense.service.LoginService;
import com.example.expense.service.OperationLog;
import jakarta.servlet.RequestDispatcher;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.HttpRequestMethodNotSupportedException;

/** 受け口。 */
class ControllerTest {

    private final LoginService loginService = mock(LoginService.class);

    private final OperationLog log = mock(OperationLog.class);

    private final HttpSessionCsrfTokenRepository csrf = new HttpSessionCsrfTokenRepository();

    private final AuthController controller = new AuthController(loginService, log, csrf);

    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private final LoginUser user = new LoginUser(1, "name", "表示", List.of(Role.APPLICANT));

    private final ErrorRecorder recorder = mock(ErrorRecorder.class);

    /** テストで入れたログインの情報を、ほかのテストに残さない。 */
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** 入力の形が違うときは、サービスを呼ばないことを確かめる。 */
    @Test
    void invalidInputDoesNotCallService() {
        ResponseEntity<Object> result = controller.login(new LoginRequest("", "x"), request, response);

        assertEquals(HttpStatus.BAD_REQUEST, result.getStatusCode());
        assertEquals(ErrorResponse.invalidInput(List.of("loginName")), result.getBody());
        verifyNoInteractions(loginService);
    }

    /** 読めないログインの本文は、両方の欄の E-7 になり、サービスを呼ばないことを確かめる。 */
    @Test
    void unreadableLoginBodyIsInvalidInput() {
        var result = controller.unreadableLoginBody();

        assertEquals(HttpStatus.BAD_REQUEST, result.getStatusCode());
        assertEquals(ErrorResponse.invalidInput(List.of("loginName", "password")), result.getBody());
        verifyNoInteractions(loginService);
    }

    /** ログインに失敗したとき、今の状態に触れないことを確かめる。 */
    @Test
    void failureDoesNotTouchSession() {
        MockHttpSession session = new MockHttpSession();
        request.setSession(session);
        when(loginService.login("name", "pw")).thenReturn(Optional.empty());

        ResponseEntity<Object> result = controller.login(new LoginRequest("name", "pw"), request, response);

        assertEquals(HttpStatus.UNAUTHORIZED, result.getStatusCode());
        assertEquals(ErrorResponse.LOGIN_FAILED, result.getBody());
        assertEquals(false, session.isInvalid());
    }

    /** 成功したら前の状態を捨て、新しい状態と合言葉を作ることを確かめる。 */
    @Test
    void successCreatesNewSessionWithToken() {
        MockHttpSession previous = new MockHttpSession();
        request.setSession(previous);
        when(loginService.login("name", "pw")).thenReturn(Optional.of(user));

        ResponseEntity<Object> result = controller.login(new LoginRequest("name", "pw"), request, response);

        assertEquals(new UserResponse("表示", List.of(Role.APPLICANT)), result.getBody());
        assertTrue(previous.isInvalid());
        assertNotNull(request.getSession(false).getAttribute("SPRING_SECURITY_CONTEXT"));
        assertNotNull(csrf.loadToken(request));
    }

    /** 前の状態がなくても、ログインの状態ができることを確かめる。 */
    @Test
    void successWithoutPreviousSession() {
        when(loginService.login("name", "pw")).thenReturn(Optional.of(user));

        controller.login(new LoginRequest("name", "pw"), request, response);

        assertNotNull(request.getSession(false));
    }

    /** サービスの例外はそのまま上がり、ログインの状態を作らないことを確かめる。 */
    @Test
    void serviceFailureIsNotCaughtAndMakesNoSession() {
        when(loginService.login("name", "pw")).thenThrow(new IllegalStateException());

        assertThrows(IllegalStateException.class,
                () -> controller.login(new LoginRequest("name", "pw"), request, response));
        assertNull(request.getSession(false));
    }

    /** ログアウトで状態が消え、記録されることを確かめる。 */
    @Test
    void logoutInvalidatesSession() {
        MockHttpSession session = new MockHttpSession();
        request.setSession(session);

        ResponseEntity<Void> result = controller.logout(user, null, request, response);

        assertEquals(HttpStatus.NO_CONTENT, result.getStatusCode());
        assertTrue(session.isInvalid());
        verify(log).loggedOut(1);
    }

    /** 自分の確認と、合言葉の受け取りの応答の中身を確かめる。 */
    @Test
    void meAndCsrfToken() {
        assertEquals("表示", controller.me(user).displayName());
        var token = csrf.generateToken(request);
        assertEquals(token.getToken(), controller.csrfToken(token).token());
        assertEquals("X-CSRF-TOKEN", controller.csrfToken(token).headerName());
    }

    /** 予期しない例外は番号だけを返し、ほかは決まった状態コードになることを確かめる。 */
    @Test
    void exceptionHandlerHidesUnexpectedError() {
        when(recorder.record(any())).thenReturn("id");
        ApiExceptionHandler handler = new ApiExceptionHandler(recorder);

        var unexpected = handler.handle(new IllegalStateException("secret"));
        var known = handler.handle(new HttpRequestMethodNotSupportedException("PUT"));

        assertEquals(500, unexpected.getStatusCode().value());
        assertEquals("id", unexpected.getBody().inquiryId());
        assertEquals(405, known.getStatusCode().value());
        assertNull(known.getBody());
        assertEquals(400, handler.unreadableBody().getStatusCode().value());
    }

    /** 400 番台は、本文も記録もなしで状態コードを保つことを確かめる。 */
    @Test
    void errorPageKeepsClientStatusWithoutBody() {
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 400);

        var result = new ErrorPageController(recorder).error(request);

        assertEquals(400, result.getStatusCode().value());
        assertNull(result.getBody());
        verifyNoInteractions(recorder);
    }

    /** 500 番台は、記録して問い合わせ番号を返すことを確かめる。 */
    @Test
    void errorPageReturnsInquiryNumberForServerError() {
        IllegalStateException error = new IllegalStateException();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 503);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, error);
        when(recorder.record(error)).thenReturn("id");

        var result = new ErrorPageController(recorder).error(request);

        assertEquals(503, result.getStatusCode().value());
        assertEquals("id", result.getBody().inquiryId());
    }

    /** 状態コードがないときは、500 として扱うことを確かめる。 */
    @Test
    void errorPageWithoutStatusIsServerError() {
        when(recorder.record(null)).thenReturn("id");

        var result = new ErrorPageController(recorder).error(request);

        assertEquals(500, result.getStatusCode().value());
        assertEquals("id", result.getBody().inquiryId());
    }
}
