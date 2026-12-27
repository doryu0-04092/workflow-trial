/*
 * 役割: ログインの入力の確かめの単体のテスト。
 * 存在理由: 文字でない値、壊れた文字、空欄、長さの上限を超える欄を見分けることを確かめるため。
 */
package com.example.expense.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** ログインの入力の形。 */
class LoginRequestTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    /** 文字でない値と、壊れた文字の欄の名前を返すことを確かめる。 */
    @Test
    void loginRequestRejectsNonTextAndUnpairedSurrogate() {
        for (Object value : new Object[] {1, 1.5, true, Map.of(), List.of("a"), "a\uD800"}) {
            assertEquals(List.of("loginName"), new LoginRequest(value, "x").invalidFields());
            assertEquals(List.of("password"), new LoginRequest("a", value).invalidFields());
        }
    }

    /** 上限ちょうどの入力と、空白のパスワードを受け付けることを確かめる。 */
    @Test
    void loginRequestAcceptsBoundaries() {
        assertEquals(List.of(), new LoginRequest("a", " ").invalidFields());
        assertEquals(List.of(), new LoginRequest(WIDE.repeat(100), WIDE.repeat(128)).invalidFields());
    }

    /** 無い、空、上限超えの欄の名前を返すことを確かめる。 */
    @Test
    void loginRequestReportsInvalidFields() {
        List<String> both = List.of("loginName", "password");
        assertEquals(both, new LoginRequest(null, null).invalidFields());
        assertEquals(both, new LoginRequest("　", "").invalidFields());
        assertEquals(both, new LoginRequest(WIDE.repeat(101), WIDE.repeat(129)).invalidFields());
    }
}
