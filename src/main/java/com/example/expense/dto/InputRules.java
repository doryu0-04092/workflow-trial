/*
 * 役割: 入力の扱いの決まり(空欄の見分け方と、長さの数え方)をまとめる。
 * 存在理由: ログインの入口、パスワードをハッシュにする道具、利用する人の一覧の確かめで、同じ数え方にするため。
 */
package com.example.expense.dto;

/** 空欄と長さの決まり。 */
public final class InputRules {

    /** ログインの名前の長さの上限(users.login_name の varchar(100) に合わせる)。 */
    public static final int LOGIN_NAME_MAX = 100;

    /** パスワードの長さの上限(根拠なし。試運転の値)。 */
    public static final int PASSWORD_MAX = 128;

    /** メールアドレスの長さの上限(根拠は処理の設計書)。 */
    public static final int EMAIL_MAX = 254;

    /** パスワードのハッシュのソルトの長さ(バイト)。根拠は処理の設計書。 */
    public static final int HASH_SALT_BYTES = 16;

    /** パスワードのハッシュの出力の長さ(バイト)。根拠は処理の設計書。 */
    public static final int HASH_OUTPUT_BYTES = 32;

    /** 値と静的メソッドだけのクラスなので、外から作らせない。 */
    private InputRules() {
    }

    /** 無いか、空か、空白(全角の空白を含む)だけなら真。 */
    public static boolean isBlank(String value) {
        // String.isBlank は、全角の空白(U+3000)も空白とみなす
        return value == null || value.isBlank();
    }

    /** 長さが上限を超えるなら真。長さは、UTF-16 の数でなくコードポイントで数える。 */
    public static boolean exceeds(String value, int max) {
        return value.codePointCount(0, value.length()) > max;
    }
}
