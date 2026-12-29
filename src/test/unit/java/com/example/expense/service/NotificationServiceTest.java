/*
 * 役割: 知らせのサービスの単体のテスト。
 * 存在理由: 次に送る時刻の区切り、中身、送る順と数、送った結果の記録、呼んだ先が失敗したときの動きを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.expense.domain.Decision;
import com.example.expense.entity.NotificationRow;
import com.example.expense.log.ErrorRecorder;
import com.example.expense.log.OperationLog;
import com.example.expense.mail.Mail;
import com.example.expense.mail.MailSender;
import com.example.expense.mail.SendResult;
import com.example.expense.repository.NotificationRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionOperations;

/** 知らせ。 */
class NotificationServiceTest {

    private static final Instant NOW = Instant.parse("2030-05-06T07:08:09Z");

    private static final Instant NEXT = Instant.parse("2030-05-06T07:10:00Z");

    private final NotificationRepository repository = mock(NotificationRepository.class);

    private final MailSender sender = mock(MailSender.class);

    private final OperationLog log = mock(OperationLog.class);

    private final ErrorRecorder errors = mock(ErrorRecorder.class);

    private final NotificationService service = new NotificationService(repository, sender, log, errors,
            Clock.fixed(NOW, ZoneOffset.UTC), TransactionOperations.withoutTransaction());

    private static final Instant HANDLED_AT = Instant.parse("2030-01-02T15:04:05Z");

    private static NotificationRow row(long id, String result) {
        return row(id, result, 3, 5, "交通費");
    }

    private static NotificationRow row(long id, String result, long applicantId, long approverId, String content) {
        return new NotificationRow(id, 1200, content, result, applicantId, "申請の人", approverId, "承認の人",
                HANDLED_AT);
    }

    /** 記録に渡す項目。申請者は3、扱った承認者は5(row の初めの値)。 */
    private static OperationLog.Notification notified(long id) {
        return new OperationLog.Notification(id, 3, 5, Decision.APPROVE, HANDLED_AT);
    }

    private void respond(SendResult result) {
        when(sender.send(any())).thenReturn(result);
    }

    /** 次に送る時刻は、区切りの直前、ちょうど、直後で、指定の時刻より後の最初の区切りになることを確かめる。 */
    @Test
    void nextSendAtIsFirstBoundaryStrictlyAfter() {
        assertEquals(Instant.parse("2030-01-01T10:00:00Z"),
                NotificationService.nextSendAt(Instant.parse("2030-01-01T09:59:59.999999Z")));
        assertEquals(Instant.parse("2030-01-01T10:10:00Z"),
                NotificationService.nextSendAt(Instant.parse("2030-01-01T10:00:00Z")));
        assertEquals(Instant.parse("2030-01-01T10:10:00Z"),
                NotificationService.nextSendAt(Instant.parse("2030-01-01T10:00:00.000001Z")));
        assertEquals(Instant.parse("2030-01-02T00:00:00Z"),
                NotificationService.nextSendAt(Instant.parse("2030-01-01T23:59:00Z")));
    }

    /** 記録する知らせの最初の次に送る時刻が、記録した時刻より後の区切りになることを確かめる。 */
    @Test
    void recordsWithNextBoundary() {
        service.record(3, NOW);

        verify(repository).insert(3, NEXT);
    }

    /** 件名と本文の全体(日本時間)が決めた中身になることを確かめる。 */
    @Test
    void buildsMailText() {
        when(repository.findUnsent(12)).thenReturn(Optional.of(row(12, "APPROVED")));
        when(repository.findDueExcept(NOW, 12, 5)).thenReturn(List.of(row(2, "REJECTED")));
        respond(SendResult.success());

        service.sendAfterDecision(9, 12);

        ArgumentCaptor<Mail> mails = ArgumentCaptor.forClass(Mail.class);
        verify(sender, times(2)).send(mails.capture());
        assertEquals("経費の申請の結果", mails.getAllValues().get(0).subject());
        assertEquals("""
                経費の申請の結果をお知らせします。

                申請の番号: 12
                申請者: 申請の人（番号 3）
                金額: 1200円
                内容: 交通費
                結果: 承認
                扱った承認者: 承認の人（番号 5）
                扱った日時: 2030-01-03 00:04（日本時間）
                """, mails.getAllValues().get(0).text());
        assertEquals(true, mails.getAllValues().get(1).text().contains("結果: 却下"));
    }

    /**
     * 内容の改行(CR、LF、U+0085、U+2028、U+2029)は、それぞれ空白1つになり、本文の行の数が変わらず、
     * ほかの項目の行とまぎれないことを確かめる。
     */
    @Test
    void contentIsWrittenOnOneLine() {
        String plain = textOf("交通費");
        String broken = textOf("a\r結果: 却下\nb\u0085c\u2028d\u2029e\r\nf");

        // 「\\R」は、CR、LF、CRLF、U+0085、U+2028、U+2029 などの、どの行の区切りにも当たる書き方
        assertEquals(plain.split("\\R").length, broken.split("\\R").length);
        assertEquals(plain.replace("内容: 交通費\n", "内容: a 結果: 却下 b c d e  f\n"), broken);
    }

    /** 制御文字の範囲の端は空白1つになり、その外の文字(空白、記号、改行できない空白)はそのままになる。 */
    @Test
    void onlyControlCharactersAndSeparatorsAreReplaced() {
        String plain = textOf("交通費");

        assertEquals(plain.replace("内容: 交通費\n", "内容: a b c d e f\n"),
                textOf("a\u0000b\tc\u001Fd\u007Fe\u009Ff"));
        assertEquals(plain.replace("内容: 交通費\n", "内容:  a~b\u00A0c\u3000d\n"),
                textOf(" a~b\u00A0c\u3000d"));
    }

    /** 指定の内容の知らせを1件送り、その本文を返す。 */
    private String textOf(String content) {
        MailSender capturing = mock(MailSender.class);
        when(capturing.send(any())).thenReturn(SendResult.success());
        when(repository.findUnsent(1)).thenReturn(Optional.of(row(1, "APPROVED", 3, 5, content)));
        new NotificationService(repository, capturing, log, errors, Clock.fixed(NOW, ZoneOffset.UTC),
                TransactionOperations.withoutTransaction()).sendAfterDecision(9, 1);
        ArgumentCaptor<Mail> mail = ArgumentCaptor.forClass(Mail.class);
        verify(capturing).send(mail.capture());
        return mail.getValue().text();
    }

    /**
     * 操作した人と扱った承認者が違う知らせを一緒に送ると、「利用する人」は操作した人で、申請者、扱った承認者、
     * 結果、扱った日時は、申請ごとの値で記録することを確かめる。
     */
    @Test
    void logsEachNotificationWithItsOwnApplicantAndApprover() {
        when(repository.findUnsent(1)).thenReturn(Optional.of(row(1, "APPROVED", 3, 9, "a")));
        when(repository.findDueExcept(NOW, 1, 5))
                .thenReturn(List.of(row(2, "REJECTED", 4, 8, "b"), row(3, "APPROVED", 7, 6, "c")));
        when(sender.send(any())).thenReturn(SendResult.success(), SendResult.failure(500, "x"),
                SendResult.failure(500, "x"));
        when(repository.markNotSent(3, NEXT, 7)).thenReturn(1);
        when(repository.findStatus(3)).thenReturn("FAILED");

        service.sendAfterDecision(9, 1);

        verify(log).notificationSent(9L,
                new OperationLog.Notification(1, 3, 9, Decision.APPROVE, HANDLED_AT));
        verify(log).notificationNotSent(9L,
                new OperationLog.Notification(2, 4, 8, Decision.REJECT, HANDLED_AT), 500, "x");
        verify(log).notificationGivenUp(9L,
                new OperationLog.Notification(3, 7, 6, Decision.APPROVE, HANDLED_AT));
    }

    /** その知らせ、ほかの知らせの順に送り、送れたら送信済みにして、承認者の番号で記録することを確かめる。 */
    @Test
    void sendsNewOneFirstThenOthers() {
        when(repository.findUnsent(1)).thenReturn(Optional.of(row(1, "APPROVED")));
        when(repository.findDueExcept(NOW, 1, 5)).thenReturn(List.of(row(2, "APPROVED"), row(3, "APPROVED")));
        respond(SendResult.success());

        service.sendAfterDecision(9, 1);

        InOrder order = inOrder(repository);
        order.verify(repository).markSent(1);
        order.verify(repository).markSent(2);
        order.verify(repository).markSent(3);
        verify(log).notificationSent(9L, notified(1));
        verify(log).notificationSent(9L, notified(3));
    }

    /** 送れなかったら、次の区切りを指定して書き、「送れない」になったときだけ記録することを確かめる。 */
    @Test
    void failureWritesNextTimeAndRecordsGivingUp() {
        when(repository.findUnsent(1)).thenReturn(Optional.of(row(1, "APPROVED")));
        respond(SendResult.failure(429, "rate_limit_exceeded"));
        when(repository.markNotSent(1, NEXT, 7)).thenReturn(1);
        when(repository.findStatus(1)).thenReturn("UNSENT", "FAILED");

        service.sendAfterDecision(9, 1);
        verify(log, never()).notificationGivenUp(any(), any());
        service.sendAfterDecision(9, 1);

        verify(log, times(2)).notificationNotSent(9L, notified(1), 429, "rate_limit_exceeded");
        verify(log).notificationGivenUp(9L, notified(1));
        verify(repository, never()).markSent(anyLong());
    }

    /** すでに未送信でなくなっていたら(書き換えが0件)、状態を読まず、記録もしないことを確かめる。 */
    @Test
    void failureOnSettledNotificationDoesNotRecordGivingUp() {
        when(repository.findUnsent(1)).thenReturn(Optional.of(row(1, "APPROVED")));
        respond(SendResult.failure(null, "x"));

        service.sendAfterDecision(9, 1);

        verify(repository, never()).findStatus(anyLong());
        verify(log, never()).notificationGivenUp(any(), any());
    }

    /** 送る前には、知らせを書き換えないことを確かめる。 */
    @Test
    void writesNothingBeforeSending() {
        when(repository.findUnsent(1)).thenReturn(Optional.of(row(1, "APPROVED")));
        when(sender.send(any())).thenAnswer(call -> {
            verify(repository, never()).markSent(anyLong());
            verify(repository, never()).markNotSent(anyLong(), any(), anyInt());
            return SendResult.success();
        });

        service.sendAfterDecision(9, 1);

        verify(repository).markSent(1);
    }

    /** 送る部品が例外を投げても、送れなかったことにして書き、次に進むことを確かめる。 */
    @Test
    void senderExceptionIsTreatedAsNotSent() {
        when(repository.findUnsent(1)).thenReturn(Optional.of(row(1, "APPROVED")));
        when(repository.findDueExcept(NOW, 1, 5)).thenReturn(List.of(row(2, "APPROVED")));
        when(sender.send(any())).thenThrow(new IllegalStateException("to1@example.com"))
                .thenReturn(SendResult.success());

        service.sendAfterDecision(9, 1);

        verify(log).notificationNotSent(9L, notified(1), null, "IllegalStateException");
        verify(repository).markNotSent(1, NEXT, 7);
        verify(repository).markSent(2);
    }

    /** 結果の記録や読み出しが失敗しても、例外を上げず、記録して、次に進むことを確かめる。 */
    @Test
    void repositoryFailuresDoNotPropagateAfterDecision() {
        IllegalStateException failure = new IllegalStateException();
        when(repository.findUnsent(1)).thenThrow(failure);
        when(repository.findDueExcept(NOW, 1, 5)).thenReturn(List.of(row(2, "APPROVED"), row(3, "APPROVED")));
        respond(SendResult.success());
        doThrow(failure).when(repository).markSent(2);

        service.sendAfterDecision(9, 1);

        verify(repository).markSent(3);
        verify(errors, times(2)).record(failure);

        when(repository.findDueExcept(NOW, 1, 5)).thenThrow(failure);
        service.sendAfterDecision(9, 1);
        verify(errors, times(4)).record(failure);
    }

    /** ジョブは、読んだすべてを1回ずつ送り、途中が失敗しても次に進み、番号なしで記録することを確かめる。 */
    @Test
    void jobSendsEveryDueOnceAndContinuesAfterFailure() {
        List<NotificationRow> rows = java.util.stream.LongStream.rangeClosed(1, 8)
                .mapToObj(id -> row(id, "APPROVED")).toList();
        when(repository.findAllDue(NOW)).thenReturn(rows);
        when(sender.send(any())).thenAnswer(call -> {
            Mail mail = call.getArgument(0);
            return mail.text().contains("申請の番号: 2\n") ? SendResult.failure(500, "x") : SendResult.success();
        });
        doThrow(new IllegalStateException()).when(repository).markSent(3);

        service.sendAllDue(NOW);

        verify(sender, times(8)).send(any());
        verify(repository).markSent(8);
        verify(log).notificationNotSent(null, notified(2), 500, "x");
        verify(log).notificationSent(null, notified(8));
    }

    /** ジョブで知らせを読めないときは、例外を上げることを確かめる。 */
    @Test
    void jobPropagatesReadFailure() {
        when(repository.findAllDue(NOW)).thenThrow(new IllegalStateException());

        assertThrows(IllegalStateException.class, () -> service.sendAllDue(NOW));
    }
}
