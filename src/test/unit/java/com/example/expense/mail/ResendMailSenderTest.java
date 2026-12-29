/*
 * 役割: Resend を呼ぶ部品の単体のテスト。通信は偽物にするか、手元の中だけのサーバーにつなぐ。
 * 存在理由: 渡す値、失敗の応答と例外の扱い、時間の上限を確かめるため。本物のメールは送らない。
 */
package com.example.expense.mail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.emails.Emails;
import com.resend.services.emails.model.CreateEmailOptions;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Resend を呼ぶ部品。 */
class ResendMailSenderTest {

    private static final Mail MAIL = new Mail("件名", "本文\n2行目");

    private final Resend resend = mock(Resend.class);

    private final Emails emails = mock(Emails.class);

    private final ResendMailSender sender;

    ResendMailSenderTest() {
        when(resend.emails()).thenReturn(emails);
        sender = new ResendMailSender(resend, "from@example.com", "to@example.com");
    }

    /** 送信元、宛先1件、件名、本文を渡し、飾りの付く形式は使わないことを確かめる。 */
    @Test
    void passesValuesAsPlainText() throws ResendException {
        assertEquals(SendResult.success(), sender.send(MAIL));

        ArgumentCaptor<CreateEmailOptions> options = ArgumentCaptor.forClass(CreateEmailOptions.class);
        verify(emails).send(options.capture());
        assertEquals("from@example.com", options.getValue().getFrom());
        assertEquals(List.of("to@example.com"), options.getValue().getTo());
        assertEquals("件名", options.getValue().getSubject());
        assertEquals("本文\n2行目", options.getValue().getText());
        assertNull(options.getValue().getHtml());
    }

    /** どのメールでも、宛先が、受け取った宛先の1件だけになることを確かめる。写しの宛先も付けない。 */
    @Test
    void everyMailGoesOnlyToTheGivenAddress() throws ResendException {
        sender.send(new Mail("件名", "申請者: a@example.com"));
        sender.send(new Mail("別の件名", "別の本文"));

        ArgumentCaptor<CreateEmailOptions> options = ArgumentCaptor.forClass(CreateEmailOptions.class);
        verify(emails, times(2)).send(options.capture());
        for (CreateEmailOptions each : options.getAllValues()) {
            assertEquals(List.of("to@example.com"), each.getTo());
            assertNull(each.getCc());
            assertNull(each.getBcc());
        }
    }

    /** 拒まれた応答は、状態コードと種類だけの「送れなかった」になることを確かめる。数の上限(429)も同じ。 */
    @Test
    void refusalKeepsOnlyStatusAndName() throws ResendException {
        when(emails.send(any(CreateEmailOptions.class)))
                .thenThrow(new ResendException(403, "{\"name\":\"validation_error\",\"message\":\"to@example.com\"}"))
                .thenThrow(new ResendException(429, "{\"name\":\"rate_limit_exceeded\",\"message\":\"x\"}"));

        assertEquals(SendResult.failure(403, "validation_error"), sender.send(MAIL));
        assertEquals(SendResult.failure(429, "rate_limit_exceeded"), sender.send(MAIL));
    }

    /** 種類の名前がないか、決めた形でないときは、文字をそのまま使わないことを確かめる。 */
    @Test
    void unexpectedErrorNameIsNotUsed() throws ResendException {
        when(emails.send(any(CreateEmailOptions.class)))
                .thenThrow(new ResendException(500, "not json"))
                .thenThrow(new ResendException(422, "{\"name\":\"to@example.com\"}"));

        assertEquals(SendResult.failure(500, "不明"), sender.send(MAIL));
        assertEquals(SendResult.failure(422, "不明"), sender.send(MAIL));
    }

    /** 通信の失敗(例外)は、元の例外の種類だけの「送れなかった」になることを確かめる。 */
    @Test
    void transportFailureBecomesResult() throws ResendException {
        when(emails.send(any(CreateEmailOptions.class)))
                .thenThrow(new RuntimeException(new SocketTimeoutException("to@example.com")))
                .thenThrow(new IllegalStateException("to@example.com"));

        assertEquals(SendResult.failure(null, "SocketTimeoutException"), sender.send(MAIL));
        assertEquals(SendResult.failure(null, "IllegalStateException"), sender.send(MAIL));
    }

    /**
     * 応答が少しずつしか届かない場合(1回ごとの読み取りは時間切れにならない)でも、
     * 呼び出し全体が10秒で打ち切られ、「送れなかった」になることを確かめる。相手は手元の中だけのサーバー。
     */
    @Test
    void callOverTenSecondsIsNotSent() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            server.setExecutor(executor);
            server.createContext("/emails", exchange -> {
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream body = exchange.getResponseBody()) {
                    for (int i = 0; i < 16; i++) {
                        body.write(' ');
                        body.flush();
                        Thread.sleep(1000);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (UncheckedIOException | IOException e) {
                    // 呼ぶ側が打ち切ったあとの書き込みは失敗する
                }
            });
            server.start();
            Resend local = ResendMailSender.builder("dummy-key")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .build();
            long started = System.nanoTime();

            SendResult result = new ResendMailSender(local, "from@example.com", "to@example.com").send(MAIL);

            Duration took = Duration.ofNanos(System.nanoTime() - started);
            assertEquals(false, result.sent());
            assertTrue(took.compareTo(Duration.ofMillis(9500)) > 0 && took.compareTo(Duration.ofSeconds(14)) < 0,
                    took.toString());
        } finally {
            server.stop(0);
        }
    }
}
