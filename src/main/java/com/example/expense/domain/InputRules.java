/*
 * 役割: 入力の扱いの決まり(空白と空欄の見分け方、長さの数え方、文字として壊れた値の見分け方)をまとめる。
 * 存在理由: ログインの入口、パスワードをハッシュにする道具、利用する人の一覧の確かめで、同じ数え方にするため。
 */
package com.example.expense.domain;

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

    /** 申請の金額の上限(円。根拠は処理の設計書の「値」。根拠なし。試運転の値)。 */
    public static final int AMOUNT_MAX = 1_000_000;

    /** 申請の内容の長さの上限(applications.content の varchar(200) に合わせる)。 */
    public static final int CONTENT_MAX = 200;

    /** 値と静的メソッドだけのクラスなので、外から作らせない。 */
    private InputRules() {
    }

    /**
     * 空白とみなす文字なら真。Java の isWhitespace(タブ、改行なども含む)か、
     * isSpaceChar(U+00A0、U+2007、U+202F などの改行できない空白、全角の空白も含む)に当たる文字。
     */
    public static boolean isSpace(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    /** 無いか、空か、空白だけなら真。 */
    public static boolean isBlank(String value) {
        // InputRules::isSpace は、1文字ずつ isSpace に渡す書き方
        return value == null || value.codePoints().allMatch(InputRules::isSpace);
    }

    /** 前か後ろに空白があるなら真。 */
    public static boolean hasSurroundingSpace(String value) {
        return !value.isEmpty()
                && (isSpace(value.codePointAt(0)) || isSpace(value.codePointBefore(value.length())));
    }

    /**
     * 対になっていないサロゲート(2つで1文字を表す符号の片方だけ)があるなら真。文字として正しくない値である。
     */
    public static boolean hasUnpairedSurrogate(String value) {
        // codePoints は、対になった2つを1文字にまとめるので、この範囲の値が残るのは片方だけのときである
        return value.codePoints()
                .anyMatch(codePoint -> codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE);
    }

    /**
     * URL の申請の番号を読む。半角の数字(前に - が付いてもよい)で、long に収まるときだけ値を返し、
     * それ以外は null。
     */
    public static Long applicationNumber(String text) {
        if (!text.matches("-?[0-9]+")) {
            return null;
        }
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 長さが上限を超えるなら真。長さは、UTF-16 の数でなくコードポイントで数える。 */
    public static boolean exceeds(String value, int max) {
        return value.codePointCount(0, value.length()) > max;
    }
}
