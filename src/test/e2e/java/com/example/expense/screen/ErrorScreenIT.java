/*
 * 役割: エラー、通信の失敗、読み込みの失敗、続けて押したときの画面を確かめる(テスト計画書の T-4)。
 * 存在理由: 画面の操作だけでは起こせない失敗は、ブラウザーの側で要求や応答を差し替えて、表示を確かめるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.microsoft.playwright.Route;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 失敗の画面のテスト。 */
class ErrorScreenIT extends ScreenTestSupport {

    private static final String LOAD_FAILED = "読み込みに失敗しました。読み込み直してください。";

    private static final String UNKNOWN = "通信に失敗したか、応答を読めませんでした。";

    private static final String CHECK_LIST = "できたかどうかを、一覧で確かめてください。";

    private static final String SEND_AGAIN = "送信できませんでした。もう一度操作してください。";

    private static final Pattern DETAIL_API = Pattern.compile(".*/api/applications/[0-9]+$");

    /** 読み込みで起こす失敗(通信の失敗、500、思わない応答)。 */
    private static List<Consumer<Route>> failures() {
        return List.of(
                Route::abort,
                route -> route.fulfill(response(500, "{\"inquiryId\":\"q\"}")),
                route -> route.fulfill(response(200, "<html>")),
                route -> route.fulfill(response(200, "{}")),
                route -> route.fulfill(response(418, "")));
    }

    /** 読み込みの失敗の画面では、読み込みの失敗の文だけが出て、何も送らない。 */
    private void assertLoadFailed(String path) {
        requests.clear();
        page.navigate(path);
        assertThat(page.locator("#load-error")).hasText(LOAD_FAILED);
        assertThat(page.locator("#content, #user-info, #nav, #logout-form, #not-allowed, #login-form")
                .locator("visible=true")).hasCount(0);
        assertThat(page.locator("header a:visible")).hasCount(0);
        assertThat(page.locator("input, textarea, button").locator("visible=true")).hasCount(0);
        assertEquals(List.of(), postedUrls(), path);
    }

    /** 開いたときの API の、どれが失敗しても、中身と操作を出さないことを確かめる。 */
    @Test
    void loadFailureShowsOnlySentence() {
        Person both = person(true, true);
        long id = application(person(true, false), 1, "a");
        login(both);
        List<String[]> cases = new ArrayList<>();
        for (String path : new String[] {LOGIN, MINE, NEW, PENDING, DETAIL + id}) {
            cases.add(new String[] {"**/api/csrf-token", path});
        }
        for (String path : new String[] {MINE, NEW, PENDING, DETAIL + id}) {
            cases.add(new String[] {"**/api/me", path});
        }
        cases.add(new String[] {"**/api/applications/mine", MINE});
        cases.add(new String[] {"**/api/applications/mine", DETAIL + id});
        cases.add(new String[] {"**/api/applications/pending", PENDING});

        for (Consumer<Route> failure : failures()) {
            for (String[] target : cases) {
                page.route(target[0], failure);
                assertLoadFailed(target[1]);
                page.unroute(target[0]);
            }
            page.route(DETAIL_API, failure);
            assertLoadFailed(DETAIL + id);
            page.unroute(DETAIL_API);
        }
    }

    /** その場所への要求を止めて、答えないでおく。止めた要求は、返した一覧に順に入る。 */
    private List<Route> hold(String glob) {
        List<Route> held = new ArrayList<>();
        page.route(glob, held::add);
        return held;
    }

    /** 止めた要求のうち、URL の終わりが合うもの。 */
    private static Route heldFor(List<Route> held, String pathEnd) {
        return held.stream().filter(route -> route.request().url().endsWith(pathEnd)).findFirst().orElseThrow();
    }

    /** 一緒に始める読み込みが、すべての応答を待たずに送られることを、応答を止めて確かめる(S-2、S-3、S-4)。 */
    @Test
    void openingRequestsAreSentTogether() {
        login(person(true, true));
        String[][] cases = {
            {MINE, "/api/csrf-token", "/api/me", "/api/applications/mine"},
            {NEW, "/api/csrf-token", "/api/me"},
            {PENDING, "/api/csrf-token", "/api/me", "/api/applications/pending"}};

        for (String[] target : cases) {
            List<Route> held = hold("**/api/**");
            page.navigate(target[0]);
            page.waitForCondition(() -> held.size() == target.length - 1);
            for (int i = 1; i < target.length; i++) {
                heldFor(held, target[i]);
            }
            assertThat(page.locator("#content")).isHidden();
            assertThat(page.locator("#user-info, #nav, #logout-form").locator("visible=true")).hasCount(0);
            page.unroute("**/api/**");
            held.forEach(Route::resume);
            assertThat(page.locator("#content")).isVisible();
        }
    }

    /** S-5 の自分の一覧は、自分の情報の応答のあとに送られ、合言葉と詳細の応答は待たないことを確かめる。 */
    @Test
    void ownListStartsAfterRolesAreKnown() {
        long id = application(person(true, false), 1, "a");
        login(person(true, true));
        List<Route> held = hold("**/api/**");

        page.navigate(DETAIL + id);
        page.waitForCondition(() -> held.size() == 3);
        // 送られないことは待つ条件にできないので、少し待ってから数える
        page.waitForTimeout(500);
        assertEquals(3, held.size());
        heldFor(held, "/api/csrf-token");
        heldFor(held, "/api/applications/" + id);

        heldFor(held, "/api/me").resume();
        page.waitForCondition(() -> held.size() == 4);
        heldFor(held, "/api/applications/mine");
        assertThat(page.locator("#content")).isHidden();
        page.unroute("**/api/**");
        held.stream().filter(route -> !route.request().url().endsWith("/api/me")).forEach(Route::resume);
        assertThat(page.locator("#content")).isVisible();
        assertThat(page.locator("#detail")).isVisible();
    }

    /** S-5 を承認者だけの人が開いたときは、自分の一覧を呼ばないことを確かめる。 */
    @Test
    void approverOnlyNeverAsksOwnList() {
        long id = application(person(true, false), 1, "a");
        login(person(false, true));
        requests.clear();

        open(DETAIL + id);

        assertEquals(0, requests.stream().filter(r -> r.url().endsWith("/api/applications/mine")).count());
        assertEquals(1, requests.stream().filter(r -> r.url().endsWith("/api/applications/" + id)).count());
    }

    /** ログインの状態がないときは、一覧や詳細の応答を待たずに、ログインの画面に移ることを確かめる。 */
    @Test
    void anonymousMovesWithoutWaitingForContent() {
        long id = application(person(true, false), 1, "a");
        for (String path : new String[] {MINE, PENDING, DETAIL + id}) {
            List<Route> held = hold("**/api/applications/**");
            page.navigate(path);
            assertPath(LOGIN);
            assertThat(page.locator("#login-form")).isVisible();
            page.waitForCondition(() -> !held.isEmpty());
            page.unroute("**/api/applications/**");
        }
    }

    /** 役割が足りないときは、一覧の応答を待たずに表示し、あとで応答が届いても変わらないことを確かめる。 */
    @Test
    void missingRoleShowsWithoutWaitingForContent() {
        String[][] cases = {{MINE, "**/api/applications/mine"}, {PENDING, "**/api/applications/pending"}};
        for (String[] target : cases) {
            login(person(target[0].equals(PENDING), target[0].equals(MINE)));
            List<Route> held = hold(target[1]);
            page.navigate(target[0]);
            assertThat(page.locator("#not-allowed p")).hasText("この画面は使えません。");
            page.waitForCondition(() -> !held.isEmpty());
            page.unroute(target[1]);
            page.waitForResponse(target[1], () -> held.get(0).resume());
            assertThat(page.locator("#not-allowed p")).isVisible();
            assertThat(page.locator("#content, #load-error").locator("visible=true")).hasCount(0);
            logout();
        }
    }

    /** 失敗と決まったら、残りの応答を待たずに、読み込みの失敗を出すことを確かめる。 */
    @Test
    void decidedFailureDoesNotWaitForTheRest() {
        long id = application(person(true, false), 1, "a");
        login(person(true, true));
        String mine = "**/api/applications/mine";
        String[][] cases = {
            {"**/api/csrf-token", "**/api/me", MINE},
            {"**/api/me", mine, MINE},
            {"**/api/applications/" + id, mine, DETAIL + id}};

        for (String[] target : cases) {
            page.route(target[0], route -> route.fulfill(response(500, "{\"inquiryId\":\"q\"}")));
            hold(target[1]);
            assertLoadFailed(target[2]);
            page.unroute(target[0]);
            page.unroute(target[1]);
        }
    }

    /** 合言葉の失敗は、自分の情報がログインしていないという応答でも、先に扱うことを確かめる。 */
    @Test
    void tokenFailureIsCheckedBeforeUser() {
        login(person(true, false));
        page.route("**/api/me", route -> route.fulfill(response(401, "{\"code\":\"E-2\",\"message\":\"m\"}")));
        page.route("**/api/csrf-token", Route::abort);

        assertLoadFailed(MINE);
        assertPath(MINE);
    }

    /** S-5 の失敗は、自分の一覧が先に失敗しても、詳細の結果を先に扱うことを確かめる。 */
    @Test
    void detailFailureIsCheckedBeforeOwnList() {
        long id = application(person(true, false), 1, "a");
        login(person(true, true));
        String mine = "**/api/applications/mine";
        String detail = "**/api/applications/" + id;
        List<Route> heldDetail = hold(detail);
        page.route(mine, route -> route.fulfill(response(500, "{\"inquiryId\":\"q\"}")));

        page.waitForResponse(mine, () -> page.navigate(DETAIL + id));
        page.waitForCondition(() -> !heldDetail.isEmpty());
        // 出ないことは待つ条件にできないので、少し待ってから確かめる
        page.waitForTimeout(500);
        assertThat(page.locator("#load-error")).isHidden();
        heldDetail.get(0).fulfill(response(401, "{\"code\":\"E-2\",\"message\":\"m\"}"));

        assertPath(LOGIN);
    }

    /** 申請がないという応答でも、申請者の役割がある人では、自分の一覧の結果を見てから「ない」を出すことを確かめる。 */
    @Test
    void notFoundWaitsForOwnList() {
        login(person(true, true));
        String mine = "**/api/applications/mine";
        List<Route> held = hold(mine);

        page.waitForResponse("**/api/applications/999999999", () -> page.navigate(DETAIL + "999999999"));
        page.waitForCondition(() -> !held.isEmpty());
        // 出ないことは待つ条件にできないので、少し待ってから確かめる
        page.waitForTimeout(500);
        assertThat(page.locator("#not-found")).isHidden();
        assertThat(page.locator("#content")).isHidden();
        page.unroute(mine);
        held.get(0).resume();

        assertThat(page.locator("#not-found p")).hasText("指定された申請はありません。");
    }

    /** ログインの失敗(E-8、E-7)の表示と、打ち込んだ値が残ることを確かめる。 */
    @Test
    void loginShowsFailures() {
        Person applicant = person(true, false);
        page.navigate(LOGIN);

        fillLogin(applicant.name(), "wrong");
        assertThat(page.locator("#message")).hasText("ログインできません。");
        fillLogin("no-such-person", "wrong");
        assertThat(page.locator("#message")).hasText("ログインできません。");
        fillLogin("", "");
        assertThat(page.locator("#loginName-error")).hasText("ログインの名前を、100文字までで入力してください。");
        assertThat(page.locator("#password-error")).hasText("パスワードを、128文字までで入力してください。");
        assertThat(page.locator("#message")).isHidden();
        fillLogin(applicant.name(), "p".repeat(129));
        assertThat(page.locator("#password-error")).isVisible();
        assertThat(page.locator("#loginName-error")).isHidden();
        assertThat(page.locator("#loginName")).hasValue(applicant.name());
        assertPath(LOGIN);
    }

    /** ログインの E-1 は、状態を確かめずに合言葉を受け取り直して、もう一度ログインできることを確かめる。 */
    @Test
    void forgedLoginFetchesTokenAgain() {
        Person applicant = person(true, false);
        page.navigate(LOGIN);
        assertThat(page.locator("#login-form")).isVisible();
        breakTokenOnce("**/api/login");
        requests.clear();

        fillLogin(applicant.name(), applicant.password());
        assertThat(page.locator("#message")).hasText("もう一度ログインしてください。");
        assertEquals(1, requests.stream().filter(r -> r.url().endsWith("/api/csrf-token")).count());
        assertEquals(0, requests.stream().filter(r -> r.url().endsWith("/api/me")).count());

        page.locator("#login-form button").click();
        assertPath(MINE);
    }

    /** ログインの 500、通信の失敗、思わない応答の表示を確かめる。 */
    @Test
    void loginShowsServerAndNetworkFailures() {
        page.navigate(LOGIN);
        page.route("**/api/login", route -> route.fulfill(response(500, "{\"inquiryId\":\"q-1\"}")));
        fillLogin("a", "b");
        assertThat(page.locator("#message")).hasText("エラーが起きました。問い合わせ番号: q-1");
        page.unroute("**/api/login");
        page.route("**/api/login", Route::abort);
        fillLogin("a", "b");
        assertThat(page.locator("#message")).hasText(UNKNOWN);
        page.unroute("**/api/login");
        page.route("**/api/login", route -> route.fulfill(response(200, "x")));
        fillLogin("a", "b");
        assertThat(page.locator("#message")).hasText(UNKNOWN);
        assertPath(LOGIN);
    }

    /** 送信の E-1 は、ログインが残っていれば合言葉を受け取り直し、自動で送り直さないことを確かめる。 */
    @Test
    void forgedSendAsksToOperateAgain() {
        Person both = person(true, true);
        long id = application(person(true, false), 1, "a");
        login(both);

        open(NEW);
        breakTokenOnce("**/api/applications");
        requests.clear();
        submitApplication("5", "b");
        assertThat(page.locator("#message")).hasText(SEND_AGAIN);
        assertHeader(BOTH_LINKS);
        assertEquals(1, posts("/api/applications"));
        page.locator("#application-form button").click();
        assertPath(MINE);

        for (String action : new String[] {"approve", "reject"}) {
            long target = application(person(true, false), 1, "c");
            open(DETAIL + target);
            breakTokenOnce("**/" + action);
            decide(action);
            assertThat(page.locator("#message")).hasText(SEND_AGAIN);
            assertHeader(BOTH_LINKS);
            assertEquals("PENDING", row(target).get("status"));
            decide(action);
            assertPath(PENDING);
        }

        open(DETAIL + id);
        breakTokenOnce("**/api/logout");
        page.locator("#logout-form button").click();
        assertThat(page.locator("#message")).hasText(SEND_AGAIN);
        assertHeader(BOTH_LINKS);
        logout();
    }

    /** 申請の失敗の表示(E-2、E-3、500、通信の失敗、思わない応答)を確かめる。 */
    @Test
    void applyShowsFailures() {
        login(person(true, false));
        open(NEW);
        String[][] cases = {
            {"403", "{\"code\":\"E-3\",\"message\":\"その操作はできません。\"}", "その操作はできません。"},
            {"500", "{\"inquiryId\":\"q-2\"}", "エラーが起きました。問い合わせ番号: q-2"},
            {"201", "x", UNKNOWN + CHECK_LIST},
            {"418", "", UNKNOWN + CHECK_LIST}};
        for (String[] target : cases) {
            page.route("**/api/applications",
                    route -> route.fulfill(response(Integer.parseInt(target[0]), target[1])));
            submitApplication("5", "b");
            assertThat(page.locator("#message")).hasText(target[2]);
            assertHeader(APPLICANT_LINKS);
            assertThat(page.locator("#content-field")).hasValue("b");
            assertThat(page.locator("#application-form button")).isEnabled();
            page.unroute("**/api/applications");
        }
        page.route("**/api/applications", Route::abort);
        submitApplication("5", "b");
        assertThat(page.locator("#message")).hasText(UNKNOWN + CHECK_LIST);
        assertHeader(APPLICANT_LINKS);
        page.unroute("**/api/applications");
        page.route("**/api/applications",
                route -> route.fulfill(response(401, "{\"code\":\"E-2\",\"message\":\"m\"}")));
        submitApplication("5", "b");
        assertPath(LOGIN);
    }

    /** 承認と却下の失敗の表示(E-3、E-5、E-6、500、通信の失敗)を確かめる。 */
    @Test
    void decisionShowsFailures() {
        long id = application(person(true, false), 1, "a");
        login(person(false, true));
        for (String action : new String[] {"approve", "reject"}) {
            String glob = "**/" + action;
            open(DETAIL + id);
            page.route(glob, Route::abort);
            decide(action);
            assertThat(page.locator("#message")).hasText(UNKNOWN + CHECK_LIST);
            assertHeader(APPROVER_LINKS);
            page.unroute(glob);
            page.route(glob, route -> route.fulfill(response(500, "{\"inquiryId\":\"q-3\"}")));
            decide(action);
            assertThat(page.locator("#message")).hasText("エラーが起きました。問い合わせ番号: q-3");
            assertHeader(APPROVER_LINKS);
            page.unroute(glob);
            page.route(glob, route -> route.fulfill(response(403,
                    "{\"code\":\"E-3\",\"message\":\"その操作はできません。\"}")));
            decide(action);
            assertThat(page.locator("#message")).hasText("その操作はできません。");
            assertThat(page.locator("#actions")).isVisible();
            assertHeader(APPROVER_LINKS);
            page.unroute(glob);
            for (String[] refused : new String[][] {
                {"409", "E-5", "この申請は申請中ではありません。"},
                {"403", "E-6", "自分の申請は承認も却下もできません。"}}) {
                open(DETAIL + id);
                page.route(glob, route -> route.fulfill(response(Integer.parseInt(refused[0]),
                        "{\"code\":\"" + refused[1] + "\",\"message\":\"" + refused[2] + "\"}")));
                decide(action);
                assertThat(page.locator("#message")).hasText(refused[2]);
                assertThat(page.locator("#actions")).isHidden();
                assertHeader(APPROVER_LINKS);
                page.unroute(glob);
            }
        }
    }

    /** 開いている間に別の人が扱った申請を承認すると「ない」になり、中身と操作が消えることを確かめる。 */
    @Test
    void handledWhileOpenBecomesNotFound() {
        long id = application(person(true, false), 1, "secret-content");
        Person first = person(false, true);
        login(person(false, true));
        open(DETAIL + id);
        handle(id, first, "REJECTED");

        decide("approve");

        assertThat(page.locator("#not-found p")).hasText("指定された申請はありません。");
        assertThat(page.locator("#detail")).isHidden();
        assertThat(page.locator("#actions")).isHidden();
        assertThat(page.locator("#not-found a:visible")).hasText(new String[] {"申請中の申請の一覧に戻る"});
        assertHeader(APPROVER_LINKS);
        assertEquals(first.id(), row(id).get("handled_by"));
    }

    /** ログアウトに失敗したときは、画面に残り、ログアウトできたように見せないことを確かめる。 */
    @Test
    void failedLogoutStays() {
        login(person(true, false));
        for (Consumer<Route> failure : failures()) {
            page.route("**/api/logout", failure);
            page.locator("#logout-form button").click();
            assertThat(page.locator("#message")).isVisible();
            assertThat(page.locator("#logout-form button")).isEnabled();
            assertHeader(APPLICANT_LINKS);
            assertPath(MINE);
            page.unroute("**/api/logout");
        }
        logout();
    }

    /** 送信している間はボタンが押せず、続けて押しても要求が1回になることを確かめる。 */
    @Test
    void secondPressSendsNothing() {
        Person both = person(true, true);
        long id = application(person(true, false), 1, "a");
        login(both);

        open(NEW);
        page.locator("#amount").fill("5");
        page.locator("#content-field").fill("b");
        assertSentOnce("**/api/applications", "/api/applications", "#application-form",
                () -> page.locator("#application-form button").dblclick());
        assertPath(MINE);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));

        open(DETAIL + id);
        assertSentOnce("**/approve", "/approve", "#approve-form", () -> {
            page.locator("#approve-form button").click();
            // 1回目で表示が閉じるので、続けて押すのは、ボタンの出来事を2回起こして確かめる
            page.locator("#confirm-ok").evaluate("button => { button.click(); button.click(); }");
        });
        assertPath(PENDING);

        assertSentOnce("**/api/logout", "/api/logout", "#logout-form",
                () -> page.locator("#logout-form button").dblclick());
        assertPath(LOGIN);

        page.locator("#loginName").fill(both.name());
        page.locator("#password").fill(both.password());
        assertSentOnce("**/api/login", "/api/login", "#login-form",
                () -> page.locator("#login-form button").dblclick());
        assertPath(MINE);
    }

    /** 要求を止めておいて押し、ボタンが押せないことと、要求が1回だけであることを確かめてから通す。 */
    private void assertSentOnce(String glob, String pathEnd, String form, Runnable press) {
        List<Route> held = new ArrayList<>();
        page.route(glob, held::add);
        requests.clear();
        press.run();
        page.waitForCondition(() -> !held.isEmpty());
        assertThat(page.locator(form + " button")).isDisabled();
        // ボタンを通さずに、もう一度送信の出来事を起こしても、送らない
        page.evaluate("selector => document.querySelector(selector).requestSubmit()", form);
        assertEquals(1, posts(pathEnd));
        assertEquals(1, held.size());
        page.unroute(glob);
        held.get(0).resume();
    }

    /** 上限を超える入力を送ると(本物のサーバーの応答)、E-9 の文が出て、打ち込んだ値が残ることを確かめる。 */
    @Test
    void oversizedInputShowsSentenceAndKeepsValues() {
        String tooLong = "a".repeat(6000);
        String sentence = "入力が長すぎます。短くして、もう一度送ってください。";
        Person applicant = person(true, false);
        page.navigate(LOGIN);

        fillLogin(applicant.name(), tooLong);
        assertThat(page.locator("#message")).hasText(sentence);
        assertThat(page.locator("#loginName")).hasValue(applicant.name());
        assertThat(page.locator("#password")).hasValue(tooLong);
        assertThat(page.locator("#login-form button")).isEnabled();

        login(applicant);
        open(NEW);
        submitApplication("5", tooLong);
        assertThat(page.locator("#message")).hasText(sentence);
        assertHeader(APPLICANT_LINKS);
        assertThat(page.locator("#amount")).hasValue("5");
        assertThat(page.locator("#content-field")).hasValue(tooLong);
        assertThat(page.locator("#application-form button")).isEnabled();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));
    }
}
