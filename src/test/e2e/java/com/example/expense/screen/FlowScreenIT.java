/*
 * 役割: 画面の操作だけで、申請から承認か却下、結果の確認までを通す(テスト計画書の T-4)。
 * 存在理由: 画面と API とデータベースがつながり、画面の表示が表の中身と合うことを確かめるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.microsoft.playwright.Locator;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 通しの画面のテスト。 */
class FlowScreenIT extends ScreenTestSupport {

    /** 承認のあとに着く画面で、結果の文が出た状態の上部のリンクと、「ホーム」の移り先を確かめる。 */
    @Test
    void headerLeadsHomeAfterDecision() {
        login(person(false, true));
        long id = application(person(true, false), 1, "a");
        open(DETAIL + id);
        decide("approve");
        assertPath(PENDING);
        assertThat(page.locator("#notice")).isVisible();
        assertHeader(APPROVER_LINKS);
        goHome(PENDING);
        logout();
    }

    /** 扱った日時を、画面と同じ形(日本時間)にする。 */
    private String handledAt(long id) {
        return japanTime(jdbc.queryForObject(
                "SELECT handled_at FROM applications WHERE id = ?", OffsetDateTime.class, id).toInstant());
    }

    /** 申請した日時を、画面と同じ形(日本時間)にする。 */
    private String appliedAt(long id) {
        return japanTime(jdbc.queryForObject(
                "SELECT applied_at FROM applications WHERE id = ?", OffsetDateTime.class, id).toInstant());
    }

    private static String japanTime(Instant at) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Tokyo")).format(at);
    }

    /** 申請した日時が残っていない申請が、画面の操作で承認も却下もできることを確かめる。 */
    @Test
    void applicationWithoutAppliedAtCanBeDecided() {
        Person applicant = person(true, false);
        login(person(false, true));

        for (String[] action : new String[][] {{"approve", "APPROVED"}, {"reject", "REJECTED"}}) {
            long id = application(applicant, 1, "a");
            open(DETAIL + id);
            assertThat(page.locator("#detail td[data-field=appliedAt]")).hasText("記録なし");
            decide(action[0]);
            assertPath(PENDING);
            assertThat(page.locator("#notice")).isVisible();
            assertEquals(action[1], row(id).get("status"));
        }
    }

    /** 申請者だけの人が申請し、承認者だけの人が承認か却下をして、申請者が一覧と詳細で結果を確かめる。 */
    @Test
    void applyLogoutDecideAndSeeResult() {
        Person applicant = person(true, false);
        Person approver = person(false, true);

        for (String[] action : new String[][] {
            {"approve", "APPROVED", "承認済み", "承認"}, {"reject", "REJECTED", "却下", "却下"}}) {
            login(applicant);
            assertPath(MINE);
            page.locator("#content").getByText("経費の申請をする").click();
            submitApplication("12345", "出張の交通費 " + action[0]);
            assertPath(MINE);
            long id = jdbc.queryForObject("SELECT MAX(id) FROM applications", Long.class);
            assertThat(page.locator("#notice")).hasText("申請しました。申請の番号は " + id + " です。");
            logout();

            login(approver);
            assertPath(PENDING);
            assertThat(page.locator("#rows td[data-field=appliedAt]")).hasText(appliedAt(id));
            page.locator("#rows a", new com.microsoft.playwright.Page.LocatorOptions().setHasText("" + id)).click();
            assertThat(page.locator("#detail td[data-field=applicantName]")).hasText(applicant.displayName());
            assertThat(page.locator("#detail td[data-field=appliedAt]")).hasText(appliedAt(id));
            decide(action[0]);
            assertPath(PENDING);
            assertThat(page.locator("#notice")).hasText("申請の番号 " + id + " を" + action[3] + "しました。");
            assertThat(page.locator("#empty")).hasText("申請中の申請はありません。");
            logout();

            Map<String, Object> row = row(id);
            assertEquals(action[1], row.get("status"));
            assertEquals(approver.id(), row.get("handled_by"));
            assertEquals(12345, row.get("amount"));
            assertEquals("出張の交通費 " + action[0], row.get("content"));

            login(applicant);
            Locator latest = page.locator("#rows tr").last();
            assertThat(latest.locator("td[data-field=id]")).hasText("" + id);
            assertThat(latest.locator("td[data-field=amount]")).hasText("12,345円");
            assertThat(latest.locator("td[data-field=status]")).hasText(action[2]);
            assertThat(latest.locator("td[data-field=handledByName]")).hasText(approver.displayName());
            assertThat(latest.locator("td[data-field=handledAt]")).hasText(handledAt(id));
            assertThat(latest.locator("td[data-field=appliedAt]")).hasText(appliedAt(id));
            latest.locator("a").click();
            assertThat(page.locator("#detail td[data-field=status]")).hasText(action[2]);
            assertThat(page.locator("#detail td[data-field=appliedAt]")).hasText(appliedAt(id));
            assertThat(page.locator("#detail td[data-field=handledByName]")).hasText(approver.displayName());
            assertThat(page.locator("#detail td[data-field=handledAt]")).hasText(handledAt(id));
            assertThat(page.locator("#actions")).isHidden();
            logout();
        }
    }
}
