/*
 * 役割: 送らない部品の単体のテスト。
 * 存在理由: 有効にし忘れても「送れた」と記録されないことを確かめるため。
 */
package com.example.expense.mail;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/** 送らない部品。 */
class DisabledMailSenderTest {

    /** 「送れなかった」を返すことを確かめる。 */
    @Test
    void reportsNotSent() {
        assertFalse(new DisabledMailSender().send(new Mail("to@example.com", "s", "t")).sent());
    }
}
