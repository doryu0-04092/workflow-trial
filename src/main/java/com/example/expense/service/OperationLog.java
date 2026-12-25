/*
 * 役割: 操作の記録を書く部品。
 * 存在理由: だれが、何をしたかを同じ書き方で残し、書かないと決めた値(打ち込まれた名前、パスワードなど)が
 * 入り込まないように、受け取るものを番号と決まった言葉に絞るため。日時は、記録の仕組みが各行に付ける。
 */
package com.example.expense.service;

import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 操作の記録。記録は標準出力に出る。 */
@Component
public class OperationLog {

    /** 記録に名前を出してよい入口。ほかの URL は、送った人が決める文字なので出さない。 */
    private static final Set<String> KNOWN_ENDPOINTS =
            Set.of("POST /api/login", "POST /api/logout", "GET /api/me", "GET /api/csrf-token");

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

    /** 偽の送信とみなして拒んだ(E-1)。 */
    public void forgedRequestRejected(Long userId, String method, String path) {
        LOG.info("操作=偽の送信とみなして拒んだ(E-1) 入口={} 利用する人={}", endpoint(method, path), who(userId));
    }

    /** ログインしていない人の操作を拒んだ(E-2)。 */
    public void unauthenticatedRejected(String method, String path) {
        LOG.info("操作=ログインしていない人の操作を拒んだ(E-2) 入口={} 利用する人={}", endpoint(method, path), who(null));
    }

    /** ログインしている人の、権限のない操作(挙げていない URL)を拒んだ。 */
    public void forbiddenRejected(Long userId, String method, String path) {
        LOG.info("操作=権限がなく拒んだ 入口={} 利用する人={}", endpoint(method, path), who(userId));
    }

    /** 記録に書く入口の名前を作る。決めた入口でなければ、送った人の打った文字を出さない言い方にする。 */
    private static String endpoint(String method, String path) {
        String endpoint = method + " " + path;
        return KNOWN_ENDPOINTS.contains(endpoint) ? endpoint : "挙げていない URL";
    }

    /** 記録の「だれが」に書く文字を作る。 */
    private static String who(Long userId) {
        return userId == null ? "番号なし(ログインしていない)" : userId.toString();
    }
}
