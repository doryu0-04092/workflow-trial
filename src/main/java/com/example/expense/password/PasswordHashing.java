/*
 * 役割: パスワードの照合の部品の設定。
 * 存在理由: アプリの照合、手元の道具、利用する人の登録の確かめが、同じ部品、同じ設定、同じ長さの上限を使うため。
 */
package com.example.expense.password;

import com.example.expense.domain.InputRules;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/** Argon2id の設定(決定の記録 0004)。部品の既定の値に任せず、すべて明示する。 */
public final class PasswordHashing {

    /** ソルトの長さ(バイト)。根拠は処理の設計書。 */
    static final int SALT_LENGTH = 16;

    /** 出力の長さ(バイト)。根拠は処理の設計書。 */
    static final int HASH_LENGTH = 32;

    /** 並列 p。 */
    static final int PARALLELISM = 1;

    /** メモリー m(KiB)。 */
    static final int MEMORY_KIB = 19456;

    /** 繰り返し t。 */
    static final int ITERATIONS = 2;

    /** 照合を同時に行う数の上限(根拠なし。試運転の値)。 */
    public static final int CONCURRENT_MATCHES = 4;

    /**
     * 決めた方式と設定のハッシュの形(ソルトと出力は、詰め物のない Base64)。上の値から組み立てる。
     * v=19 は Argon2 の版で、変換の側に指定する値がないので、文字で書く。丸かっこの2か所で、ソルトと出力を取り出す。
     */
    private static final Pattern DECIDED_HASH = Pattern.compile("\\$argon2id\\$v=19\\$m=" + MEMORY_KIB
            + ",t=" + ITERATIONS + ",p=" + PARALLELISM + "\\$([A-Za-z0-9+/]+)\\$([A-Za-z0-9+/]+)");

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

    /**
     * 決めた方式の形で、ソルトと出力が決めた長さの Base64 なら真。
     * 形だけを見て通すと、ログインの照合のときに失敗するため、登録の前に長さまで確かめる。
     */
    public static boolean isDecidedHash(String hash) {
        Matcher matcher = DECIDED_HASH.matcher(hash);
        return matcher.matches()
                && isBase64OfLength(matcher.group(1), SALT_LENGTH)
                && isBase64OfLength(matcher.group(2), HASH_LENGTH);
    }

    /** Base64 として読めて、読んだ結果が指定のバイト数なら真。 */
    private static boolean isBase64OfLength(String text, int bytes) {
        try {
            return Base64.getDecoder().decode(text).length == bytes;
        } catch (IllegalArgumentException e) {
            // 長さが半端で、Base64 として読めない
            return false;
        }
    }
}
