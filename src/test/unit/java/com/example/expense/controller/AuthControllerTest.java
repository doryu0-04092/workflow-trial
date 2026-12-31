/*
 * 役割: ログインの受け口の単体のテスト。
 * 存在理由: ログインに成功したときの、ログインの状態と CSRF トークンの作り直しを確かめるため。
 */
package com.example.expense.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.expense.domain.LoginUser;
import com.example.expense.domain.Role;
import com.example.expense.dto.LoginRequest;
import com.example.expense.dto.UserResponse;
import com.example.expense.log.OperationLog;
import com.example.expense.service.LoginService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

/** ログインの受け口。 */
class AuthControllerTest {

    private final LoginService loginService = mock(LoginService.class);

    private final OperationLog log = mock(OperationLog.class);

    private final HttpSessionCsrfTokenRepository csrf = new HttpSessionCsrfTokenRepository();

    private final AuthController controller = new AuthController(loginService, log, csrf);

    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private final LoginUser user = new LoginUser(1, "name", "表示", List.of(Role.APPLICANT));

    /** テストで入れたログインの情報を、ほかのテストに残さない。 */
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** 成功したら前の状態を捨て、新しい状態と CSRF トークンを作ることを確かめる。 */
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
}
