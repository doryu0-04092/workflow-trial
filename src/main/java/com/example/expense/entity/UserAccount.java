/*
 * 役割: users(利用する人)の表の1行の形。
 * 存在理由: データベースの形を、API の入力や応答の形と分けるため。
 */
package com.example.expense.entity;

import java.time.Instant;

/**
 * 利用する人の1行。
 *
 * @param id 番号(入れる前は null)
 * @param loginName ログインの名前
 * @param displayName 表示の名前
 * @param email メールアドレス(知らせの送信には使わない)
 * @param passwordHash パスワードのハッシュ
 * @param isApplicant 申請者の役割を持つか
 * @param isApprover 承認者の役割を持つか
 * @param failedLoginCount 続けてログインに失敗した回数
 * @param lockedUntil ログインできない期限(期限がないときは null)
 */
public record UserAccount(
        Long id,
        String loginName,
        String displayName,
        String email,
        String passwordHash,
        boolean isApplicant,
        boolean isApprover,
        int failedLoginCount,
        Instant lockedUntil) {
}
