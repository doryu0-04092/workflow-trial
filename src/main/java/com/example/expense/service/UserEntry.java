/*
 * 役割: 利用する人の一覧の、1人分の形。
 * 存在理由: 一覧の項目を、データベースに入れる前に確かめるため。
 */
package com.example.expense.service;

import jakarta.validation.constraints.Email;
import java.util.List;

/**
 * 一覧の1人分。
 *
 * @param loginName ログインの名前
 * @param displayName 表示の名前
 * @param roles 役割の名前
 * @param email メールアドレス(知らせの送信には使わない)
 * @param passwordHash パスワードのハッシュ
 */
// @Email は、Jakarta Bean Validation の「メールアドレスの形か」を確かめる印
public record UserEntry(
        String loginName, String displayName, List<String> roles, @Email String email, String passwordHash) {

    /** 記録などに入っても、一覧の中身が出ないようにする。 */
    @Override
    public String toString() {
        return "UserEntry";
    }
}
