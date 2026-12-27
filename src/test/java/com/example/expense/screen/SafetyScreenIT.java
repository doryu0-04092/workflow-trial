/*
 * 役割: 画面の守り(文字のままの表示、合言葉と入力の値の扱い、結果の受け渡し、プログラムが動かないとき)を
 * 確かめる(テスト計画書の T-4)。
 * 存在理由: 打ち込まれた文字がプログラムにならず、秘密の値が URL や保存場所に残らないことを確かめるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.Route;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 守りの画面のテスト。 */
class SafetyScreenIT extends ScreenTestSupport {

    private static final String SCRIPT = "<script>alert(1)</script><img src=x onerror=alert(2)>";

    /** 打ち込んだ内容が、一覧、詳細、確かめの表示で文字のまま出て、要素にならないことを確かめる。 */
    @Test
    void contentIsShownAsText() {
        Person applicant = person(true, false);
        login(applicant);
        open(NEW);
        submitApplication("1", SCRIPT);
        assertPath(MINE);
        assertThat(page.locator("#rows td[data-field=content]")).hasText(SCRIPT);
        assertThat(page.locator("#rows script, #rows img")).hasCount(0);
        page.locator("#rows a").click();
        assertThat(page.locator("#detail td[data-field=content]")).hasText(SCRIPT);
        logout();

        login(person(false, true));
        assertThat(page.locator("#rows td[data-field=content]")).hasText(SCRIPT);
        page.locator("#rows a").click();
        assertThat(page.locator("#detail td[data-field=content]")).hasText(SCRIPT);
        page.locator("#approve-form button").click();
        assertThat(page.locator("#confirm-content")).hasText(SCRIPT);
        assertThat(page.locator("main script, main img, dialog script, dialog img")).hasCount(0);
    }

    /** 表示の名前の記号が、どの表示でも文字のままになることを確かめる。 */
    @Test
    void displayNameIsShownAsText() {
        Person applicant = person("<b>x</b>/>", true, false);
        Person approver = person("<i>y</i>/>", false, true);
        long id = application(applicant, 1, "a");

        login(approver);
        assertThat(page.locator("#displayName")).hasText("<i>y</i>/>");
        assertThat(page.locator("#rows td[data-field=applicantName]")).hasText("<b>x</b>/>");
        open(DETAIL + id);
        assertThat(page.locator("#detail td[data-field=applicantName]")).hasText("<b>x</b>/>");
        page.locator("#approve-form button").click();
        assertThat(page.locator("#confirm-applicant")).hasText("<b>x</b>/>");
        assertThat(page.locator("header b, header i, main b, main i, dialog b, dialog i")).hasCount(0);
        page.locator("#confirm-ok").click();
        assertPath(PENDING);
        logout();

        login(applicant);
        assertThat(page.locator("#displayName")).hasText("<b>x</b>/>");
        assertThat(page.locator("#rows td[data-field=handledByName]")).hasText("<i>y</i>/>");
        page.locator("#rows a").click();
        assertThat(page.locator("#detail td[data-field=handledByName]")).hasText("<i>y</i>/>");
        assertThat(page.locator("header b, header i, main b, main i")).hasCount(0);
    }

    /** POST は合言葉をヘッダーに付け、合言葉と入力の値が URL にも保存場所にも出ないことを確かめる。 */
    @Test
    void secretsStayOutOfUrlAndStorage() {
        Person both = person(true, true);
        long id = application(person(true, false), 1, "a");
        login(both);
        open(NEW);
        Response tokenResponse = page.waitForResponse("**/api/csrf-token", () -> page.reload());
        String token = com.jayway.jsonpath.JsonPath.read(tokenResponse.text(), "$.token");
        assertThat(page.locator("#content")).isVisible();
        Request applied = page.waitForRequest("**/api/applications", () -> submitApplication("1", "secretcontent"));
        assertEquals(token, applied.headers().get("x-csrf-token"));
        assertPath(MINE);
        assertFalse(storage().contains("secretcontent"));
        assertFalse(storage().contains(both.displayName()));
        open(DETAIL + id);
        decide("approve");
        assertPath(PENDING);
        assertFalse(storage().contains(token));
        logout();

        for (Request request : requests) {
            for (String secret : List.of(token, "secretcontent", both.password(), both.name())) {
                assertFalse(request.url().contains(secret), request.url());
            }
            if (request.method().equals("POST")) {
                String sent = request.headers().get("x-csrf-token");
                assertTrue(sent != null && !sent.isEmpty(), request.url());
            }
        }
        assertEquals("[][]", storage());
    }

    /** 結果の表示に使う印と番号が URL に入らず、表示したあとは残らないことを確かめる。 */
    @Test
    void flashIsShownOnceAndRemoved() {
        Person applicant = person(true, false);
        login(applicant);
        open(NEW);
        submitApplication("1", "a");
        assertPath(MINE);
        assertThat(page.locator("#notice")).isVisible();
        assertEquals("[][]", storage());
        page.reload();
        assertThat(page.locator("#content")).isVisible();
        assertThat(page.locator("#notice")).isHidden();
        logout();

        login(person(false, true));
        for (String action : new String[] {"approve", "reject"}) {
            long id = application(applicant, 1, "a");
            open(DETAIL + id);
            decide(action);
            assertPath(PENDING);
            assertThat(page.locator("#notice")).isVisible();
            assertEquals("[][]", storage());
        }
    }

    /** 移った先の読み込みが失敗しても、ログインの画面に移っても、印が残らないことを確かめる。 */
    @Test
    void flashDoesNotSurviveFailedLoad() {
        Person applicant = person(true, false);
        login(applicant);

        open(NEW);
        page.route("**/api/applications/mine", Route::abort);
        submitApplication("1", "a");
        assertThat(page.locator("#load-error")).isVisible();
        assertEquals("[][]", storage());
        page.unroute("**/api/applications/mine");
        open(MINE);
        assertThat(page.locator("#notice")).isHidden();

        open(NEW);
        page.route("**/api/me", route -> route.fulfill(response(401, "{\"code\":\"E-2\",\"message\":\"m\"}")));
        // 申請の画面はもう開いているので、差し替えは移った先の画面にだけ当たる
        submitApplication("1", "a");
        assertPath(LOGIN);
        assertEquals("[][]", storage());
        page.unroute("**/api/me");
        login(person(true, false));
        assertThat(page.locator("#notice")).isHidden();
    }

    /** 保存場所に書けないときは、結果を出さずに移り先へ移ることを確かめる。 */
    @Test
    void storageFailureKeepsMoving() {
        context.addInitScript("Storage.prototype.setItem = () => { throw new Error('full'); };");
        login(person(true, false));
        open(NEW);

        submitApplication("1", "a");

        assertPath(MINE);
        assertThat(page.locator("#content")).isVisible();
        assertThat(page.locator("#rows tr")).hasCount(1);
        assertThat(page.locator("#notice")).isHidden();
    }

    /** 保存場所が使えないときも、画面が開くことを確かめる。 */
    @Test
    void unusableStorageKeepsScreensWorking() {
        context.addInitScript(
                "Object.defineProperty(window, 'sessionStorage', { get() { throw new Error('denied'); } });");
        login(person(true, false));
        open(NEW);

        submitApplication("1", "a");

        assertPath(MINE);
        assertThat(page.locator("#rows tr")).hasCount(1);
        assertThat(page.locator("#notice")).isHidden();
        logout();
    }

    /** 決まった形でない印は、結果の文を出さずに消すことを確かめる。 */
    @Test
    void unknownFlashIsIgnored() {
        login(person(true, true));
        for (String value : new String[] {"applied:abc", "applied:", "deleted:1", "constructor:1", "applied:1:2",
            "applied:1<b>", " applied:1", "applied:-1", "{}", ""}) {
            for (String path : new String[] {MINE, PENDING}) {
                page.evaluate("value => sessionStorage.setItem('expense.flash', value)", value);
                open(path);
                assertThat(page.locator("#notice")).isHidden();
                assertEquals("[][]", storage(), value);
            }
        }
        page.evaluate("() => sessionStorage.setItem('expense.flash', 'applied:1')");
        page.navigate(LOGIN);
        assertThat(page.locator("#login-form")).isVisible();
        assertEquals("[][]", storage());
    }

    /** プログラムを止めたブラウザーでは、その旨を出し、入力の欄と送信のボタンを出さないことを確かめる。 */
    @Test
    void nothingCanBeSentWithoutScript() {
        context.close();
        context = newContext(new Browser.NewContextOptions().setJavaScriptEnabled(false));
        page = newPage(context);

        for (String path : new String[] {"/", LOGIN, MINE, NEW, PENDING, DETAIL + "1"}) {
            page.navigate(path);
            // Playwright の getByText は noscript 要素の中を数えないので、要素を指定して調べる
            assertThat(page.locator("noscript p")).isVisible();
            assertThat(page.locator("noscript p")).hasText("この画面を使うには、JavaScript を有効にしてください。");
            assertNoControls();
        }
    }

    /** プログラムの読み込みに失敗したときは、入力の欄と送信のボタンを出さないことを確かめる。 */
    @Test
    void nothingCanBeSentWhenScriptFailsToLoad() {
        for (String blocked : new String[] {"**/js/*.js", "**/js/common.js", "**/js/login.js"}) {
            page.route(blocked, Route::abort);
            page.navigate(LOGIN);
            assertNoControls();
            page.unroute(blocked);
        }
        login(person(true, false));
        for (String blocked : new String[] {"**/js/*.js", "**/js/common.js", "**/js/new-application.js"}) {
            page.route(blocked, Route::abort);
            page.navigate(NEW);
            assertNoControls();
            page.unroute(blocked);
        }
        // 共通のプログラムがないと、画面ごとのプログラムは例外で止まる。このテストでは、起きて当たり前である
        page.waitForLoadState();
        problems.clear();
    }

    private void assertNoControls() {
        assertThat(page.locator("input, textarea, button").locator("visible=true")).hasCount(0);
    }

    /** ブラウザーが /favicon.ico を求めず、守りの指定の違反が出ないことを確かめる(違反は土台が見る)。 */
    @Test
    void faviconIcoIsNotRequested() {
        login(person(true, true));
        for (String path : new String[] {NEW, PENDING, MINE}) {
            open(path);
        }

        assertEquals(0, requests.stream().filter(r -> r.url().endsWith("/favicon.ico")).count());
    }
}
