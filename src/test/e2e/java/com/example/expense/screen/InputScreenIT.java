/*
 * 役割: 申請の画面の境目の値を確かめる(テスト計画書の T-4)。
 * 存在理由: 画面が送った値を受け付けるかどうかはサーバーが決め、その結果が欄の近くに出ることを確かめるため。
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

    /** 範囲の外の数は送って、サーバーの E-7 を欄の近くに出すことを確かめる。 */
    @Test
    void outOfRangeIsJudgedByServer() {
        login(person(true, false));
        open(NEW);
        for (String value : new String[] {"0", "1000001"}) {
            requests.clear();
            submitApplication(value, "c");
            assertThat(page.locator("#amount-error")).hasText(AMOUNT_ERROR);
            assertThat(page.locator("#amount")).hasValue(value);
            assertThat(page.locator("#application-form button")).isEnabled();
            assertEquals(1, posts("/api/applications"), value);
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));
    }

    /** 内容の200文字はコードポイントで数え、超えたものは E-7 になることを確かめる。 */
    @Test
    void contentBoundaries() {
        login(person(true, false));
        open(NEW);
        submitApplication("1", WIDE.repeat(201));
        assertThat(page.locator("#content-error")).hasText(CONTENT_ERROR);
        assertThat(page.locator("#content-field")).hasValue(WIDE.repeat(201));
        assertThat(page.locator("#application-form button")).isEnabled();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));

        submitApplication("1", WIDE.repeat(200));
        assertPath(MINE);
        assertThat(page.locator("#rows td[data-field=content]")).hasText(WIDE.repeat(200));
    }
}
