/*
 * 役割: 本物の送信の部品と、送らない部品の、どちらを使うかを決める。
 * 存在理由: はっきり有効にしたとき(本番)にしか、本物のメールが出ないようにするため。
 */
package com.example.expense.mail;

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

    /**
     * 有効にする設定がちょうど true のときだけ本物の部品を作り、それ以外は送らない部品を作る。
     *
     * @throws IllegalStateException 有効にしたのに、鍵が無いか空のとき(起動が止まる。値は書かない)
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
        return new ResendMailSender(apiKey, environment.getProperty(FROM));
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
