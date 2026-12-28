/*
 * 役割: 知らせの業務ルール(記録、本文の組み立て、送る順と数、送った結果の扱い)。
 * 存在理由: 承認と却下のときと、ジョブとで、同じ送り方と結果の扱いを使うため。
 */
package com.example.expense.service;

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
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** 知らせ。 */
@Service
public class NotificationService {

    /** 合計でこの回数だけ送れなければ「送れない」にする(根拠なし。試運転の値)。 */
    static final int MAX_SEND_COUNT = 7;

    /** 承認か却下のときに、ほかの未送信の知らせを一緒に送る数の上限(根拠なし。試運転の値)。 */
    static final int BATCH_LIMIT = 5;

    /** 次に送る時刻の区切りの長さ(秒)。10分。 */
    private static final long STEP_SECONDS = 600;

    /** 件名。打ち込まれた文字は入れない。 */
    static final String SUBJECT = "経費の申請の結果";

    /** 本文の日時の形(日本時間)。 */
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Tokyo"));

    private final NotificationRepository notifications;

    private final MailSender mailSender;

    private final OperationLog operationLog;

    private final ErrorRecorder errorRecorder;

    private final Clock clock;

    private final TransactionOperations transaction;

    /** 知らせの読み書き、メール送信の約束、記録、今の時刻、まとめて確定する単位の部品を受け取る。 */
    public NotificationService(NotificationRepository notifications, MailSender mailSender,
            OperationLog operationLog, ErrorRecorder errorRecorder, Clock clock,
            TransactionOperations transaction) {
        this.notifications = notifications;
        this.mailSender = mailSender;
        this.operationLog = operationLog;
        this.errorRecorder = errorRecorder;
        this.clock = clock;
        this.transaction = transaction;
    }

    /** 未送信の知らせを記録する。呼ぶ側のトランザクションの中で使う。 */
    void record(long applicationId, Instant recordedAt) {
        notifications.insert(applicationId, nextSendAt(recordedAt));
    }

    /**
     * 承認か却下が確定したあとに、その知らせを1回送り、次に送る時刻が来たほかの知らせも5件まで送る。
     * 送ることや記録が失敗しても、例外を上げない(承認と却下は成立しているため)。
     *
     * @param approverId 扱った承認者の番号(記録に使う)
     */
    void sendAfterDecision(long approverId, long applicationId) {
        try {
            notifications.findUnsent(applicationId).ifPresent(row -> deliver(row, approverId));
        } catch (RuntimeException e) {
            errorRecorder.record(e);
        }
        try {
            for (NotificationRow row : notifications.findDueExcept(now(), applicationId, BATCH_LIMIT)) {
                deliver(row, approverId);
            }
        } catch (RuntimeException e) {
            errorRecorder.record(e);
        }
    }

    /**
     * ジョブの送信。指定の時刻までに送る時刻が来た知らせを、古いものからすべて、1回ずつ送る。
     * 1件が失敗しても次に進む。知らせを読めないときは、例外を上げる。
     */
    void sendAllDue(Instant now) {
        // 一覧を先に読み切ってから送るので、同じ知らせを2回送らない
        for (NotificationRow row : notifications.findAllDue(now)) {
            deliver(row, null);
        }
    }

    /** 1件を送り、結果を記録する。送る前には印を付けない。例外は上げない。 */
    private void deliver(NotificationRow row, Long userId) {
        Instant attemptedAt = now();
        SendResult result;
        try {
            result = mailSender.send(mail(row));
        } catch (RuntimeException e) {
            result = SendResult.failure(null, e.getClass().getSimpleName());
        }
        if (result.sent()) {
            operationLog.notificationSent(userId, row.applicationId());
        } else {
            operationLog.notificationNotSent(userId, row.applicationId(), result.statusCode(), result.errorType());
        }
        try {
            if (result.sent()) {
                notifications.markSent(row.applicationId());
            } else if (markNotSent(row.applicationId(), attemptedAt)) {
                operationLog.notificationGivenUp(userId, row.applicationId());
            }
        } catch (RuntimeException e) {
            errorRecorder.record(e);
        }
    }

    /** 送れなかった結果を書き、この書き込みで「送れない」になったかを返す。書き換えと読み出しはまとめる。 */
    private boolean markNotSent(long applicationId, Instant attemptedAt) {
        return transaction.execute(status ->
                notifications.markNotSent(applicationId, nextSendAt(attemptedAt), MAX_SEND_COUNT) == 1
                        && "FAILED".equals(notifications.findStatus(applicationId)));
    }

    /** 今の時刻を、データベースの時刻の細かさ(マイクロ秒)に揃えて返す。 */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** 指定の時刻より後の、最初の10分の区切り(毎時0分、10分など)。 */
    static Instant nextSendAt(Instant after) {
        // floorDiv は、小さい方に丸める割り算。区切りちょうどの時刻は、次の区切りになる
        return Instant.ofEpochSecond((Math.floorDiv(after.getEpochSecond(), STEP_SECONDS) + 1) * STEP_SECONDS);
    }

    /** 申請者に送るメールを組み立てる。 */
    private static Mail mail(NotificationRow row) {
        String text = """
                経費の申請の結果をお知らせします。

                金額: %d円
                内容: %s
                結果: %s
                扱った承認者: %s
                扱った日時: %s（日本時間）
                """.formatted(row.amount(), row.content(),
                Decision.APPROVE.status().equals(row.result())
                        ? Decision.APPROVE.operation()
                        : Decision.REJECT.operation(),
                row.approverName(), DATE_TIME.format(row.handledAt()));
        return new Mail(row.recipientEmail(), SUBJECT, text);
    }
}
