/*
 * 役割: Resend(メール送信のサービス)を呼んで、メールを送る部品。
 * 存在理由: 外の仕組みの呼び方と、そのエラーの扱いを、ここだけに閉じ込めるため。
 */
package com.example.expense.mail;

import com.resend.Resend;
import com.resend.core.exception.ResendException;
import com.resend.services.emails.model.CreateEmailOptions;
import java.time.Duration;
import java.util.regex.Pattern;

/** Resend を呼ぶ本物の部品。送信先は部品の初めの値(https)のままで、差し替える設定は持たない。 */
public class ResendMailSender implements MailSender {

    /** 1回の呼び出し(つなぐところから応答を読み終わるまで)の時間の上限(根拠なし。試運転の値)。 */
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    /** 記録に書いてよい、エラーの種類の名前の形。送信のサービスが返す文字なので、形で絞る。 */
    private static final Pattern ERROR_NAME = Pattern.compile("[A-Za-z0-9_]{1,64}");

    private final Resend resend;

    private final String from;

    /** 知らせの宛先(1件)。どのメールも、ここに送る。 */
    private final String to;

    /** API の鍵、送信元、宛先を受け取る。 */
    ResendMailSender(String apiKey, String from, String to) {
        this(builder(apiKey).build(), from, to);
    }

    /** 組み立て済みの Resend の部品、送信元、宛先を受け取る(テストで差し替える)。 */
    ResendMailSender(Resend resend, String from, String to) {
        this.resend = resend;
        this.from = from;
        this.to = to;
    }

    /** 鍵と時間の上限を指定した組み立て役。やり直しは、部品の初めの値(しない)のまま。 */
    static Resend.Builder builder(String apiKey) {
        return Resend.builder().apiKey(apiKey).callTimeout(TIMEOUT);
    }

    /** 送る。失敗は例外にせず、状態コードと種類だけを返す。 */
    @Override
    public SendResult send(Mail mail) {
        CreateEmailOptions options = CreateEmailOptions.builder()
                .from(from)
                .to(to)
                .subject(mail.subject())
                .text(mail.text())
                .build();
        try {
            resend.emails().send(options);
            return SendResult.success();
        } catch (ResendException e) {
            // 数の上限で拒まれた場合(状態コード 429)も、ここに来る
            return SendResult.failure(e.getStatusCode(), errorName(e.getErrorName()));
        } catch (RuntimeException e) {
            // 部品は、通信の失敗や時間切れを、元の例外を包んだ RuntimeException にして投げる
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return SendResult.failure(null, cause.getClass().getSimpleName());
        }
    }

    /** 決めた形の名前だけを通す。 */
    private static String errorName(String name) {
        return name != null && ERROR_NAME.matcher(name).matches() ? name : "不明";
    }
}
