/*
 * 役割: 本物の送信の部品と、送らない部品の、どちらを使うかを決める。
 * 存在理由: はっきり有効にしたとき(本番)にしか、本物のメールが出ないようにするためと、
 * 決めた1つの宛先が正しい形でないまま起動しないようにするため。
 */
package com.example.expense.mail;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Email;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;

/** メール送信の部品の用意。 */
@Configuration
public class MailConfig {

    /** 有効にする設定の名前。環境変数では APP_MAIL_ENABLED になる。 */
    static final String ENABLED = "app.mail.enabled";

    /** API の鍵の設定の名前。環境変数では APP_MAIL_API_KEY になる。 */
    static final String API_KEY = "app.mail.api-key";

    /** 送信元の設定の名前。 */
    static final String FROM = "app.mail.from";

    /** 知らせの宛先の設定の名前。環境変数では APP_MAIL_TO になる。 */
    static final String TO = "app.mail.to";

    /**
     * 宛先の長さの上限と、使ってよい文字(半角の英数字と記号。U+0021 から U+007E)。
     * 利用する人のメールアドレスと同じ決まり(処理の設計書の「一覧と登録」)。
     * 層の決まりで、mail は domain と service を呼べないので、ここに同じ決まりを書く。
     */
    private static final int ADDRESS_MAX = 254;

    private static final Pattern ADDRESS_CHARACTERS = Pattern.compile("[\\x21-\\x7E]+");

    /**
     * 有効にする設定がちょうど true のときだけ本物の部品を作り、それ以外は送らない部品を作る。
     *
     * @throws IllegalStateException 有効にしたのに、鍵が無いか空のとき、または宛先が無いか1件のメールアドレスの
     *     形でないとき(起動が止まる。値は書かない)
     */
    @Bean
    public MailSender mailSender(ConfigurableEnvironment environment) {
        if (!"true".equals(rawValue(environment, ENABLED))) {
            return new DisabledMailSender();
        }
        String apiKey = rawValue(environment, API_KEY);
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "メール送信を有効にしたのに、API の鍵(APP_MAIL_API_KEY)がありません");
        }
        String to = rawValue(environment, TO);
        if (!isSingleAddress(to)) {
            throw new IllegalStateException(
                    "メール送信を有効にしたのに、宛先(APP_MAIL_TO)がないか、1件のメールアドレスの形ではありません");
        }
        return new ResendMailSender(apiKey, environment.getProperty(FROM), to);
    }

    /** 1件のメールアドレスの形なら真。無い、空、空白を含むものは偽。 */
    private static boolean isSingleAddress(String value) {
        // 文字の確かめ(1文字以上の、空白でない半角だけ)のあとなので、length は文字の数と同じになる
        if (value == null || !ADDRESS_CHARACTERS.matcher(value).matches() || value.length() > ADDRESS_MAX) {
            return false;
        }
        // try の () に書いた部品は、抜けるときに自動で閉じる
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(new Address(value)).isEmpty();
        }
    }

    /** 「メールアドレスの形か」を、確かめの部品に確かめさせるための入れ物。 */
    // record は、値を持つだけのクラスを1行で作る書き方。@Email は Jakarta Bean Validation の確かめの印
    private record Address(@Email String value) {
    }

    /**
     * 設定の値を、そのまま読む。
     * 通常の読み方は値の中の「ドル記号と波かっこ」を置き換え、失敗すると値を記録に出すので使わない。
     */
    private static String rawValue(ConfigurableEnvironment environment, String name) {
        for (PropertySource<?> source : environment.getPropertySources()) {
            Object value = source.getProperty(name);
            if (value != null) {
                return value.toString();
            }
        }
        return null;
    }
}
