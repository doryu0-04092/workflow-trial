/*
 * 役割: 画面に見えるもの、できること、画面の移り方を確かめる(テスト計画書の T-4)。
 * 存在理由: 画面一覧の資料で決めた S-1〜S-5 の中身と矢印が、そのとおりであることを確かめるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.Test;

/** 見えるものと移り方。 */
class ContentScreenIT extends ScreenTestSupport {

    /** 両方の役割の人の、どの画面と表示でも、上部のリンクが同じ並びで、ホームと一覧に移れることを確かめる。 */
    @Test
    void bothRolesHeaderLinksOnEveryScreen() {
        Person both = person(true, true);
        Person other = person(true, false);
        long own = application(both, 100, "自分の分");
        long waiting = application(other, 200, "他人の分");

        login(both);

        assertHeaderOnScreens(BOTH_LINKS, MINE,
                new String[] {MINE, NEW, PENDING, DETAIL + own, DETAIL + waiting},
                new String[] {DETAIL + "999999999"});
    }

    /**
     * 画面を開くたびに、上部の並びを確かめ、「ホーム」と一覧のリンクの1つずつを押して移り先を確かめる。
     * usable は中身が出る画面、missing は「ない」になる詳細。
     */
    private void assertHeaderOnScreens(String[] links, String home, String[] usable, String[] missing) {
        for (String[][] group : new String[][][] {{usable, {"#content"}}, {missing, {"#not-found"}}}) {
            for (String path : group[0]) {
                String shown = group[1][0];
                openShown(path, shown);
                assertHeader(links);
                goHome(home);
                for (int i = 1; i < links.length; i++) {
                    openShown(path, shown);
                    page.locator("#nav").getByText(links[i]).click();
                    assertPath(links[i].equals("自分の申請の一覧") ? MINE : PENDING);
                    assertThat(page.locator("#content")).isVisible();
                }
            }
        }
    }

    /** 画面を開いて、指定の部分が出るまで待つ。 */
    private void openShown(String path, String shown) {
        page.navigate(path);
        assertThat(page.locator(shown)).isVisible();
    }

    /** 両方の役割の人が、本文と戻りのリンクとログアウトで、画面遷移図の矢印のとおりに移れることを確かめる。 */
    @Test
    void movesAlongEveryArrow() {
        Person both = person(true, true);
        Person other = person(true, false);
        long own = application(both, 100, "自分の分");
        long others = application(other, 200, "他人の分");

        login(both);
        page.locator("#content").getByText("経費の申請をする").click();
        assertPath(NEW);
        open(MINE);
        page.locator("#rows a").first().click();
        assertPath(DETAIL + own);
        page.locator("#back-mine").click();
        assertPath(MINE);
        open(PENDING);
        page.locator("#rows a").first().click();
        assertPath(DETAIL + others);
        page.locator("#back-pending").click();
        assertPath(PENDING);
        logout();
    }

    /**
     * 一覧と詳細に決めた項目が出て、自分の申請は一覧 S-4 に出ないことを確かめる。
     * 申請した日時は日本時間で出て、残っていない申請では「記録なし」になる。
     */
    @Test
    void listsAndDetailShowDecidedItems() {
        Person both = person(true, true);
        Person other = person(true, false);
        Person approver = person(false, true);
        long done = application(both, 1000000, "1行目\n  2行目");
        handle(done, approver, "APPROVED");
        long waiting = application(both, 1, "待ち");
        long others = application(other, 3480, "本の代金");
        setAppliedAt(done);
        setAppliedAt(others);
        long old = application(other, 500, "前の版の分");

        login(both);
        assertThat(page.locator("#rows tr")).hasCount(2);
        assertThat(page.locator("#rows tr").first().locator("td")).hasText(new String[] {
            "" + done, "1,000,000円", "1行目\n  2行目", "2030-01-02 00:00", "承認済み", approver.displayName(),
            "2030-01-02 12:04"});
        assertThat(page.locator("#rows tr").nth(1).locator("td")).hasText(
                new String[] {"" + waiting, "1円", "待ち", "記録なし", "申請中", "", ""});
        assertEquals("1行目\n  2行目",
                page.locator("#rows tr").first().locator("td[data-field=content]").innerText());
        open(PENDING);
        assertThat(page.locator("#rows tr")).hasCount(2);
        assertThat(page.locator("#rows tr").first().locator("td")).hasText(
                new String[] {"" + others, other.displayName(), "3,480円", "本の代金", "2030-01-02 00:00"});
        assertThat(page.locator("#rows tr").nth(1).locator("td")).hasText(
                new String[] {"" + old, other.displayName(), "500円", "前の版の分", "記録なし"});
        open(DETAIL + others);
        assertThat(page.locator("#detail td:visible")).hasText(new String[] {
            "" + others, other.displayName(), "3,480円", "本の代金", "2030-01-02 00:00", "申請中"});
        assertThat(page.locator("#actions")).isVisible();
        open(DETAIL + old);
        assertThat(page.locator("#detail td:visible")).hasText(
                new String[] {"" + old, other.displayName(), "500円", "前の版の分", "記録なし", "申請中"});
        assertThat(page.locator("#actions")).isVisible();
        open(DETAIL + waiting);
        assertThat(page.locator("#detail td:visible")).hasText(
                new String[] {"" + waiting, both.displayName(), "1円", "待ち", "記録なし", "申請中", "", ""});
    }

    /** 確かめの表示は、申請の中身を出して「やめる」が選ばれ、やめると何も送らないことを確かめる。 */
    @Test
    void confirmationShowsContentAndCancelSendsNothing() {
        Person approver = person(false, true);
        Person other = person(true, false);
        long id = application(other, 860, "郵送料");
        login(approver);
        open(DETAIL + id);

        for (String[] action : new String[][] {
            {"approve", "この申請を承認しますか。", "承認する"}, {"reject", "この申請を却下しますか。", "却下する"}}) {
            page.locator("#" + action[0] + "-form button").click();
            assertThat(page.locator("#confirm-title")).hasText(action[1]);
            assertThat(page.locator("#confirm dd"))
                    .hasText(new String[] {"" + id, other.displayName(), "860円", "郵送料"});
            assertThat(page.locator("#confirm-ok")).hasText(action[2]);
            assertThat(page.locator("#confirm-cancel")).isFocused();
            page.locator("#confirm-cancel").click();
            assertThat(page.locator("#confirm")).isHidden();
            page.locator("#" + action[0] + "-form button").click();
            page.keyboard().press("Escape");
            assertThat(page.locator("#confirm")).isHidden();
        }

        assertEquals(0, posts("/approve") + posts("/reject"));
        assertEquals("PENDING", row(id).get("status"));
    }

    /** ログイン済みの人もログインの画面を開いて、別の人でログインし直せることを確かめる。 */
    @Test
    void loggedInPersonCanLoginAgain() {
        login(person(true, false));
        page.navigate("/");
        assertThat(page.locator("#login-form")).isVisible();
        Person next = person(false, true);
        fillLogin(next.name(), next.password());
        assertPath(PENDING);
        assertThat(page.locator("#displayName")).hasText(next.displayName());
    }

    /** 幅の狭い画面でも、表が行と欄として読め、横にはみ出さないことを確かめる。 */
    @Test
    void narrowScreenKeepsTable() {
        Person applicant = person(true, false);
        application(applicant, 1, "a".repeat(200));
        context.close();
        context = newContext(new Browser.NewContextOptions().setViewportSize(320, 640));
        page = newPage(context);

        login(applicant);

        assertThat(page.getByRole(AriaRole.ROW)).hasCount(2);
        assertThat(page.getByRole(AriaRole.CELL)).hasCount(7);
        assertEquals(true, page.evaluate("() => document.documentElement.scrollWidth <= window.innerWidth"));
    }
}
