/*
 * 役割: ログインの失敗、CSRF とみなされたとき(E-1)、開いている間にほかの人が扱ったとき、続けて押したとき、
 * 大きすぎる入力の画面を確かめる(テスト計画書の T-4)。
 * 存在理由: 本物のサーバーと組み合わせたときに、失敗の表示と打ち込んだ値の扱いが決まりのとおりであることを確かめるため。
 * 画面の操作だけでは起こせない失敗は、ブラウザーの側で要求を差し替える。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.microsoft.playwright.Route;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 失敗の画面のテスト。 */
class ErrorScreenIT extends ScreenTestSupport {

    private static final String SEND_AGAIN = "送信できませんでした。もう一度操作してください。";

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

    /** ログインの E-1 は、状態を確かめずに CSRF トークンを受け取り直して、もう一度ログインできることを確かめる。 */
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

    /** 送信の E-1 は、ログインが残っていれば CSRF トークンを受け取り直し、自動で送り直さないことを確かめる。 */
    @Test
    void forgedSendAsksToOperateAgain() {
        Person both = person(true, true);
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
