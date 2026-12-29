/*
 * 役割: 操作の記録の単体のテスト。
 * 存在理由: だれが・何をしたかの書き方と、送った人が決める文字(URL)を出さないことを確かめるため。
 */
package com.example.expense.log;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.domain.Decision;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 操作の記録。 */
@ExtendWith(OutputCaptureExtension.class)
class OperationLogTest {

    private final OperationLog log = new OperationLog();

    /** 各操作の書き方と、決めた入口でない URL を出さないことを確かめる。 */
    @Test
    void writesUserNumberAndOperation(CapturedOutput output) {
        log.loginSucceeded(1);
        log.loginFailed(2L);
        log.loginFailed(null);
        log.locked(3);
        log.loggedOut(4);
        log.forgedRequestRejected(5L, "POST", "/api/login");
        log.forgedRequestRejected(null, "POST", "/api/logout");
        log.unauthenticatedRejected("GET", "/api/me");
        log.forbiddenRejected(6L, "GET", "/secret-word");

        String text = output.getOut();
        assertTrue(text.contains("ログインの成功 利用する人=1"));
        assertTrue(text.contains("ログインの失敗 利用する人=2"));
        assertTrue(text.lines().anyMatch(line -> line.endsWith("操作=ログインの失敗")));
        assertTrue(text.contains("しばらくログインできなくした 利用する人=3"));
        assertTrue(text.contains("ログアウト 利用する人=4"));
        assertTrue(text.contains("(E-1) 入口=POST /api/login 利用する人=5"));
        assertTrue(text.contains("(E-1) 入口=POST /api/logout 利用する人=番号なし(ログインしていない)"));
        assertTrue(text.contains("(E-2) 入口=GET /api/me 利用する人=番号なし(ログインしていない)"));
        assertTrue(text.contains("権限がなく拒んだ 入口=挙げていない URL 利用する人=6"));
        assertFalse(text.contains("secret-word"));
    }

    /** ログインの状態を読めなかった記録が、だれの状態かを書かない決まった形になることを確かめる。 */
    @Test
    void writesUnreadableSession(CapturedOutput output) {
        log.sessionUnreadable();

        assertTrue(output.getOut().lines().anyMatch(line -> line.endsWith(
                "操作=ログインの状態を読めなかった 利用する人=番号なし(読めない)")));
    }

    /** 申請の入口は決まった名前で書き、番号は数として読めたときだけ書くことを確かめる。 */
    @Test
    void writesApplicationOperations(CapturedOutput output) {
        log.applied(1, 100);
        log.applicationNotVisible(2, 101L);
        log.applicationNotVisible(3, null);
        log.unauthenticatedRejected("GET", "/api/applications/102");
        log.forgedRequestRejected(null, "POST", "/api/applications");
        log.unauthenticatedRejected("GET", "/api/applications/typed-word");
        log.roleRejected(4L, "GET", "/api/applications/typed-word%0A");
        log.forbiddenRejected(5L, "GET", "/api/applications/pending");
        log.forbiddenRejected(6L, "GET", "/api/applications/");
        log.forbiddenRejected(7L, "GET", "/api/applications/103/typed-word");
        log.forgedRequestRejected(8L, "PUT", "/api/applications/104");

        String text = output.getOut();
        assertTrue(text.contains("操作=申請 利用する人=1 申請=100"));
        assertTrue(text.contains("(E-4) 入口=GET /api/applications/{番号} 利用する人=2 申請=101"));
        assertTrue(text.lines().anyMatch(line -> line.endsWith("(E-4) 入口=GET /api/applications/{番号} 利用する人=3")));
        assertTrue(text.contains(
                "(E-2) 入口=GET /api/applications/{番号} 利用する人=番号なし(ログインしていない) 申請=102"));
        assertTrue(text.contains("(E-1) 入口=POST /api/applications 利用する人=番号なし"));
        assertTrue(text.contains("権限がなく拒んだ 入口=GET /api/applications/pending 利用する人=5"));
        assertTrue(text.contains("権限がなく拒んだ 入口=挙げていない URL 利用する人=6"));
        assertTrue(text.contains("権限がなく拒んだ 入口=挙げていない URL 利用する人=7"));
        assertTrue(text.contains("(E-1) 入口=挙げていない URL 利用する人=8"));
        assertFalse(text.contains("typed-word"));
    }

    /** 承認と却下の成功と拒否が決まった入口の名前で書かれ、番号は数として読めたときだけ書くことを確かめる。 */
    @Test
    void writesDecisionOperations(CapturedOutput output) {
        log.handled(1, Decision.APPROVE, 201);
        log.handled(2, Decision.REJECT, 202);
        log.handlingNotVisible(3, Decision.APPROVE, null);
        log.ownApplicationRefused(4, Decision.REJECT, 203);
        log.roleRejected(5L, "POST", "/api/applications/204/approve");
        log.unauthenticatedRejected("POST", "/api/applications/typed-word%0A/reject");
        log.forgedRequestRejected(null, "POST", "/api/applications/typed\nword/approve");
        log.forbiddenRejected(6L, "PUT", "/api/applications/205/approve");
        log.forbiddenRejected(7L, "POST", "/api/applications/206/typed-word");

        String text = output.getOut();
        assertTrue(text.contains("操作=承認 利用する人=1 申請=201"));
        assertTrue(text.contains("操作=却下 利用する人=2 申請=202"));
        assertTrue(text.lines().anyMatch(line -> line.endsWith(
                "(E-4) 入口=POST /api/applications/{番号}/approve 利用する人=3")));
        assertTrue(text.contains("(E-6) 入口=POST /api/applications/{番号}/reject 利用する人=4 申請=203"));
        assertTrue(text.contains("(E-3) 入口=POST /api/applications/{番号}/approve 利用する人=5 申請=204"));
        assertTrue(text.lines().anyMatch(line -> line.endsWith(
                "(E-2) 入口=POST /api/applications/{番号}/reject 利用する人=番号なし(ログインしていない)")));
        assertTrue(text.lines().anyMatch(line -> line.endsWith(
                "(E-1) 入口=POST /api/applications/{番号}/approve 利用する人=番号なし(ログインしていない)")));
        assertTrue(text.contains("権限がなく拒んだ 入口=挙げていない URL 利用する人=6"));
        assertTrue(text.contains("権限がなく拒んだ 入口=挙げていない URL 利用する人=7"));
        assertFalse(text.contains("typed"));
    }

    /**
     * 知らせの記録は、だれが(ジョブは番号なし)、どの申請か、申請者と扱った承認者の番号、結果、扱った日時、
     * 状態コードと種類を書くことを確かめる。扱った日時は、UTC と日本時間で日付が変わる時刻で、日本時間で書く。
     */
    @Test
    void writesNotificationOperations(CapturedOutput output) {
        log.notificationSent(5L, notified(12, 3, 5, Decision.APPROVE, "2030-01-02T15:04:05Z"));
        log.notificationNotSent(null, notified(13, 4, 5, Decision.REJECT, "2030-01-02T15:10:00Z"),
                429, "rate_limit_exceeded");
        log.notificationGivenUp(null, notified(14, 3, 6, Decision.APPROVE, "2030-01-02T15:20:59Z"));
        log.notificationSent(null, notified(15, 3, 6, Decision.REJECT, "2030-01-02T14:59:59Z"));
        log.notificationNotSent(2L, notified(16, 3, 6, Decision.APPROVE, "2030-01-02T15:00:00Z"),
                null, "SocketTimeoutException");
        log.notificationGivenUp(7L, notified(17, 8, 9, Decision.REJECT, "2030-01-02T15:00:00Z"));

        String text = output.getOut();
        for (String expected : new String[] {
            "操作=知らせを送れた 利用する人=5 申請=12 申請者=3 扱った承認者=5 結果=承認 扱った日時=2030-01-03 00:04",
            "操作=知らせを送れなかった 利用する人=番号なし(ジョブ) 申請=13 申請者=4 扱った承認者=5 結果=却下"
                    + " 扱った日時=2030-01-03 00:10 状態コード=429 種類=rate_limit_exceeded",
            "操作=知らせを送れないにした 利用する人=番号なし(ジョブ) 申請=14 申請者=3 扱った承認者=6 結果=承認"
                    + " 扱った日時=2030-01-03 00:20",
            "操作=知らせを送れた 利用する人=番号なし(ジョブ) 申請=15 申請者=3 扱った承認者=6 結果=却下"
                    + " 扱った日時=2030-01-02 23:59",
            "操作=知らせを送れなかった 利用する人=2 申請=16 申請者=3 扱った承認者=6 結果=承認"
                    + " 扱った日時=2030-01-03 00:00 状態コード=なし 種類=SocketTimeoutException",
            "操作=知らせを送れないにした 利用する人=7 申請=17 申請者=8 扱った承認者=9 結果=却下"
                    + " 扱った日時=2030-01-03 00:00"
        }) {
            assertTrue(text.lines().anyMatch(line -> line.endsWith(expected)), expected);
        }
    }

    /** 知らせの記録に渡す項目を作る。 */
    private static OperationLog.Notification notified(
            long applicationId, long applicantId, long approverId, Decision decision, String handledAt) {
        return new OperationLog.Notification(
                applicationId, applicantId, approverId, decision, Instant.parse(handledAt));
    }

    /** 大きすぎる要求の記録は、決めた入口の名前と、読める申請の番号だけを書くことを確かめる。 */
    @Test
    void writesOversizedOperations(CapturedOutput output) {
        log.oversizedRejected("POST", "/api/applications");
        log.oversizedRejected("POST", "/api/applications/301/approve");
        log.oversizedRejected("PUT", "/api/typed-word");

        String text = output.getOut();
        assertTrue(text.lines().anyMatch(line -> line.endsWith(
                "操作=大きすぎる要求を拒んだ(E-9) 入口=POST /api/applications 利用する人=番号なし(確かめる前)")));
        assertTrue(text.contains(
                "(E-9) 入口=POST /api/applications/{番号}/approve 利用する人=番号なし(確かめる前) 申請=301"));
        assertTrue(text.contains("(E-9) 入口=挙げていない URL 利用する人=番号なし(確かめる前)"));
        assertFalse(text.contains("typed-word"));
    }
}
