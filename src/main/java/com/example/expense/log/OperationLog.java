/*
 * 役割: 操作の記録を書く部品。
 * 存在理由: だれが、何をしたかを同じ書き方で残し、書かないと決めた値(打ち込まれた名前、パスワードなど)が
 * 入り込まないように、受け取るものを番号と決まった言葉に絞るため。日時は、記録の仕組みが各行に付ける。
 */
package com.example.expense.log;

import com.example.expense.domain.Decision;
import com.example.expense.domain.InputRules;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 操作の記録。記録は標準出力に出る。 */
@Component
public class OperationLog {

    /** 記録に名前を出してよい入口。ほかの URL は、送った人が決める文字なので出さない。 */
    private static final Set<String> KNOWN_ENDPOINTS = Set.of(
            "POST /api/login", "POST /api/logout", "GET /api/me", "GET /api/csrf-token",
            "POST /api/applications", "GET /api/applications/mine", "GET /api/applications/pending");

    /** 申請の詳細の入口の、記録での名前。送られた番号の文字は入れない。 */
    private static final String DETAIL_ENDPOINT = "GET /api/applications/{番号}";

    /** 申請の詳細の URL の、番号の前の部分。 */
    private static final String DETAIL_PREFIX = "/api/applications/";

    /** 承認と却下の URL。かっこの部分が、順に番号と操作。[^/] は / 以外の文字(改行も含む)。 */
    private static final Pattern DECISION_PATH = Pattern.compile("/api/applications/([^/]+)/(approve|reject)");

    private static final Logger LOG = LoggerFactory.getLogger(OperationLog.class);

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
    public void notificationSent(Long userId, long applicationId) {
        LOG.info("操作=知らせを送れた 利用する人={}{}", sender(userId), application(applicationId));
    }

    /**
     * 知らせを送れなかった。状態コードと種類だけを書き、送信のサービスが返す文は書かない。
     * ジョブが送ったときは、userId に null を渡す。
     */
    public void notificationNotSent(Long userId, long applicationId, Integer statusCode, String errorType) {
        LOG.info("操作=知らせを送れなかった 利用する人={}{} 状態コード={} 種類={}",
                sender(userId), application(applicationId), statusCode == null ? "なし" : statusCode, errorType);
    }

    /** 回数の上限に達したので、知らせを「送れない」にした。 */
    public void notificationGivenUp(Long userId, long applicationId) {
        LOG.info("操作=知らせを送れないにした 利用する人={}{}", sender(userId), application(applicationId));
    }

    /**
     * 本文が上限を超える要求を拒んだ(E-9)。利用する人を確かめる前に断るので、番号は書かない。
     * 本文の中身と大きさは受け取らない。
     */
    public void oversizedRejected(String method, String path) {
        LOG.info("操作=大きすぎる要求を拒んだ(E-9) 入口={} 利用する人=番号なし(確かめる前){}",
                endpoint(method, path), application(numberInPath(method, path)));
    }

    /** 偽の送信とみなして拒んだ(E-1)。 */
    public void forgedRequestRejected(Long userId, String method, String path) {
        LOG.info("操作=偽の送信とみなして拒んだ(E-1) 入口={} 利用する人={}{}",
                endpoint(method, path), who(userId), application(numberInPath(method, path)));
    }

    /** ログインしていない人の操作を拒んだ(E-2)。 */
    public void unauthenticatedRejected(String method, String path) {
        LOG.info("操作=ログインしていない人の操作を拒んだ(E-2) 入口={} 利用する人={}{}",
                endpoint(method, path), who(null), application(numberInPath(method, path)));
    }

    /** 役割が足りない人の操作を拒んだ(E-3)。 */
    public void roleRejected(Long userId, String method, String path) {
        LOG.info("操作=権限がなく拒んだ(E-3) 入口={} 利用する人={}{}",
                endpoint(method, path), who(userId), application(numberInPath(method, path)));
    }

    /** ない申請か、見る権限のない申請の詳細を拒んだ(E-4)。番号が数として読めないときは null を渡す。 */
    public void applicationNotVisible(long userId, Long applicationId) {
        LOG.info("操作=権限がなく拒んだ(E-4) 入口={} 利用する人={}{}",
                DETAIL_ENDPOINT, userId, application(applicationId));
    }

    /** ログインしている人の、権限のない操作(挙げていない URL)を拒んだ。 */
    public void forbiddenRejected(Long userId, String method, String path) {
        LOG.info("操作=権限がなく拒んだ 入口={} 利用する人={}{}",
                endpoint(method, path), who(userId), application(numberInPath(method, path)));
    }

    /** 記録に書く入口の名前を作る。決めた入口でなければ、送った人の打った文字を出さない言い方にする。 */
    private static String endpoint(String method, String path) {
        String endpoint = method + " " + path;
        if (KNOWN_ENDPOINTS.contains(endpoint)) {
            return endpoint;
        }
        Matcher decision = decisionPath(method, path);
        if (decision != null) {
            return "POST /api/applications/{番号}/" + decision.group(2);
        }
        return isDetail(method, path) ? DETAIL_ENDPOINT : "挙げていない URL";
    }

    /** 承認か却下の入口への要求なら、番号と操作を取り出したもの。それ以外は null。 */
    private static Matcher decisionPath(String method, String path) {
        Matcher matcher = DECISION_PATH.matcher(path);
        return "POST".equals(method) && matcher.matches() ? matcher : null;
    }

    /** 申請の詳細の入口への要求なら真。承認者の側の一覧(pending)は、詳細ではない。 */
    private static boolean isDetail(String method, String path) {
        if (!"GET".equals(method) || !path.startsWith(DETAIL_PREFIX)) {
            return false;
        }
        String rest = path.substring(DETAIL_PREFIX.length());
        // indexOf が負なら、後ろに / の区切りがない
        return !rest.isEmpty() && rest.indexOf('/') < 0 && !"pending".equals(rest);
    }

    /** 詳細、承認、却下の URL の番号が数として読めるときは、その番号。それ以外は null。 */
    private static Long numberInPath(String method, String path) {
        Matcher decision = decisionPath(method, path);
        if (decision != null) {
            return InputRules.applicationNumber(decision.group(1));
        }
        return isDetail(method, path)
                ? InputRules.applicationNumber(path.substring(DETAIL_PREFIX.length()))
                : null;
    }

    /** 記録の「どの申請か」の部分を作る。申請に関わらないときは、何も書かない。 */
    private static String application(Long applicationId) {
        return applicationId == null ? "" : " 申請=" + applicationId;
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
