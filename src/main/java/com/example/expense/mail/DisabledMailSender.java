/*
 * 役割: 送らない部品(本物の送信を有効にしないときに使う)。
 * 存在理由: 有効にし忘れたときに、送っていない知らせが送信済みと記録されないようにするため。
 */
package com.example.expense.mail;

/** 何も送らずに、「送れなかった」を返す。 */
public class DisabledMailSender implements MailSender {

    /** 送らない。 */
    @Override
    public SendResult send(Mail mail) {
        return SendResult.failure(null, "送信が無効");
    }
}
