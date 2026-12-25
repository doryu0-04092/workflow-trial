/*
 * 役割: ログイン(API-1)の入力の形と、入力の形の確かめ。
 * 存在理由: 打ち込まれた値を、前後の空白を削らずにそのまま受け取るため。
 */
package com.example.expense.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * ログインの入力。
 *
 * @param loginName ログインの名前
 * @param password パスワード
 */
// record は、値を入れるだけのクラスを短く書く形
public record LoginRequest(String loginName, String password) {

    /**
     * 正しくない欄の名前を返す。すべて正しければ空の並び。
     * ログインの名前は空白だけなら空欄とみなし、パスワードは空白だけでもそのまま照合する。
     */
    public List<String> invalidFields() {
        List<String> fields = new ArrayList<>();
        if (InputRules.isBlank(loginName) || InputRules.exceeds(loginName, InputRules.LOGIN_NAME_MAX)) {
            fields.add("loginName");
        }
        if (password == null || password.isEmpty() || InputRules.exceeds(password, InputRules.PASSWORD_MAX)) {
            fields.add("password");
        }
        return fields;
    }

    /** 記録などに入っても、打ち込まれた値が出ないようにする。 */
    @Override
    public String toString() {
        return "LoginRequest";
    }
}
