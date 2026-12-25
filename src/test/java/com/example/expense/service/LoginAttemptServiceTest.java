/*
 * 役割: 失敗の回数と期限の扱いの単体のテスト。
 * 存在理由: 5回と15分の境目、期限内は何も変えないことを、時計を固定して確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 回数と期限。 */
class LoginAttemptServiceTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");

    private final UserRepository users = mock(UserRepository.class);

    private final LoginAttemptService service =
            new LoginAttemptService(users, Clock.fixed(NOW, ZoneOffset.UTC));

    /** 指定の失敗の回数と期限を持つ人が、保存されていることにする。 */
    private void stored(int failures, Instant lockedUntil) {
        when(users.findByLoginNameForUpdate("name")).thenReturn(Optional.of(new UserAccount(
                1L, "name", "d", "a@example.com", "hash", true, false, failures, lockedUntil)));
    }

    /** 照合の結果を渡して、扱いの結果を受け取る。 */
    private LoginAttemptService.Outcome record(boolean matched) {
        return service.record("name", matched).outcome();
    }

    /** 回数と期限を書き換えていないことを確かめる。 */
    private void verifyNoUpdate() {
        verify(users, never()).updateLoginFailure(anyLong(), anyInt(), any());
    }

    /** いない名前は、書き換えずに「いない」となることを確かめる。 */
    @Test
    void unknownName() {
        when(users.findByLoginNameForUpdate("name")).thenReturn(Optional.empty());

        LoginAttemptService.Attempt attempt = service.record("name", false);

        assertEquals(LoginAttemptService.Outcome.UNKNOWN, attempt.outcome());
        assertNull(attempt.user());
        verifyNoUpdate();
    }

    /** NUL の文字を含む名前は、読み出さないことを確かめる。 */
    @Test
    void nameWithNulIsNotRead() {
        assertEquals(LoginAttemptService.Outcome.UNKNOWN, service.record("a\0", false).outcome());
        verify(users, never()).findByLoginNameForUpdate(anyString());
    }

    /** 4回目の失敗は、回数を数えるだけであることを確かめる。 */
    @Test
    void fourthFailureCounts() {
        stored(3, null);

        assertEquals(LoginAttemptService.Outcome.WRONG_PASSWORD, record(false));
        verify(users).updateLoginFailure(1, 4, null);
    }

    /** 5回目の失敗で、期限を決めて回数を戻すことを確かめる。 */
    @Test
    void fifthFailureLocksAndResetsCount() {
        stored(4, null);

        assertEquals(LoginAttemptService.Outcome.NOW_LOCKED, record(false));
        verify(users).updateLoginFailure(1, 0, NOW.plusSeconds(900));
    }

    /** 期限内は、合否にかかわらず何も変えないことを確かめる。 */
    @Test
    void lockedDoesNotChangeAnything() {
        stored(0, NOW.plusSeconds(1));

        assertEquals(LoginAttemptService.Outcome.LOCKED, record(true));
        assertEquals(LoginAttemptService.Outcome.LOCKED, record(false));
        verifyNoUpdate();
    }

    /** 期限ちょうどは、ログインできることを確かめる。 */
    @Test
    void deadlineItselfIsNotLocked() {
        stored(0, NOW);

        assertEquals(LoginAttemptService.Outcome.SUCCESS, record(true));
        verify(users).updateLoginFailure(1, 0, null);
    }

    /** 書き換えの例外を、握りつぶさないことを確かめる。 */
    @Test
    void updateFailureIsNotSwallowed() {
        stored(0, null);
        doThrow(new IllegalStateException()).when(users).updateLoginFailure(anyLong(), anyInt(), any());

        assertThrows(IllegalStateException.class, () -> record(true));
        assertThrows(IllegalStateException.class, () -> record(false));
    }
}
