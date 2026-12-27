/*
 * 役割: 有効にしないときの起動と、送らない部品の動きを確かめる(T-1b)。
 * 存在理由: 有効にしないときは本物の部品が作られず、鍵がなくても起動し、知らせが送信済みにならないことを確かめるため。
 * 差し替えの共通の設定(UseFakeMail)は、ここでは使わない(送らない部品そのものを確かめるため)。
 */
package com.example.expense.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.expense.entity.Application;
import com.example.expense.mail.DisabledMailSender;
import com.example.expense.mail.MailSender;
import com.example.expense.repository.ApplicationRepository;
import com.example.expense.repository.NotificationRepository;
import com.example.expense.repository.UserRepository;
import com.example.expense.service.JobService;
import com.example.expense.support.TestUsers;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 有効にしないときのテスト。指定は、環境の値より優先される。 */
@SpringBootTest(properties = {"app.mail.enabled=false", "app.mail.api-key="})
@ActiveProfiles("test")
class MailDisabledIntegrationTest {

    @Autowired
    private MailSender mailSender;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApplicationRepository applications;

    @Autowired
    private NotificationRepository notifications;

    @Autowired
    private JobService job;

    @Autowired
    private JdbcTemplate jdbc;

    /** 送らない部品で送ると、未送信のまま回数が増え、7回目で「送れない」になることを確かめる。 */
    @Test
    void disabledSenderCountsAsNotSent() {
        assertInstanceOf(DisabledMailSender.class, mailSender);
        jdbc.update("DELETE FROM notifications");
        String name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.account(name, TestUsers.newPassword(), true, true));
        long userId = users.findByLoginName(name).orElseThrow().id();
        Application application = new Application(userId, 1, "a");
        applications.insert(application);
        jdbc.update("UPDATE applications SET status = 'APPROVED', handled_by = ?, handled_at = CURRENT_TIMESTAMP"
                + " WHERE id = ?", userId, application.getId());
        notifications.insert(application.getId(), Instant.now().minusSeconds(1));

        job.run();
        assertEquals("UNSENT", row().get("status"));
        assertEquals(1, row().get("send_count"));

        jdbc.update("UPDATE notifications SET send_count = 6, next_send_at = DATEADD('MINUTE', -1, CURRENT_TIMESTAMP)");
        job.run();
        assertEquals("FAILED", row().get("status"));
        assertEquals(7, row().get("send_count"));
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM notifications");
    }
}
