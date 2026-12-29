/*
 * 役割: メール送信の約束(インターフェース)。
 * 存在理由: サービスがこの約束だけに頼ることで、送信のサービスの部品を差し替えられるようにするため。
 */
package com.example.expense.mail;

/** メールを1通送る。宛先は、呼ぶ側でなく、送る部品が持つ。 */
public interface MailSender {

    /**
     * 送る。
     *
     * @return 送れたか、送れなかったか
     */
    SendResult send(Mail mail);
}
