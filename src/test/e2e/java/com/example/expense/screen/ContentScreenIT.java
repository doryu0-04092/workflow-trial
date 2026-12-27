/*
 * 役割: 画面に見えるもの、できること、画面の移り方を確かめる(テスト計画書の T-4)。
 * 存在理由: 画面一覧の資料で決めた S-1〜S-5 の中身と矢印が、そのとおりであることを確かめるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.options.AriaRole;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 見えるものと移り方。 */
class ContentScreenIT extends ScreenTestSupport {

    /** 役割に応じた移り先と、上部の表示の名前と役割を確かめる。 */
    @Test
    void loginMovesByRoleAndShowsUser() {
        Person applicant = person(true, false);
        Person approver = person(false, true);
        Person both = person(true, true);

        login(applicant);
        assertPath(MINE);
        assertThat(page.locator("#user-info")).hasText("ログイン中: " + applicant.displayName() + "（申請者）");
        assertHeader(APPLICANT_LINKS);
        logout();
        login(approver);
        assertPath(PENDING);
        assertThat(page.locator("#user-info")).hasText("ログイン中: " + approver.displayName() + "（承認者）");
        assertHeader(APPROVER_LINKS);
        logout();
        login(both);
        assertPath(MINE);
        assertThat(page.locator("#user-info")).hasText("ログイン中: " + both.displayName() + "（申請者・承認者）");
        assertHeader(BOTH_LINKS);
    }

    /** 申請者だけの人の、どの画面と表示でも、上部のリンクが同じ並びで、ホームと一覧に移れることを確かめる。 */
    @Test
    void applicantHeaderLinksOnEveryScreen() {
        Person applicant = person(true, false);
        Person other = person(true, false);
        long own = application(applicant, 100, "自分の分");
        long invisible = application(other, 200, "他人の分");

        login(applicant);

        assertHeaderOnScreens(APPLICANT_LINKS, MINE,
                new String[] {MINE, NEW, DETAIL + own},
                new String[] {DETAIL + "abc", DETAIL + "999999999", DETAIL + invisible},
                new String[] {PENDING});
    }

    /** 承認者だけの人の、どの画面と表示でも、上部のリンクが同じ並びで、ホームと一覧に移れることを確かめる。 */
    @Test
    void approverHeaderLinksOnEveryScreen() {
        Person approver = person(false, true);
        Person other = person(true, false);
        long waiting = application(other, 100, "他人の分");
        long invisible = application(other, 200, "扱い済み");
        handle(invisible, approver, "APPROVED");

        login(approver);

        assertHeaderOnScreens(APPROVER_LINKS, PENDING,
                new String[] {PENDING, DETAIL + waiting},
                new String[] {DETAIL + "abc", DETAIL + "999999999", DETAIL + invisible},
                new String[] {MINE, NEW});
    }

    /** 両方の役割の人の、どの画面と表示でも、上部のリンクが同じ並びで、ホームと一覧に移れることを確かめる。 */
    @Test
    void bothRolesHeaderLinksOnEveryScreen() {
        Person both = person(true, true);
        Person other = person(true, false);
        long own = application(both, 100, "自分の分");
        long waiting = application(other, 200, "他人の分");
        long invisible = application(other, 300, "扱い済み");
        handle(invisible, both, "REJECTED");

        login(both);

        assertHeaderOnScreens(BOTH_LINKS, MINE,
                new String[] {MINE, NEW, PENDING, DETAIL + own, DETAIL + waiting},
                new String[] {DETAIL + "abc", DETAIL + "999999999", DETAIL + invisible},
                new String[] {});
    }

    /**
     * 画面を開くたびに、上部の並びを確かめ、「ホーム」と一覧のリンクの1つずつを押して移り先を確かめる。
     * usable は中身が出る画面、missing は「ない」になる詳細、refused は役割が足りない画面。
     */
    private void assertHeaderOnScreens(String[] links, String home, String[] usable, String[] missing,
            String[] refused) {
        for (String[][] group : new String[][][] {
            {usable, {"#content"}}, {missing, {"#not-found"}}, {refused, {"#not-allowed"}}}) {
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

    /** 両方の役割の人が、画面遷移図の矢印のとおりに移れることを確かめる。 */
    @Test
    void movesAlongEveryArrow() {
        Person both = person(true, true);
        Person other = person(true, false);
        long own = application(both, 100, "自分の分");
        long others = application(other, 200, "他人の分");

        login(both);
        page.locator("#content").getByText("経費の申請をする").click();
        assertPath(NEW);
        page.locator("#nav").getByText("自分の申請の一覧").click();
        assertPath(MINE);
        open(NEW);
        page.locator("#nav").getByText("申請中の申請の一覧").click();
        assertPath(PENDING);
        open(DETAIL + own);
        page.locator("#nav").getByText("申請中の申請の一覧").click();
        assertPath(PENDING);
        open(DETAIL + others);
        page.locator("#nav").getByText("自分の申請の一覧").click();
        assertPath(MINE);
        page.locator("#rows a").first().click();
        assertPath(DETAIL + own);
        page.locator("#back-mine").click();
        assertPath(MINE);
        page.locator("#nav").getByText("申請中の申請の一覧").click();
        assertPath(PENDING);
        page.locator("#rows a").first().click();
        assertPath(DETAIL + others);
        page.locator("#back-pending").click();
        assertPath(PENDING);
        page.locator("#nav").getByText("自分の申請の一覧").click();
        assertPath(MINE);
        logout();

        for (String path : new String[] {NEW, PENDING, DETAIL + own}) {
            login(both);
            open(path);
            logout();
        }
    }

    /** 一覧は、番号が2桁にまたがっても、受け取った並びによらず数の小さい順になることを確かめる。 */
    @Test
    void listsAreSortedByNumber() {
        Person both = person(true, true);
        Person other = person(true, false);
        List<String> mine = new ArrayList<>();
        List<String> pending = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            mine.add("" + application(both, i + 1, "自分 " + i));
            pending.add("" + application(other, i + 1, "他人 " + i));
        }

        login(both);
        assertEquals(mine, listedIds());
        open(PENDING);
        assertEquals(pending, listedIds());

        // 番号の桁が違う並び(文字の順だと 10、2、9 になる)を、応答を差し替えて確かめる
        page.route("**/api/applications/mine", route -> route.fulfill(response(200, "["
                + item(10) + "," + item(2) + "," + item(9) + "]")));
        open(MINE);
        assertEquals(List.of("2", "9", "10"), listedIds());
        page.route("**/api/applications/pending", route -> route.fulfill(response(200, "["
                + item(9) + "," + item(100) + "," + item(11) + "]")));
        open(PENDING);
        assertEquals(List.of("9", "11", "100"), listedIds());
    }

    private static String item(int id) {
        return "{\"id\":" + id + ",\"applicantName\":\"a\",\"amount\":1,\"content\":\"c\",\"status\":\"PENDING\","
                + "\"handledByName\":null,\"handledAt\":null}";
    }

    /** 0件のときは、表を出さずに決まった文を出すことを確かめる。 */
    @Test
    void emptyListsShowSentence() {
        login(person(true, true));
        assertThat(page.locator("#table")).isHidden();
        assertThat(page.locator("#empty")).hasText("申請はありません。");
        open(PENDING);
        assertThat(page.locator("#table")).isHidden();
        assertThat(page.locator("#empty")).hasText("申請中の申請はありません。");
    }

    /** 一覧と詳細に決めた項目が出て、自分の申請は一覧 S-4 に出ないことを確かめる。 */
    @Test
    void listsAndDetailShowDecidedItems() {
        Person both = person(true, true);
        Person other = person(true, false);
        Person approver = person(false, true);
        long done = application(both, 1000000, "1行目\n  2行目");
        handle(done, approver, "APPROVED");
        long waiting = application(both, 1, "待ち");
        long others = application(other, 3480, "本の代金");

        login(both);
        assertThat(page.locator("#rows tr")).hasCount(2);
        assertThat(page.locator("#rows tr").first().locator("td")).hasText(new String[] {
            "" + done, "1,000,000円", "1行目\n  2行目", "承認済み", approver.displayName(), "2030-01-02 12:04"});
        assertThat(page.locator("#rows tr").nth(1).locator("td")).hasText(
                new String[] {"" + waiting, "1円", "待ち", "申請中", "", ""});
        assertEquals("1行目\n  2行目",
                page.locator("#rows tr").first().locator("td[data-field=content]").innerText());
        open(PENDING);
        assertThat(page.locator("#rows tr")).hasCount(1);
        assertThat(page.locator("#rows td")).hasText(
                new String[] {"" + others, other.displayName(), "3,480円", "本の代金"});
        open(DETAIL + others);
        assertThat(page.locator("#detail td:visible")).hasText(
                new String[] {"" + others, other.displayName(), "3,480円", "本の代金", "申請中"});
        assertThat(page.locator("#actions")).isVisible();
        open(DETAIL + waiting);
        assertThat(page.locator("#detail td:visible")).hasText(
                new String[] {"" + waiting, both.displayName(), "1円", "待ち", "申請中", "", ""});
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
        assertThat(page.getByRole(AriaRole.CELL)).hasCount(6);
        assertEquals(true, page.evaluate("() => document.documentElement.scrollWidth <= window.innerWidth"));
    }
}
