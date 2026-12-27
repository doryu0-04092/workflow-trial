/*
 * 役割: ログインしていない人、役割が足りない人、見えない申請、ログアウトのあとの画面を確かめる(テスト計画書の T-4)。
 * 存在理由: 見せない中身と操作が、画面に出ないことを確かめるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 使える人の画面のテスト。 */
class AccessScreenIT extends ScreenTestSupport {

    /** ログインしていないときは、S-2〜S-5 がログインの画面に移ることを確かめる。 */
    @Test
    void anonymousMovesToLogin() {
        long id = application(person(true, false), 1, "a");
        for (String path : new String[] {MINE, NEW, PENDING, DETAIL + id, DETAIL + "abc", "/s5-detail.html"}) {
            page.navigate(path);
            assertPath(LOGIN);
            assertThat(page.locator("#login-form")).isVisible();
        }
    }

    /** ログインの状態が消えたあとは、画面を開いても操作をしても、ログインの画面に移ることを確かめる。 */
    @Test
    void expiredSessionMovesToLogin() {
        Person both = person(true, true);
        long id = application(person(true, false), 1, "a");

        for (String path : new String[] {MINE, NEW, PENDING, DETAIL + id}) {
            login(both);
            context.clearCookies();
            page.navigate(path);
            assertPath(LOGIN);
        }
        login(both);
        open(NEW);
        context.clearCookies();
        submitApplication("1", "a");
        assertPath(LOGIN);
        login(both);
        open(DETAIL + id);
        context.clearCookies();
        decide("approve");
        assertPath(LOGIN);
        login(both);
        context.clearCookies();
        page.locator("#logout-form button").click();
        assertPath(LOGIN);
        assertEquals("PENDING", row(id).get("status"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));
    }

    /** 役割が足りない画面は、中身と操作を出さずに、使える画面へのリンクとログアウトを出すことを確かめる。 */
    @Test
    void screenWithoutRoleShowsOnlyLinks() {
        Person approver = person(false, true);
        login(approver);
        for (String path : new String[] {MINE, NEW}) {
            page.navigate(path);
            assertThat(page.locator("#not-allowed p")).hasText("この画面は使えません。");
            assertThat(page.locator("#content")).isHidden();
            assertThat(page.locator("#application-form, #table").locator("visible=true")).hasCount(0);
            assertThat(page.locator("#not-allowed a:visible")).hasText(new String[] {"申請中の申請の一覧へ"});
            assertThat(page.locator("#logout-form")).isVisible();
        }
        logout();
        login(person(true, false));
        page.navigate(PENDING);
        assertThat(page.locator("#not-allowed p")).hasText("この画面は使えません。");
        assertThat(page.locator("#content")).isHidden();
        assertThat(page.locator("#not-allowed a:visible")).hasText(new String[] {"自分の申請の一覧へ"});
        logout();
    }

    /** 自分の申請には承認と却下が出ず、表示の名前が同じ別の人の申請には出ることを確かめる。 */
    @Test
    void ownApplicationHasNoActions() {
        Person both = person("同じ名前", true, true);
        Person same = person("同じ名前", true, false);
        long own = application(both, 1, "自分");
        long others = application(same, 1, "別の人");

        login(both);
        open(DETAIL + own);
        assertThat(page.locator("#detail")).isVisible();
        assertThat(page.locator("#actions")).isHidden();
        assertThat(page.locator("#back-mine")).isVisible();
        assertThat(page.locator("#back-pending")).isHidden();
        open(DETAIL + others);
        assertThat(page.locator("#actions")).isVisible();
        assertThat(page.locator("#back-pending")).isVisible();
    }

    /** 他人の扱い終わった申請、ない番号、数字でない指定は、同じ「ない」になることを確かめる。 */
    @Test
    void hiddenMissingAndUnreadableLookSame() {
        Person approver = person(false, true);
        long done = application(person(true, false), 1, "secret-content");
        handle(done, approver, "APPROVED");
        login(approver);

        String expected = null;
        for (String path : new String[] {DETAIL + done, DETAIL + "999999999", DETAIL + "99999999999999999999",
            DETAIL + "abc", DETAIL + "1e3", DETAIL + "-1", DETAIL, "/s5-detail.html"}) {
            requests.clear();
            open(path);
            assertThat(page.locator("#not-found p")).hasText("指定された申請はありません。");
            assertThat(page.locator("#detail")).isHidden();
            assertThat(page.locator("#actions")).isHidden();
            assertThat(page.locator("#not-found a:visible")).hasText(new String[] {"申請中の申請の一覧に戻る"});
            String shown = page.locator("main").innerText();
            if (expected == null) {
                expected = shown;
            }
            assertEquals(expected, shown, path);
            if (!path.matches(".*id=[0-9]+")) {
                // 数字でない指定では、詳細の API を呼ばない
                assertEquals(0, requests.stream()
                        .filter(request -> Pattern.matches(".*/api/applications/.*", request.url())).count(), path);
            }
        }
    }

    /** ログアウトのあとに「戻る」を使っても、前の中身が見えないことを確かめる。 */
    @Test
    void backAfterLogoutShowsNothing() {
        Person both = person(true, true);
        long id = application(both, 1, "secret-content");
        long others = application(person(true, false), 1, "secret-content");

        for (String path : new String[] {MINE, NEW, PENDING, DETAIL + id, DETAIL + others}) {
            login(both);
            open(path);
            logout();
            page.goBack();
            assertPath(LOGIN);
            assertThat(page.getByText("secret-content")).hasCount(0);
            assertThat(page.getByText(both.displayName())).hasCount(0);
        }
    }
}
