/*
 * 役割: ジョブの処理(知らせ直しと、期限が切れたログインの状態の片付け)。
 * 存在理由: ジョブの入口は呼ぶだけにして、順番と基準の時刻を業務の層で決めるため。
 */
package com.example.expense.service;

import com.example.expense.log.ErrorRecorder;
import com.example.expense.repository.ExpiredSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;

/** ジョブの処理。 */
@Service
public class JobService {

    private final NotificationService notifications;

    private final ExpiredSessionRepository sessions;

    private final ErrorRecorder errorRecorder;

    private final Clock clock;

    /** 知らせ、ログインの状態の片付け、エラーの記録、今の時刻の部品を受け取る。 */
    public JobService(NotificationService notifications, ExpiredSessionRepository sessions,
            ErrorRecorder errorRecorder, Clock clock) {
        this.notifications = notifications;
        this.sessions = sessions;
        this.errorRecorder = errorRecorder;
        this.clock = clock;
    }

    /**
     * 起動した時刻を基準に、知らせを送り、期限が切れたログインの状態を消す。
     *
     * @throws IllegalStateException 処理そのものができなかったとき
     */
    public void run() {
        Instant startedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        try {
            notifications.sendAllDue(startedAt);
            sessions.deleteExpired(startedAt.toEpochMilli());
        } catch (RuntimeException e) {
            // データベースのエラーの文は値を含むことがあるので、種類と場所だけを記録して、元の例外は渡さない
            String inquiryId = errorRecorder.record(e);
            throw new IllegalStateException("ジョブの処理ができませんでした 問い合わせ番号=" + inquiryId);
        }
    }
}
