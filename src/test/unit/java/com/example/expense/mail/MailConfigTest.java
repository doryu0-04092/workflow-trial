/*
 * 役割: 本物の部品と送らない部品の切り替えの単体のテスト。送信は呼ばない。
 * 存在理由: 有効にしたときだけ本物の部品ができ、有効にして鍵がないか、宛先がないか、宛先の形が違うと
 * 起動が止まることを確かめるため。
 */
package com.example.expense.mail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.emails.Emails;
import com.resend.services.emails.model.CreateEmailOptions;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

/** 部品の切り替え。 */
@ExtendWith(OutputCaptureExtension.class)
class MailConfigTest {

    private final MailConfig config = new MailConfig();

    /** 仮の鍵。本物の鍵の形にしない。 */
    private static final String DUMMY = "dummy-key-value";

    /** 仮の宛先。 */
    private static final String TO = "notify@example.com";

    private static MockEnvironment environment(String enabled, String apiKey) {
        return environment(enabled, apiKey, TO);
    }

    private static MockEnvironment environment(String enabled, String apiKey, String to) {
        MockEnvironment environment = new MockEnvironment();
        if (to != null) {
            environment.setProperty("app.mail.to", to);
        }
        if (enabled != null) {
            environment.setProperty("app.mail.enabled", enabled);
        }
        if (apiKey != null) {
            environment.setProperty("app.mail.api-key", apiKey);
        }
        environment.setProperty("app.mail.from", "from@example.com");
        return environment;
    }

    /** 指定の長さの、形の正しいメールアドレスを作る(UserRegistrationServiceTest と同じ作り方)。 */
    private static String emailOfLength(int length) {
        // 「@」の前は64文字まで、「@」の後ろの区切りは63文字までという形の決まりの中で長さを作る
        String domain = "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(length - 64 - 1 - 128);
        return "a".repeat(64) + "@" + domain;
    }

    /** 指定がないときと true 以外のときは、鍵があっても送らない部品になることを確かめる。 */
    @Test
    void onlyExactTrueEnablesRealSender() {
        for (String enabled : new String[] {null, "", "false", "TRUE", "yes", "1", " true"}) {
            assertInstanceOf(DisabledMailSender.class, config.mailSender(environment(enabled, DUMMY)), enabled);
        }
        assertInstanceOf(DisabledMailSender.class, config.mailSender(environment(null, null)));
    }

    /** 有効にしないときは、宛先がなくても、形が違っても、送らない部品になることを確かめる。 */
    @Test
    void disabledNeedsNoDestination() {
        for (String to : new String[] {null, "", "not-an-address"}) {
            assertInstanceOf(DisabledMailSender.class, config.mailSender(environment(null, null, to)), to);
            assertInstanceOf(DisabledMailSender.class, config.mailSender(environment("false", DUMMY, to)), to);
        }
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

    /** app.mail.to の値が送信の部品の宛先に、app.mail.from の値が送信元になることを確かめる。 */
    @Test
    void configuredValuesAreUsedAsDestinationAndSender() throws ResendException {
        MailSender sender = config.mailSender(environment("true", DUMMY));
        Resend resend = mock(Resend.class);
        Emails emails = mock(Emails.class);
        when(resend.emails()).thenReturn(emails);
        // 通信しないように、組み立てられた部品の中の Resend の部品だけを、偽物に差し替える
        ReflectionTestUtils.setField(sender, "resend", resend);

        sender.send(new Mail("件名", "本文"));

        ArgumentCaptor<CreateEmailOptions> options = ArgumentCaptor.forClass(CreateEmailOptions.class);
        verify(emails).send(options.capture());
        assertEquals(List.of(TO), options.getValue().getTo());
        assertEquals("from@example.com", options.getValue().getFrom());
    }

    /** 宛先が、無い、空、空白だけ、1件のメールアドレスの形でないときは、例外になり、文に値がないことを確かめる。 */
    @Test
    void trueWithoutSingleAddressFails() {
        for (String to : new String[] {
            null, "", "  ", "\u3000", "taro", "taro@", "@example.com", "taro@example.com\n",
            " taro@example.com", "taro@example.com ", "ta ro@example.com", "ta\u001Fro@example.com",
            "ta\u007Fro@example.com", "ta\u0080ro@example.com", "ta\u2028ro@example.com",
            "ta\u2029ro@example.com", "たろう@example.com", "ta\uD800ro@example.com",
            "a@example.com,b@example.com", "a@example.com, b@example.com", "a@example.com;b@example.com",
            "${no.such.key}", emailOfLength(255)
        }) {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> config.mailSender(environment("true", DUMMY, to)), String.valueOf(to));
            assertEquals("メール送信を有効にしたのに、宛先(APP_MAIL_TO)がないか、1件のメールアドレスの形ではありません",
                    error.getMessage());
            assertNull(error.getCause());
        }
    }

    /** 254文字ちょうどと、使ってよい記号を含む1件では作れ、値の中の置き換えの指定はそのまま使うことを確かめる。 */
    @Test
    void singleAddressAtTheBoundaryIsAccepted() {
        assertEquals(254, emailOfLength(254).length());
        for (String to : new String[] {
            emailOfLength(254), "!#$%&'*+-/=?^_`{|}~.a1@example.com", "a${no.such}@example.com"
        }) {
            MailSender sender = config.mailSender(environment("true", DUMMY, to));

            assertEquals(to, ReflectionTestUtils.getField(sender, "to"));
        }
    }

    /**
     * 宛先の形が違うと起動が止まり、起動の記録の全体と、例外の原因も含めた中身に、値が出ないことを確かめる。
     * 指定した値は、環境変数より優先される。
     */
    @Test
    void startupStopsWithoutSingleAddressAndDoesNotLogTheValue(CapturedOutput output) {
        // それぞれの値に、記録を探すための目印を入れる
        String tooLong = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "z".repeat(62);
        assertEquals(255, tooLong.length());
        String[][] cases = {
            {"", null},
            {"  ", null},
            {"marker-newline@example.com\n", "marker-newline"},
            {"marker-first@example.com,marker-second@example.com", "marker-first"},
            {"marker-without-at.example.com", "marker-without-at"},
            {tooLong, "z".repeat(62)},
        };
        for (String[] each : cases) {
            Exception error = assertThrows(Exception.class, () -> start(each[0]));

            StringWriter trace = new StringWriter();
            // 原因の例外まで含めた全体を文字にする
            error.printStackTrace(new PrintWriter(trace));
            assertTrue(trace.toString().contains("APP_MAIL_TO"));
            if (each[1] != null) {
                assertFalse(trace.toString().contains(each[1]), each[1]);
                assertFalse(output.getAll().contains(each[1]), each[1]);
            }
        }
        // 起動の失敗の記録を捕まえていること(空の記録を調べて通らないようにする)
        assertTrue(output.getAll().contains("APP_MAIL_TO"));

        try (ConfigurableApplicationContext context = start(emailOfLength(254))) {
            assertInstanceOf(ResendMailSender.class, context.getBean(MailSender.class));
        }
    }

    /** 送信を有効にし、指定の宛先で、メールの設定だけのアプリを起こす。 */
    private static ConfigurableApplicationContext start(String to) {
        return new SpringApplicationBuilder(MailConfig.class)
                .web(WebApplicationType.NONE)
                .run("--app.mail.enabled=true", "--app.mail.api-key=" + DUMMY, "--app.mail.to=" + to);
    }
}
