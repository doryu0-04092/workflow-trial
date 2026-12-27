/*
 * 役割: 画面の自動テスト(テスト計画書の T-4)の共通の準備と手順。アプリを起こし、本物の PostgreSQL を使い、
 * ブラウザー(Chromium)を Playwright で動かす。
 * 存在理由: ブラウザーの起動、データの用意、画面の操作の手順を、テストの間で揃えるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.expense.config.PasswordHashing;
import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Route;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 画面の自動テストの土台。 */
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("e2e")
abstract class ScreenTestSupport {

    static final String LOGIN = "/index.html";

    static final String MINE = "/s2-my-applications.html";

    static final String NEW = "/s3-new-application.html";

    static final String PENDING = "/s4-pending.html";

    static final String DETAIL = "/s5-detail.html?id=";

    /* 上部のリンクの文字と並び(役割ごと) */
    static final String[] APPLICANT_LINKS = {"ホーム", "自分の申請の一覧"};

    static final String[] APPROVER_LINKS = {"ホーム", "申請中の申請の一覧"};

    static final String[] BOTH_LINKS = {"ホーム", "自分の申請の一覧", "申請中の申請の一覧"};

    private static Playwright playwright;

    private static Browser browser;

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    BrowserContext context;

    Page page;

    /** 送られた要求(順)。 */
    final List<Request> requests = new CopyOnWriteArrayList<>();

    /** 画面のプログラムの例外、守りの指定の違反、ブラウザーの確認の表示。あってはならない。 */
    final List<String> problems = new CopyOnWriteArrayList<>();

    /** テストで使う人。 */
    record Person(long id, String name, String password, String displayName) {
    }

    /** ブラウザーを起こす。本体は先に取得しておき、ここでは取りに行かない。 */
    @BeforeAll
    static void launchBrowser() {
        playwright = Playwright.create(
                new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
        browser = playwright.chromium().launch();
    }

    @AfterAll
    static void closeBrowser() {
        playwright.close();
    }

    /** ほかのテストの申請を片付けて、新しいブラウザーの状態を作る。 */
    @BeforeEach
    void openContext() {
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM applications");
        context = newContext(new Browser.NewContextOptions());
        page = newPage(context);
    }

    @AfterEach
    void closeContext() {
        context.close();
        assertEquals(List.of(), problems);
    }

    /** このアプリを起点にした、ブラウザーの新しい状態。 */
    BrowserContext newContext(Browser.NewContextOptions options) {
        return browser.newContext(options.setBaseURL("http://localhost:" + port));
    }

    /** 要求と問題を記録するタブ。 */
    Page newPage(BrowserContext owner) {
        Page created = owner.newPage();
        created.onRequest(requests::add);
        created.onPageError(error -> problems.add(error));
        created.onConsoleMessage(message -> {
            if (message.text().contains("Content Security Policy")) {
                problems.add(message.text());
            }
        });
        created.onDialog(dialog -> {
            problems.add("dialog: " + dialog.message());
            dialog.dismiss();
        });
        return created;
    }

    /** 役割を指定した人を、表示の名前を指定して作る。 */
    Person person(String displayName, boolean applicant, boolean approver) {
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(new UserAccount(null, name, displayName, name + "@example.com",
                PasswordHashing.argon2().encode(password), applicant, approver, 0, null));
        return new Person(users.findByLoginName(name).orElseThrow().id(), name, password, displayName);
    }

    Person person(boolean applicant, boolean approver) {
        return person("人 " + TestUsers.uniqueName(), applicant, approver);
    }

    /** 申請中の申請を、データベースに入れて番号を返す。 */
    long application(Person applicant, int amount, String content) {
        return jdbc.queryForObject("INSERT INTO applications (applicant_id, amount, content, status)"
                + " VALUES (?, ?, ?, 'PENDING') RETURNING id", Long.class, applicant.id(), amount, content);
    }

    /** 申請を、扱い終わった状態にする。 */
    void handle(long id, Person approver, String status) {
        jdbc.update("UPDATE applications SET status = ?, handled_by = ?,"
                + " handled_at = TIMESTAMP WITH TIME ZONE '2030-01-02 03:04:05+00' WHERE id = ?",
                status, approver.id(), id);
    }

    Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", id);
    }

    /** ログインの画面でログインし、役割に応じた画面に移るまで待つ。 */
    void login(Person who) {
        page.navigate(LOGIN);
        fillLogin(who.name(), who.password());
        page.waitForURL(url -> url.endsWith(MINE) || url.endsWith(PENDING));
        assertThat(page.locator("#content")).isVisible();
    }

    void fillLogin(String name, String password) {
        page.locator("#loginName").fill(name);
        page.locator("#password").fill(password);
        page.locator("#login-form button").click();
    }

    /** 画面を開いて、中身が出るまで待つ。 */
    void open(String path) {
        page.navigate(path);
        assertThat(page.locator("#content")).isVisible();
    }

    void logout() {
        page.locator("#logout-form button").click();
        assertThat(page).hasURL("http://localhost:" + port + LOGIN);
        assertThat(page.locator("#login-form")).isVisible();
    }

    /** 上部の見えるリンクの文字と順が指定のとおりで、ログアウトのボタンがあることを確かめる。 */
    void assertHeader(String[] links) {
        assertThat(page.locator("header a:visible")).hasText(links);
        assertThat(page.locator("#logout-form button")).isVisible();
        assertThat(page.locator("#logout-form button")).hasText("ログアウト");
    }

    /** 上部の「ホーム」の行き先が指定の画面で、押すとそこに移ることを確かめる。 */
    void goHome(String home) {
        assertThat(page.locator("#nav-home")).hasAttribute("href", home);
        // 今いる画面がホームのときは URL が変わらないので、印が消えることで読み込み直しを確かめる
        page.evaluate("() => { window.beforeHome = true; }");
        page.locator("#nav").getByText("ホーム").click();
        page.waitForFunction("() => window.beforeHome === undefined");
        assertPath(home);
        assertThat(page.locator("#content")).isVisible();
    }

    /** 申請の画面で、欄を埋めて送る。 */
    void submitApplication(String amount, String content) {
        page.locator("#amount").fill(amount);
        page.locator("#content-field").fill(content);
        page.locator("#application-form button").click();
    }

    /** 承認か却下を選び、確かめの表示で決める。action は approve か reject。 */
    void decide(String action) {
        page.locator("#" + action + "-form button").click();
        page.locator("#confirm-ok").click();
    }

    /** 画面の URL が、このアプリのその場所になるまで待つ。 */
    void assertPath(String path) {
        assertThat(page).hasURL("http://localhost:" + port + path);
    }

    /** 一覧の番号の並び。 */
    List<String> listedIds() {
        return page.locator("#rows td[data-field=id]").allTextContents();
    }

    /** その場所への POST の数。 */
    long posts(String pathEnd) {
        return requests.stream()
                .filter(request -> request.method().equals("POST") && request.url().endsWith(pathEnd)).count();
    }

    /** 送られた POST の URL の一覧。 */
    List<String> postedUrls() {
        List<String> urls = new ArrayList<>();
        requests.stream().filter(request -> request.method().equals("POST"))
                .forEach(request -> urls.add(request.url()));
        return urls;
    }

    /** API の応答を、ブラウザーの側で差し替える内容。 */
    static Route.FulfillOptions response(int status, String body) {
        return new Route.FulfillOptions().setStatus(status).setContentType("application/json").setBody(body);
    }

    /** 次の1回の要求の合言葉を、違う値にする(サーバーが E-1 を返す)。 */
    void breakTokenOnce(String urlGlob) {
        page.route(urlGlob, route -> {
            Map<String, String> headers = new java.util.HashMap<>(route.request().headers());
            headers.put("x-csrf-token", "wrong");
            route.resume(new Route.ResumeOptions().setHeaders(headers));
        }, new Page.RouteOptions().setTimes(1));
    }

    /** 保存場所(sessionStorage と localStorage)の中身を、まとめた文字にする。 */
    String storage() {
        return (String) page.evaluate(
                "() => JSON.stringify(Object.entries(sessionStorage)) + JSON.stringify(Object.entries(localStorage))");
    }
}
