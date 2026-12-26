/*
 * 役割: ログインの照合の進め方の単体のテスト。
 * 存在理由: どの失敗の理由でも照合が1回行われ、呼ぶ順(照合のあとで回数の扱い)が守られることを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.dto.LoginUser;
import com.example.expense.dto.Role;
import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.crypto.password.PasswordEncoder;

/** 照合。 */
class LoginServiceTest {

    private final UserRepository users = mock(UserRepository.class);

    private final LoginAttemptService attempts = mock(LoginAttemptService.class);

    private final OperationLog log = mock(OperationLog.class);

    private final PasswordEncoder encoder = mock(PasswordEncoder.class);

    private LoginService service;

    private final UserAccount user =
            new UserAccount(7L, "name", "表示", "a@example.com", "stored", true, true, 0, null);

    /** 偽の部品をそろえて、確かめる対象を作る。 */
    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenReturn("dummy");
        when(users.findByLoginName("name")).thenReturn(Optional.of(user));
        service = new LoginService(users, attempts, log, encoder);
    }

    /** 回数の扱いが返す結果を決める。 */
    private void outcome(LoginAttemptService.Outcome outcome, UserAccount found) {
        when(attempts.record(anyString(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(new LoginAttemptService.Attempt(outcome, found));
    }

    /** 照合のあとで回数を扱い、成功なら利用する人を返すことを確かめる。 */
    @Test
    void successReturnsUserAfterMatchingThenRecording() {
        when(encoder.matches("pw", "stored")).thenReturn(true);
        outcome(LoginAttemptService.Outcome.SUCCESS, user);

        Optional<LoginUser> result = service.login("name", "pw");

        assertEquals(new LoginUser(7, "name", "表示", List.of(Role.APPLICANT, Role.APPROVER)), result.orElseThrow());
        InOrder order = inOrder(encoder, attempts);
        order.verify(encoder).matches("pw", "stored");
        order.verify(attempts).record("name", true);
        verify(log).loginSucceeded(7);
    }

    /** 役割のない行は、空の役割になることを確かめる。 */
    @Test
    void userWithoutRolesGetsEmptyRoles() {
        UserAccount none = new UserAccount(8L, "name", "d", "e", "stored", false, false, 0, null);
        when(encoder.matches("pw", "stored")).thenReturn(true);
        outcome(LoginAttemptService.Outcome.SUCCESS, none);

        assertEquals(List.of(), service.login("name", "pw").orElseThrow().roles());
    }

    /** いない名前でも、偽のハッシュと1回照合することを確かめる。 */
    @Test
    void unknownNameStillMatchesOnceWithDummyHash() {
        when(users.findByLoginName("nobody")).thenReturn(Optional.empty());
        outcome(LoginAttemptService.Outcome.UNKNOWN, null);

        assertEquals(Optional.empty(), service.login("nobody", "pw"));

        verify(encoder, times(1)).matches("pw", "dummy");
        verify(log).loginFailed(null);
    }

    /** NUL の文字を含む名前は、読まずに照合だけすることを確かめる。 */
    @Test
    void nameWithNulIsNotReadButStillMatched() {
        outcome(LoginAttemptService.Outcome.UNKNOWN, null);

        assertEquals(Optional.empty(), service.login("a\0", "pw"));

        verify(users, never()).findByLoginName(anyString());
        verify(encoder).matches("pw", "dummy");
    }

    /** パスワードの違いと期限内の、どちらでも照合が1回で、空を返すことを確かめる。 */
    @Test
    void wrongPasswordAndLockedMatchOnce() {
        outcome(LoginAttemptService.Outcome.WRONG_PASSWORD, user);
        assertEquals(Optional.empty(), service.login("name", "pw"));
        verify(encoder, times(1)).matches("pw", "stored");
        verify(attempts).record("name", false);

        clearInvocations(encoder);
        when(encoder.matches("pw", "stored")).thenReturn(true);
        outcome(LoginAttemptService.Outcome.LOCKED, user);
        assertEquals(Optional.empty(), service.login("name", "pw"));
        verify(encoder, times(1)).matches("pw", "stored");
        verify(log, never()).locked(7);
    }

    /** この失敗でログインできなくなったことを、記録することを確かめる。 */
    @Test
    void newlyLockedIsRecorded() {
        outcome(LoginAttemptService.Outcome.NOW_LOCKED, user);

        service.login("name", "pw");

        verify(log).loginFailed(7L);
        verify(log).locked(7);
    }

    /** 読み出しの失敗は、パスワードの違いとせず例外になることを確かめる。 */
    @Test
    void databaseFailureIsNotTreatedAsWrongPassword() {
        when(users.findByLoginName("name")).thenThrow(new IllegalStateException());

        assertThrows(InternalAuthenticationServiceException.class, () -> service.login("name", "pw"));
        verify(attempts, never()).record(any(), org.mockito.ArgumentMatchers.anyBoolean());
        verifyNoInteractions(log);
    }
}
