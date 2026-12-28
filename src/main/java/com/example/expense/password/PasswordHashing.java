/*
 * 役割: パスワードの照合の部品の設定。
 * 存在理由: アプリの照合と、手元の道具が、同じ部品、同じ設定、同じ長さの上限を使うため。
 */
package com.example.expense.password;

import com.example.expense.domain.InputRules;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/** Argon2id の設定(決定の記録 0004)。部品の既定の値に任せず、すべて明示する。 */
public final class PasswordHashing {

    /** ソルトの長さ(バイト)。根拠は処理の設計書。 */
    static final int SALT_LENGTH = InputRules.HASH_SALT_BYTES;

    /** 出力の長さ(バイト)。根拠は処理の設計書。 */
    static final int HASH_LENGTH = InputRules.HASH_OUTPUT_BYTES;

    /** 並列 p。 */
    static final int PARALLELISM = 1;

    /** メモリー m(KiB)。 */
    static final int MEMORY_KIB = 19456;

    /** 繰り返し t。 */
    static final int ITERATIONS = 2;

    /** 照合を同時に行う数の上限(根拠なし。試運転の値)。 */
    public static final int CONCURRENT_MATCHES = 4;

    /** 値と静的メソッドだけのクラスなので、外から作らせない。 */
    private PasswordHashing() {
    }

    /** 照合の部品を作る。 */
    public static Argon2PasswordEncoder argon2() {
        return new Argon2PasswordEncoder(SALT_LENGTH, HASH_LENGTH, PARALLELISM, MEMORY_KIB, ITERATIONS);
    }

    /** パスワードが長さの上限を超えるなら真。 */
    public static boolean isTooLong(String password) {
        return InputRules.exceeds(password, InputRules.PASSWORD_MAX);
    }

    /**
     * パスワードに、対になっていないサロゲート(文字として正しくない値)があるなら真。
     * 手元の道具も、照合の部品と同じ場所にあるここを通して、同じ見分け方を使う。
     */
    public static boolean hasUnpairedSurrogate(String password) {
        return InputRules.hasUnpairedSurrogate(password);
    }
}
