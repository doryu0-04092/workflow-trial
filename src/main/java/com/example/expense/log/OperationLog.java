/*
 * 役割: 操作の記録を書く部品。
 * 存在理由: だれが、何をしたかを同じ書き方で残し、書かないと決めた値(打ち込まれた名前、パスワードなど)が
 * 入り込まないように、受け取るものを番号と決まった言葉と日時に絞るため。
 * 行の日時は、記録の仕組みが各行に付ける。
 */
package com.example.expense.log;

import com.example.expense.domain.Decision;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 操作の記録。記録は標準出力に出る。 */
@Component
public class OperationLog {

    private static final Logger LOG = LoggerFactory.getLogger(OperationLog.class);

    /** 扱った日時の書き方(日本時間)。 */
    private static final DateTimeFormatter HANDLED_AT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Tokyo"));

    /**
     * 知らせの記録に書く、知らせた申請の項目。人は番号で持ち、表示の名前、金額、内容は持たない。
     *
     * @param applicationId 申請の番号
     * @param applicantId 申請者の番号
     * @param approverId 扱った承認者の番号
     * @param decision 結果(承認か却下か)
     * @param handledAt 扱った日時
     */
    public record Notification(
            long applicationId, long applicantId, long approverId, Decision decision, Instant handledAt) {
    }

    /** ログインの成功。 */
    public void loginSucceeded(long userId) {
        LOG.info("操作=ログインの成功 利用する人={}", userId);
    }

    /** ログインの失敗。その名前の人がいないときは、userId に null を渡し、「だれが」を書かない。 */
    public void loginFailed(Long userId) {
        if (userId == null) {
            LOG.info("操作=ログインの失敗");
        } else {
            LOG.info("操作=ログインの失敗 利用する人={}", userId);
        }
    }

    /** 続けて失敗したので、しばらくログインできなくした。 */
    public void locked(long userId) {
        LOG.info("操作=しばらくログインできなくした 利用する人={}", userId);
    }

    /** ログアウト。 */
    public void loggedOut(long userId) {
        LOG.info("操作=ログアウト 利用する人={}", userId);
    }

    /**
     * ログインの状態の値を読めなかった(決まった形でないか、入れ替わっていた)。だれの状態かは分からないので、
     * 番号は書かない。値を受け取らない。
     */
    public void sessionUnreadable() {
        LOG.info("操作=ログインの状態を読めなかった 利用する人=番号なし(読めない)");
    }

    /** 申請した。 */
    public void applied(long userId, long applicationId) {
        LOG.info("操作=申請 利用する人={}{}", userId, application(applicationId));
    }

    /** 承認か却下をした。 */
    public void handled(long userId, Decision decision, long applicationId) {
        LOG.info("操作={} 利用する人={}{}", decision.operation(), userId, application(applicationId));
    }

    /** ないか、見る権限のない申請の承認か却下を拒んだ(E-4)。番号が数として読めないときは null を渡す。 */
    public void handlingNotVisible(long userId, Decision decision, Long applicationId) {
        LOG.info("操作=権限がなく拒んだ(E-4) 入口={} 利用する人={}{}",
                decision.endpoint(), userId, application(applicationId));
    }

    /** 自分の申請の承認か却下を拒んだ(E-6)。 */
    public void ownApplicationRefused(long userId, Decision decision, long applicationId) {
        LOG.info("操作=権限がなく拒んだ(E-6) 入口={} 利用する人={}{}",
                decision.endpoint(), userId, application(applicationId));
    }

    /** 知らせを送れた。ジョブが送ったときは、userId に null を渡す。 */
    public void notificationSent(Long userId, Notification notified) {
        LOG.info("操作=知らせを送れた 利用する人={}{}", sender(userId), notification(notified));
    }

    /**
     * 知らせを送れなかった。状態コードと種類だけを書き、送信のサービスが返す文は書かない。
     * ジョブが送ったときは、userId に null を渡す。
     */
    public void notificationNotSent(Long userId, Notification notified, Integer statusCode, String errorType) {
        LOG.info("操作=知らせを送れなかった 利用する人={}{} 状態コード={} 種類={}",
                sender(userId), notification(notified), statusCode == null ? "なし" : statusCode, errorType);
    }

    /** 回数の上限に達したので、知らせを「送れない」にした。 */
    public void notificationGivenUp(Long userId, Notification notified) {
        LOG.info("操作=知らせを送れないにした 利用する人={}{}", sender(userId), notification(notified));
    }

    /**
     * 本文が上限を超える要求を拒んだ(E-9)。利用する人を確かめる前に断るので、番号は書かない。
     * 本文の中身と大きさは受け取らない。
     */
    public void oversizedRejected(String method, String path) {
        EndpointName endpoint = EndpointName.of(method, path);
        LOG.info("操作=大きすぎる要求を拒んだ(E-9) 入口={} 利用する人=番号なし(確かめる前){}",
                endpoint.name(), application(endpoint.applicationId()));
    }

    /** CSRF とみなして拒んだ(E-1)。 */
    public void forgedRequestRejected(Long userId, String method, String path) {
        EndpointName endpoint = EndpointName.of(method, path);
        LOG.info("操作=偽の送信とみなして拒んだ(E-1) 入口={} 利用する人={}{}",
                endpoint.name(), who(userId), application(endpoint.applicationId()));
    }

    /** ログインしていない人の操作を拒んだ(E-2)。 */
    public void unauthenticatedRejected(String method, String path) {
        EndpointName endpoint = EndpointName.of(method, path);
        LOG.info("操作=ログインしていない人の操作を拒んだ(E-2) 入口={} 利用する人={}{}",
                endpoint.name(), who(null), application(endpoint.applicationId()));
    }

    /** 役割が足りない人の操作を拒んだ(E-3)。 */
    public void roleRejected(Long userId, String method, String path) {
        EndpointName endpoint = EndpointName.of(method, path);
        LOG.info("操作=権限がなく拒んだ(E-3) 入口={} 利用する人={}{}",
                endpoint.name(), who(userId), application(endpoint.applicationId()));
    }

    /** ない申請か、見る権限のない申請の詳細を拒んだ(E-4)。番号が数として読めないときは null を渡す。 */
    public void applicationNotVisible(long userId, Long applicationId) {
        LOG.info("操作=権限がなく拒んだ(E-4) 入口={} 利用する人={}{}",
                EndpointName.DETAIL, userId, application(applicationId));
    }

    /** ログインしている人の、権限のない操作(挙げていない URL)を拒んだ。 */
    public void forbiddenRejected(Long userId, String method, String path) {
        EndpointName endpoint = EndpointName.of(method, path);
        LOG.info("操作=権限がなく拒んだ 入口={} 利用する人={}{}",
                endpoint.name(), who(userId), application(endpoint.applicationId()));
    }

    /** 記録の「どの申請か」の部分を作る。申請に関わらないときは、何も書かない。 */
    private static String application(Long applicationId) {
        return applicationId == null ? "" : " 申請=" + applicationId;
    }

    /** 知らせの記録の「どの申請の、だれの、どんな扱いか」の部分を作る。 */
    private static String notification(Notification notified) {
        return application(notified.applicationId())
                + " 申請者=" + notified.applicantId()
                + " 扱った承認者=" + notified.approverId()
                + " 結果=" + notified.decision().operation()
                + " 扱った日時=" + HANDLED_AT.format(notified.handledAt());
    }

    /** 知らせの記録の「だれが」。番号がないのは、ジョブが送ったとき。 */
    private static String sender(Long userId) {
        return userId == null ? "番号なし(ジョブ)" : userId.toString();
    }

    /** 記録の「だれが」に書く文字を作る。 */
    private static String who(Long userId) {
        return userId == null ? "番号なし(ログインしていない)" : userId.toString();
    }
}
