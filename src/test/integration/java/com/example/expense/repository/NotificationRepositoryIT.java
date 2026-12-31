/*
 * 役割: 結合のテスト(T-1b。本物の PostgreSQL を使う)の「リポジトリ」のうち、知らせと、期限が切れたログインの状態の片付けの分。
 * 存在理由: 本物の PostgreSQL で、読み出しの順と数と境目と中身、書き換えの条件、同時の書き換え、消す SQL が
 * 決めたとおりに動くことを確かめるため。
 */
package com.example.expense.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.expense.entity.Application;
import com.example.expense.entity.NotificationRow;
import com.example.expense.repository.ApplicationRepository;
import com.example.expense.repository.ExpiredSessionRepository;
import com.example.expense.repository.NotificationRepository;
import com.example.expense.repository.UserRepository;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 知らせのリポジトリ。 */
@UseFakeMail
@SpringBootTest
@ActiveProfiles("e2e")
class NotificationRepositoryIT {

    private static final Instant NOW = Instant.parse("2030-03-01T00:10:00Z");

    @Autowired
    private NotificationRepository notifications;

    @Autowired
    private ExpiredSessionRepository sessions;

    @Autowired
    private ApplicationRepository applications;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private long applicant;

    private long approver;

    /** ほかのテストの知らせを片付けて、申請者と承認者を入れる。 */
    @BeforeEach
    void prepare() {
        jdbc.update("DELETE FROM notifications");
        applicant = newUser();
        approver = newUser();
    }

    /** 新しい人を入れて、番号を返す。 */
    private long newUser() {
        String name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.account(name, TestUsers.newPassword(), true, true));
        return users.findByLoginName(name).orElseThrow().id();
    }

    /** 扱った日時を指定して、承認済みの申請と、未送信の知らせを入れる。 */
    private long unsent(Instant handledAt, Instant nextSendAt) {
        Application application = new Application(applicant, 500, "内容", NOW);
        applications.insert(application);
        applications.handle(application.getId(), approver, "APPROVED", handledAt);
        notifications.insert(application.getId(), nextSendAt);
        return application.getId();
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM notifications WHERE application_id = ?", id);
    }

    private static List<Long> ids(List<NotificationRow> rows) {
        return rows.stream().map(NotificationRow::applicationId).toList();
    }

    /** 送るときに読む中身が、申請と利用する人の表と合うことを確かめる。 */
    @Test
    void readsMailSource() {
        long id = unsent(NOW.minusSeconds(60), NOW);

        NotificationRow row = notifications.findUnsent(id).orElseThrow();

        assertEquals(500, row.amount());
        assertEquals("内容", row.content());
        assertEquals("APPROVED", row.result());
        assertEquals(applicant, row.applicantId());
        assertEquals(displayName(applicant), row.applicantName());
        assertEquals(approver, row.approverId());
        assertEquals(displayName(approver), row.approverName());
        assertEquals(NOW.minusSeconds(60), row.handledAt());
    }

    /** 扱った日時が早い順(同じなら番号順)に、今以前(ちょうどを含む)のものだけを、指定の件数まで読むことを確かめる。 */
    @Test
    void readsDueInOrder() {
        long late = unsent(NOW.minusSeconds(10), NOW);
        long early = unsent(NOW.minusSeconds(30), NOW.minusSeconds(1));
        long sameFirst = unsent(NOW.minusSeconds(20), NOW);
        long sameSecond = unsent(NOW.minusSeconds(20), NOW);
        unsent(NOW.minusSeconds(40), NOW.plusSeconds(1));

        assertEquals(List.of(early, sameFirst, sameSecond, late), ids(notifications.findAllDue(NOW)));
        assertEquals(List.of(early, sameSecond), ids(notifications.findDueExcept(NOW, sameFirst, 2)));
    }

    /** 指定した人の表示の名前を読む。 */
    private String displayName(long userId) {
        return jdbc.queryForObject("SELECT display_name FROM users WHERE id = ?", String.class, userId);
    }

    /** 指定した申請者の申請を指定した承認者が扱った形にして、未送信の知らせを入れ、読み出されるはずの1行を返す。 */
    private NotificationRow unsentOf(long applicantId, long approverId, int amount, String content, String result,
            Instant handledAt) {
        Application application = new Application(applicantId, amount, content, NOW);
        applications.insert(application);
        applications.handle(application.getId(), approverId, result, handledAt);
        notifications.insert(application.getId(), NOW);
        return new NotificationRow(application.getId(), amount, content, result, applicantId,
                displayName(applicantId), approverId, displayName(approverId), handledAt);
    }

    /** 一緒に送る、ほかの未送信の知らせを読むと、それぞれの申請者と扱った承認者、その申請の中身になることを確かめる。 */
    @Test
    void otherUnsentNotificationsKeepEachApplicantAndContent() {
        NotificationRow first =
                unsentOf(applicant, approver, 500, "一人目の内容", "APPROVED", NOW.minusSeconds(30));
        NotificationRow second =
                unsentOf(newUser(), newUser(), 700, "二人目の内容", "REJECTED", NOW.minusSeconds(20));
        // 今扱った申請の知らせは、この読み出しからは除かれる
        long current = unsent(NOW.minusSeconds(10), NOW);

        assertEquals(List.of(first, second), notifications.findDueExcept(NOW, current, 5));
    }

    /** ジョブが読む知らせが、それぞれの申請者と扱った承認者、その申請の中身になることを確かめる。 */
    @Test
    void jobNotificationsKeepEachApplicantAndContent() {
        NotificationRow first =
                unsentOf(applicant, approver, 500, "一人目の内容", "APPROVED", NOW.minusSeconds(30));
        NotificationRow second =
                unsentOf(newUser(), newUser(), 700, "二人目の内容", "REJECTED", NOW.minusSeconds(20));

        assertEquals(List.of(first, second), notifications.findAllDue(NOW));
    }

    /**
     * 同じ知らせの「送れなかった」を同時に書いても、回数を2回とも数えることを確かめる。
     * 1つ目を確定する前に2つ目を始め、2つ目が待っていることを確かめてから、1つ目を確定する。
     */
    @Test
    void concurrentFailuresAreBothCounted() throws Exception {
        long id = unsent(NOW, NOW);
        TransactionTemplate first = new TransactionTemplate(transactions);
        TransactionTemplate second = new TransactionTemplate(transactions);
        // 2つ目が待ち続けないように、時間の上限(秒)を付ける
        second.setTimeout(10);

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            // execute は、中の処理が終わると確定する。2つ目の結果を待つのは、確定したあと
            Future<Integer> other = first.execute(status -> {
                assertEquals(1, notifications.markNotSent(id, NOW.plusSeconds(600), 7));
                Future<Integer> future = pool.submit(() -> second.execute(inner ->
                        notifications.markNotSent(id, NOW.plusSeconds(600), 7)));
                assertThrows(TimeoutException.class, () -> future.get(500, TimeUnit.MILLISECONDS));
                return future;
            });
            assertEquals(1, other.get(10, TimeUnit.SECONDS));
        }

        assertEquals(2, row(id).get("send_count"));
    }

    /** 送れた結果と送れなかった結果の書き込みと、7回目で「送れない」になることを確かめる。 */
    @Test
    void writesResults() {
        long id = unsent(NOW, NOW);
        for (int attempt = 1; attempt <= 6; attempt++) {
            assertEquals(1, notifications.markNotSent(id, NOW.plusSeconds(600L * attempt), 7));
            assertEquals("UNSENT", notifications.findStatus(id));
            assertEquals(attempt, row(id).get("send_count"));
            assertEquals(NOW.plusSeconds(600L * attempt),
                    jdbc.queryForObject("SELECT next_send_at FROM notifications WHERE application_id = ?",
                            OffsetDateTime.class, id).toInstant());
        }
        assertEquals(1, notifications.markNotSent(id, NOW.plusSeconds(4200), 7));
        assertEquals("FAILED", notifications.findStatus(id));
        assertEquals(7, row(id).get("send_count"));
        assertNull(row(id).get("next_send_at"));
        Map<String, Object> failed = row(id);
        assertEquals(0, notifications.markSent(id));
        assertEquals(0, notifications.markNotSent(id, NOW, 7));
        assertEquals(failed, row(id));

        long sent = unsent(NOW, NOW);
        assertEquals(1, notifications.markSent(sent));
        assertEquals("SENT", notifications.findStatus(sent));
        assertEquals(1, row(sent).get("send_count"));
        assertNull(row(sent).get("next_send_at"));
        Map<String, Object> done = row(sent);
        assertEquals(0, notifications.markSent(sent));
        assertEquals(0, notifications.markNotSent(sent, NOW, 7));
        assertEquals(done, row(sent));
    }

    /** 期限が今以前の状態だけが、中身の行ごと消えることを確かめる。 */
    @Test
    void deletesExpiredSessionsWithAttributes() {
        long now = System.currentTimeMillis();
        String past = session(now - 1);
        String exact = session(now);
        String future = session(now + 60_000);

        sessions.deleteExpired(now);

        for (String gone : new String[] {past, exact}) {
            assertEquals(0, count("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRIMARY_ID = ?", gone));
            assertEquals(0,
                    count("SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES WHERE SESSION_PRIMARY_ID = ?", gone));
        }
        assertEquals(1, count("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRIMARY_ID = ?", future));
        assertEquals(1,
                count("SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES WHERE SESSION_PRIMARY_ID = ?", future));
    }

    /** 期限を指定して、中身を1つ持つログインの状態を入れる。 */
    private String session(long expiry) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO SPRING_SESSION (PRIMARY_ID, SESSION_ID, CREATION_TIME, LAST_ACCESS_TIME,"
                + " MAX_INACTIVE_INTERVAL, EXPIRY_TIME) VALUES (?, ?, 0, 0, 1800, ?)", id, id, expiry);
        jdbc.update("INSERT INTO SPRING_SESSION_ATTRIBUTES (SESSION_PRIMARY_ID, ATTRIBUTE_NAME, ATTRIBUTE_BYTES)"
                + " VALUES (?, 'a', ?)", id, new byte[] {0});
        return id;
    }

    private int count(String sql, String id) {
        return jdbc.queryForObject(sql, Integer.class, id);
    }
}
