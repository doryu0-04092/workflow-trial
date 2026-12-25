/*
 * 役割: 操作の記録の単体のテスト。
 * 存在理由: だれが・何をしたかの書き方と、送った人が決める文字(URL)を出さないことを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
