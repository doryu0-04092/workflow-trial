/*
 * 役割: 申請の画面の欄の扱いと、境目の値を確かめる(テスト計画書の T-4)。
 * 存在理由: 数にできないものだけを画面で止め、受け付けるかどうかはサーバーが決めることを確かめるため。
 */
package com.example.expense.screen;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 入力の画面のテスト。 */
class InputScreenIT extends ScreenTestSupport {

    private static final String AMOUNT_ERROR = "金額は、1円以上 1,000,000円以下の整数で入力してください。";

    private static final String CONTENT_ERROR = "内容を、200文字までで入力してください。空白だけでは申請できません。";

    private static final String WIDE = "\uD842\uDFB7";

    /** 送った申請の本文。 */
    private String lastBody() {
        return requests.stream()
                .filter(r -> r.method().equals("POST") && r.url().endsWith("/api/applications"))
                .reduce((first, second) -> second).orElseThrow().postData();
    }

    /** 半角の数字だけのものを数にして送ることを確かめる。 */
    @Test
    void digitsAreSentAsNumber() {
        login(person(true, false));
        for (String[] value : new String[][] {
            {"1", "1"}, {"1000000", "1000000"}, {" 5 ", "5"}, {"　8　", "8"}, {"007", "7"}}) {
            open(NEW);
            submitApplication(value[0], "c");
            assertPath(MINE);
            assertEquals("{\"amount\":" + value[1] + ",\"content\":\"c\"}", lastBody(), value[0]);
        }
    }

    /** 範囲の外の数は送って、サーバーの E-7 を欄の近くに出すことを確かめる。 */
    @Test
    void outOfRangeIsJudgedByServer() {
        login(person(true, false));
        open(NEW);
        for (String value : new String[] {"0", "1000001", "9007199254740991"}) {
            requests.clear();
            submitApplication(value, "c");
            assertThat(page.locator("#amount-error")).hasText(AMOUNT_ERROR);
            assertThat(page.locator("#amount")).hasValue(value);
            assertThat(page.locator("#application-form button")).isEnabled();
            assertEquals(1, posts("/api/applications"), value);
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));
    }

    /** 数にできない打ち込みは、送らずに決まった文を出すことを確かめる。 */
    @Test
    void unreadableAmountIsNotSent() {
        login(person(true, false));
        open(NEW);
        for (String value : new String[] {
            "", "   ", "１２", "+1", "-1", "1e3", "1.5", "1,000", "1 000", "abc", "9007199254740992"}) {
            submitApplication(value, "c");
            assertThat(page.locator("#amount-error")).hasText(AMOUNT_ERROR);
            assertThat(page.locator("#amount")).hasValue(value);
        }
        assertEquals(0, posts("/api/applications"));
    }

    /** 内容の200文字はコードポイントで数え、超えたものと空白だけは E-7 になることを確かめる。 */
    @Test
    void contentBoundaries() {
        login(person(true, false));
        open(NEW);
        for (String value : new String[] {WIDE.repeat(201), "  　\n ", ""}) {
            submitApplication("1", value);
            assertThat(page.locator("#content-error")).hasText(CONTENT_ERROR);
            assertThat(page.locator("#content-field")).hasValue(value);
            assertThat(page.locator("#application-form button")).isEnabled();
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));

        submitApplication("1", WIDE.repeat(200));
        assertPath(MINE);
        assertThat(page.locator("#rows td[data-field=content]")).hasText(WIDE.repeat(200));
    }
}
