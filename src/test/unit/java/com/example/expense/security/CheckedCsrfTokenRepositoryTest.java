/*
 * 役割: CSRF トークンの保存先を包む部品の単体のテスト。
 * 存在理由: CSRF トークンでない値を「ない」とし、遅れて読むときも確かめを通ることを確かめるため。
 */
package com.example.expense.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.log.OperationLog;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DeferredCsrfToken;

/** CSRF トークンの保存先。 */
class CheckedCsrfTokenRepositoryTest {

    /** 部品(HttpSessionCsrfTokenRepository)の初めの、CSRF トークンの名前。 */
    private static final String NAME = "org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository.CSRF_TOKEN";

    private final OperationLog log = mock(OperationLog.class);

    private final CheckedCsrfTokenRepository repository = new CheckedCsrfTokenRepository(log);

    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    /** ログインの状態がないときは null を返し、状態を作らないことを確かめる。 */
    @Test
    void noSessionHasNoToken() {
        assertNull(repository.loadToken(request));
        assertNull(request.getSession(false));
        verifyNoInteractions(log);
    }

    /** 値がないときは null を返し、記録しないことを確かめる。 */
    @Test
    void emptySessionHasNoToken() {
        request.getSession();

        assertNull(repository.loadToken(request));
        verifyNoInteractions(log);
    }

    /** 保存した CSRF トークンを、部品の初めの名前で読み、消せることを確かめる。 */
    @Test
    void savesLoadsAndRemoves() {
        CsrfToken token = repository.generateToken(request);

        repository.saveToken(token, request, response);

        assertSame(token, request.getSession().getAttribute(NAME));
        assertSame(token, repository.loadToken(request));
        repository.saveToken(null, request, response);
        assertNull(repository.loadToken(request));
        verifyNoInteractions(log);
    }

    /** CSRF トークンでない値は「ない」とし、記録を残すことを確かめる。 */
    @Test
    void otherValueIsTreatedAsMissing() {
        request.getSession().setAttribute(NAME, new SecurityContextImpl());

        assertNull(repository.loadToken(request));
        verify(log).sessionUnreadable();
    }

    /** 遅れて読むときも確かめを通り、新しい CSRF トークンを作って置き換えることを確かめる。 */
    @Test
    void deferredLoadReplacesOtherValue() {
        request.getSession().setAttribute(NAME, "text");

        DeferredCsrfToken deferred = repository.loadDeferredToken(request, response);
        CsrfToken token = deferred.get();

        assertTrue(deferred.isGenerated());
        assertNotNull(token.getToken());
        assertSame(token, request.getSession().getAttribute(NAME));
        verify(log).sessionUnreadable();
    }

    /** ログインの状態を読むことに失敗したら、「ない」にせず、例外のまま上げることを確かめる。 */
    @Test
    void sessionFailureIsNotSwallowed() {
        HttpServletRequest failing = mock(HttpServletRequest.class);
        HttpSession session = mock(HttpSession.class);
        when(failing.getSession(false)).thenReturn(session);
        IllegalStateException failure = new IllegalStateException();
        when(session.getAttribute(anyString())).thenThrow(failure);

        assertEquals(failure, assertThrows(IllegalStateException.class, () -> repository.loadToken(failing)));
        verifyNoInteractions(log);
    }
}
