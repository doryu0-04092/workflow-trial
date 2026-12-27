/*
 * 役割: テストで使う偽の部品。本物のメールは送らず、渡されたメールを覚え、指定した結果を返す。
 * 存在理由: 送れた場合と送れない場合を、テストから決めて確かめるため。
 */
package com.example.expense.support;

import com.example.expense.mail.Mail;
import com.example.expense.mail.MailSender;
import com.example.expense.mail.SendResult;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 送ったつもりのメールを覚える部品。 */
public class FakeMailSender implements MailSender {

    private final List<Mail> sent = new CopyOnWriteArrayList<>();

    private final List<Boolean> inTransaction = new CopyOnWriteArrayList<>();

    private volatile Function<Mail, SendResult> behavior = mail -> SendResult.success();

    /** 覚えた中身を消し、「送れた」を返すように戻す。 */
    public void reset() {
        sent.clear();
        inTransaction.clear();
        behavior = mail -> SendResult.success();
    }

    /** メールごとの結果(例外を投げてもよい)を指定する。 */
    public void respondWith(Function<Mail, SendResult> next) {
        behavior = next;
    }

    /** 渡されたメール(渡された順)。 */
    public List<Mail> sent() {
        return List.copyOf(sent);
    }

    /** それぞれの送信のときに、トランザクションの中だったか。 */
    public List<Boolean> inTransaction() {
        return List.copyOf(inTransaction);
    }

    /** 覚えて、指定の結果を返す。 */
    @Override
    public SendResult send(Mail mail) {
        sent.add(mail);
        inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
        return behavior.apply(mail);
    }
}
