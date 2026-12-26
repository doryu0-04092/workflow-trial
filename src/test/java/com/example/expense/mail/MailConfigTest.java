/*
 * 役割: 本物の部品と送らない部品の切り替えの単体のテスト。送信は呼ばない。
 * 存在理由: 有効にしたときだけ本物の部品ができ、有効にして鍵がないと起動が止まることを確かめるため。
 */
package com.example.expense.mail;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

/** 部品の切り替え。 */
class MailConfigTest {

    private final MailConfig config = new MailConfig();

    /** 仮の鍵。本物の鍵の形にしない。 */
    private static final String DUMMY = "dummy-key-value";

    private static MockEnvironment environment(String enabled, String apiKey) {
        MockEnvironment environment = new MockEnvironment();
        if (enabled != null) {
            environment.setProperty("app.mail.enabled", enabled);
        }
        if (apiKey != null) {
            environment.setProperty("app.mail.api-key", apiKey);
        }
        environment.setProperty("app.mail.from", "from@example.com");
        return environment;
    }

    /** 指定がないときと true 以外のときは、鍵があっても送らない部品になることを確かめる。 */
    @Test
    void onlyExactTrueEnablesRealSender() {
        for (String enabled : new String[] {null, "", "false", "TRUE", "yes", "1", " true"}) {
            assertInstanceOf(DisabledMailSender.class, config.mailSender(environment(enabled, DUMMY)), enabled);
        }
        assertInstanceOf(DisabledMailSender.class, config.mailSender(environment(null, null)));
    }

    /** true で鍵があれば、本物の部品になることを確かめる。 */
    @Test
    void trueWithKeyCreatesResendSender() {
        assertInstanceOf(ResendMailSender.class, config.mailSender(environment("true", DUMMY)));
    }

    /** true で鍵がないか空なら、例外になることを確かめる。 */
    @Test
    void trueWithoutKeyFails() {
        for (String apiKey : new String[] {null, "", "  "}) {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> config.mailSender(environment("true", apiKey)));
            assertTrue(error.getMessage().contains("APP_MAIL_API_KEY"));
        }
    }

    /**
     * 有効にして鍵が空だと、部品の組み立て(起動)が止まることを確かめる。
     * 指定した値は、環境変数より優先される。
     */
    @Test
    void startupStopsWhenEnabledWithBlankKey() {
        for (String apiKey : new String[] {"", " "}) {
            new ApplicationContextRunner()
                    .withUserConfiguration(MailConfig.class)
                    .withPropertyValues("app.mail.enabled=true", "app.mail.api-key=" + apiKey)
                    .run(context -> assertNotNull(context.getStartupFailure()));
        }
    }

    /** 鍵の値は置き換えずにそのまま読むので、置き換えの指定に見える値でも、失敗せず、値が表に出ないことを確かめる。 */
    @Test
    void keyWithPlaceholderSyntaxIsNotInterpreted() {
        MailSender sender = config.mailSender(environment("true", "${no.such.key}"));

        assertInstanceOf(ResendMailSender.class, sender);
        assertFalse(sender.toString().contains("no.such"));
    }
}
