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

    private void stored(int failures, Instant lockedUntil) {
        when(users.findByLoginNameForUpdate("name")).thenReturn(Optional.of(new UserAccount(
                1L, "name", "d", "a@example.com", "hash", true, false, failures, lockedUntil)));
    }

    private LoginAttemptService.Outcome record(boolean matched) {
        return service.record("name", matched).outcome();
    }

    private void verifyNoUpdate() {
        verify(users, never()).updateLoginFailure(anyLong(), anyInt(), any());
    }

    @Test
    void unknownName() {
        when(users.findByLoginNameForUpdate("name")).thenReturn(Optional.empty());

        LoginAttemptService.Attempt attempt = service.record("name", false);

        assertEquals(LoginAttemptService.Outcome.UNKNOWN, attempt.outcome());
        assertNull(attempt.user());
        verifyNoUpdate();
    }

    @Test
    void nameWithNulIsNotRead() {
        assertEquals(LoginAttemptService.Outcome.UNKNOWN, service.record("a\0", false).outcome());
        verify(users, never()).findByLoginNameForUpdate(anyString());
    }

    @Test
    void fourthFailureCounts() {
        stored(3, null);

        assertEquals(LoginAttemptService.Outcome.WRONG_PASSWORD, record(false));
        verify(users).updateLoginFailure(1, 4, null);
    }

    @Test
    void fifthFailureLocksAndResetsCount() {
        stored(4, null);

        assertEquals(LoginAttemptService.Outcome.NOW_LOCKED, record(false));
        verify(users).updateLoginFailure(1, 0, NOW.plusSeconds(900));
    }

    @Test
    void lockedDoesNotChangeAnything() {
        stored(0, NOW.plusSeconds(1));

        assertEquals(LoginAttemptService.Outcome.LOCKED, record(true));
        assertEquals(LoginAttemptService.Outcome.LOCKED, record(false));
        verifyNoUpdate();
    }

    @Test
    void deadlineItselfIsNotLocked() {
        stored(0, NOW);

        assertEquals(LoginAttemptService.Outcome.SUCCESS, record(true));
        verify(users).updateLoginFailure(1, 0, null);
    }

    @Test
    void updateFailureIsNotSwallowed() {
        stored(0, null);
        doThrow(new IllegalStateException()).when(users).updateLoginFailure(anyLong(), anyInt(), any());

        assertThrows(IllegalStateException.class, () -> record(true));
        assertThrows(IllegalStateException.class, () -> record(false));
    }
}
