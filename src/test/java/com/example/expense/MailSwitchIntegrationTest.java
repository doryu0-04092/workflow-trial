/*
 * 役割: 有効にする設定が true でも、アプリを起動するテストでは偽の部品が使われることを確かめる(T-1b)。
 * 存在理由: 手元の環境で有効にする設定をしていても、テストで本物のメールが出ないようにするため。
 */
package com.example.expense;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.expense.mail.MailSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 有効にした設定でのテスト。鍵は、仮の値に固定する(環境の値より優先される)。 */
@UseFakeMail
@SpringBootTest(properties = {"app.mail.enabled=true", "app.mail.api-key=dummy-key-for-test"})
@ActiveProfiles("test")
class MailSwitchIntegrationTest {

    @Autowired
    private MailSender mailSender;

    /** サービスに渡る部品が、偽の部品であることを確かめる。 */
    @Test
    void fakeIsUsedEvenWhenEnabled() {
        assertInstanceOf(FakeMailSender.class, mailSender);
    }
}
