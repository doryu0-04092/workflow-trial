/*
 * 役割: ログイン(API-1)の入力の形と、入力の形の確かめ。
 * 存在理由: 打ち込まれた値を、前後の空白を削らず、文字でない値を文字に置き換えずに受け取るため。
 */
package com.example.expense.dto;

import com.example.expense.domain.InputRules;
import java.util.ArrayList;
import java.util.List;

/**
 * ログインの入力。
 *
 * @param loginName ログインの名前(届いた値のまま)
 * @param password パスワード(届いた値のまま)
 */
// record は、値を入れるだけのクラスを短く書く形。
// 型を Object にすると、数や真偽の値が文字に置き換わらず、届いた型のまま入る
public record LoginRequest(Object loginName, Object password) {

    /**
     * 正しくない欄の名前を返す。すべて正しければ空の並び。
     * どちらも、文字でない値と、文字として壊れた値は正しくない。
     * ログインの名前は空白だけなら空欄とみなし、パスワードは空白だけでもそのまま照合する。
     */
    public List<String> invalidFields() {
        List<String> fields = new ArrayList<>();
        // instanceof の後ろの名前は、型が合ったときにその型として使える変数(無い値は型が合わない)
        if (!(loginName instanceof String name)
                || InputRules.isBlank(name)
                || InputRules.exceeds(name, InputRules.LOGIN_NAME_MAX)
                || InputRules.hasUnpairedSurrogate(name)) {
            fields.add("loginName");
        }
        if (!(password instanceof String secret)
                || secret.isEmpty()
                || InputRules.exceeds(secret, InputRules.PASSWORD_MAX)
                || InputRules.hasUnpairedSurrogate(secret)) {
            fields.add("password");
        }
        return fields;
    }

    /** ログインの名前を文字として返す。invalidFields が空のときにだけ呼ぶ。 */
    public String loginNameText() {
        return (String) loginName;
    }

    /** パスワードを文字として返す。invalidFields が空のときにだけ呼ぶ。 */
    public String passwordText() {
        return (String) password;
    }

    /** 記録などに入っても、打ち込まれた値が出ないようにする。 */
    @Override
    public String toString() {
        return "LoginRequest";
    }
}
