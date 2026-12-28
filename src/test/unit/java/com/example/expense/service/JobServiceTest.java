/*
 * 役割: ジョブの処理の単体のテスト。
 * 存在理由: 順番、基準の時刻、失敗したときに元の例外の文を渡さないことを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.expense.log.ErrorRecorder;
import com.example.expense.repository.ExpiredSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** ジョブの処理。 */
class JobServiceTest {

    private static final Instant NOW = Instant.parse("2030-05-06T07:10:00Z");

    private final NotificationService notifications = mock(NotificationService.class);

    private final ExpiredSessionRepository sessions = mock(ExpiredSessionRepository.class);

    private final ErrorRecorder errors = mock(ErrorRecorder.class);

    private final JobService job = new JobService(notifications, sessions, errors, Clock.fixed(NOW, ZoneOffset.UTC));

    /** 起動した時刻を基準に、知らせを送ってから、ログインの状態を消すことを確かめる。 */
    @Test
    void sendsThenDeletesExpiredSessions() {
        job.run();

        InOrder order = inOrder(notifications, sessions);
        order.verify(notifications).sendAllDue(NOW);
        order.verify(sessions).deleteExpired(NOW.toEpochMilli());
    }

    /** どちらかが失敗したら、記録して、元の例外を持たない例外にすることを確かめる。 */
    @Test
    void failureIsRecordedAndSanitized() {
        IllegalStateException secret = new IllegalStateException("to@example.com");
        when(errors.record(secret)).thenReturn("inquiry-1");
        doThrow(secret).when(notifications).sendAllDue(any());

        IllegalStateException first = assertThrows(IllegalStateException.class, job::run);

        assertNull(first.getCause());
        assertTrue(first.getMessage().endsWith("inquiry-1"));
        verify(sessions, never()).deleteExpired(anyLong());

        org.mockito.Mockito.reset(notifications);
        when(sessions.deleteExpired(anyLong())).thenThrow(secret);
        assertEquals(first.getMessage(), assertThrows(IllegalStateException.class, job::run).getMessage());
    }
}
