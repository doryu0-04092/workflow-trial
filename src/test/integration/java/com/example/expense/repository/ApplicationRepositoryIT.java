/*
 * 役割: 結合のテスト(T-1b。本物の PostgreSQL を使う)の「リポジトリ」。申請のリポジトリを本物の PostgreSQL につないで確かめる。
 * 存在理由: SQL が本物のデータベースで動き、想定どおりに書き込まれ、読み出せることを確かめるため。
 */
package com.example.expense.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.entity.Application;
import com.example.expense.entity.ApplicationRow;
import com.example.expense.repository.ApplicationRepository;
import com.example.expense.repository.UserRepository;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 申請の読み書き。 */
@UseFakeMail
@SpringBootTest
@ActiveProfiles("e2e")
class ApplicationRepositoryIT {

    @Autowired
    private ApplicationRepository applications;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    /** 新しい人を入れて、番号を返す。 */
    private long newUser() {
        String name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.account(name, TestUsers.newPassword(), true, true));
        return users.findByLoginName(name).orElseThrow().id();
    }

    /** 申請した日時に使う値(表が持てる、100万分の1秒まで)。 */
    private static final Instant APPLIED_AT = Instant.parse("2030-01-01T02:03:04.123456Z");

    /** 入れた値が表に書かれ、振られた番号が返ることを確かめる。 */
    @Test
    void insertsAndReturnsId() {
        long applicant = newUser();
        Application application = new Application(applicant, 500, " 本 \uD842\uDFB7 ", APPLIED_AT);

        assertEquals(1, applications.insert(application));

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM applications WHERE applicant_id = ?", applicant);
        assertEquals(row.get("id"), application.getId());
        assertEquals(500, row.get("amount"));
        assertEquals(" 本 \uD842\uDFB7 ", row.get("content"));
        assertEquals("PENDING", row.get("status"));
        assertNull(row.get("handled_by"));
        assertNull(row.get("handled_at"));
        assertEquals(APPLIED_AT, jdbc.queryForObject("SELECT applied_at FROM applications WHERE id = ?",
                OffsetDateTime.class, application.getId()).toInstant());
    }

    /** 自分の分だけを番号の大きい順に読み、扱った承認者の名前と日時、申請した日時(空を含む)も読めることを確かめる。 */
    @Test
    void readsOnlyOwnApplications() {
        long applicant = newUser();
        long other = newUser();
        long approver = newUser();
        Application first = new Application(applicant, 1, "a", APPLIED_AT);
        Application others = new Application(other, 2, "b", APPLIED_AT);
        Application second = new Application(applicant, 3, "c", APPLIED_AT);
        applications.insert(first);
        applications.insert(others);
        applications.insert(second);
        jdbc.update("UPDATE applications SET status = 'APPROVED', handled_by = ?, handled_at = ? WHERE id = ?",
                approver, OffsetDateTime.of(2030, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC), first.getId());
        // 申請した日時が残っていない申請(前の版が入れた形)にする
        jdbc.update("UPDATE applications SET applied_at = NULL WHERE id = ?", second.getId());

        List<ApplicationRow> rows = applications.findByApplicant(applicant);

        assertEquals(List.of(second.getId(), first.getId()), rows.stream().map(ApplicationRow::id).toList());
        assertNull(rows.get(0).handledByName());
        assertNull(rows.get(0).handledAt());
        String approverName = jdbc.queryForObject(
                "SELECT display_name FROM users WHERE id = ?", String.class, approver);
        assertEquals(approverName, rows.get(1).handledByName());
        assertEquals(Instant.parse("2030-01-02T03:04:05Z"), rows.get(1).handledAt());
        assertNull(rows.get(0).appliedAt());
        assertEquals(APPLIED_AT, rows.get(1).appliedAt());
        assertEquals(rows.get(1),
                applications.findByIdAndApplicant(first.getId(), applicant).orElseThrow());
        assertTrue(applications.findByIdAndApplicant(others.getId(), applicant).isEmpty());
        assertTrue(applications.findByIdAndApplicant(-1, applicant).isEmpty());
    }

    /** 申請中の他人の申請だけを、番号の大きい順に読むことを確かめる。 */
    @Test
    void readsOnlyPendingApplicationsOfOthers() {
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM applications");
        long applicant = newUser();
        long approver = newUser();
        Application first = new Application(applicant, 1, "a", APPLIED_AT);
        Application own = new Application(approver, 2, "b", APPLIED_AT);
        Application approved = new Application(applicant, 3, "c", APPLIED_AT);
        Application second = new Application(applicant, 4, "d", APPLIED_AT);
        for (Application application : List.of(first, own, approved, second)) {
            applications.insert(application);
        }
        applications.handle(approved.getId(), approver, "APPROVED", Instant.parse("2030-01-02T03:04:05Z"));

        List<ApplicationRow> rows = applications.findPendingExceptApplicant(approver);

        assertEquals(List.of(second.getId(), first.getId()), rows.stream().map(ApplicationRow::id).toList());
        assertEquals(APPLIED_AT, rows.get(0).appliedAt());
        assertEquals(rows.get(0),
                applications.findPendingByIdExceptApplicant(second.getId(), approver).orElseThrow());
        for (long hidden : new long[] {own.getId(), approved.getId(), -1}) {
            assertTrue(applications.findPendingByIdExceptApplicant(hidden, approver).isEmpty());
        }
    }

    /** 申請中で自分の申請でないときだけ書き換わり、ほかは0件で行が変わらないことを確かめる。 */
    @Test
    void handlesOnlyPendingApplicationsOfOthers() {
        long applicant = newUser();
        long approver = newUser();
        Instant at = Instant.parse("2030-01-02T03:04:05.123456Z");
        for (String status : new String[] {"APPROVED", "REJECTED"}) {
            Application target = new Application(applicant, 1, "a", APPLIED_AT);
            applications.insert(target);
            Map<String, Object> before =
                    jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", target.getId());

            assertEquals(0, applications.handle(target.getId(), applicant, status, at));
            assertEquals(before, jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", target.getId()));
            assertEquals(1, applications.handle(target.getId(), approver, status, at));
            Map<String, Object> after =
                    jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", target.getId());
            assertEquals(status, after.get("status"));
            assertEquals(approver, after.get("handled_by"));
            assertEquals(at, jdbc.queryForObject("SELECT handled_at FROM applications WHERE id = ?",
                    OffsetDateTime.class, target.getId()).toInstant());
            assertEquals(0, applications.handle(target.getId(), approver, "APPROVED", at.plusSeconds(1)));
            assertEquals(after, jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", target.getId()));
        }
        assertEquals(0, applications.handle(-1, approver, "APPROVED", at));
    }
}
