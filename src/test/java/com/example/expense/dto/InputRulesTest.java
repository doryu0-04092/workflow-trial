/*
 * 役割: 入力の扱いの決まりと、ログインの入力の確かめの単体のテスト。
 * 存在理由: 空欄の見分けと、コードポイントでの数え方の境目を確かめるため。
 */
package com.example.expense.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 空欄と長さ。 */
class InputRulesTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    /** 無い、空、全角を含む空白だけを、空欄とみなすことを確かめる。 */
    @Test
    void blankIncludesFullWidthSpace() {
        assertTrue(InputRules.isBlank(null));
        assertTrue(InputRules.isBlank(""));
        assertTrue(InputRules.isBlank(" 　\t\n"));
        assertFalse(InputRules.isBlank(" a "));
    }

    /** 長さをコードポイントで数える境目を確かめる。 */
    @Test
    void lengthIsCountedInCodePoints() {
        assertFalse(InputRules.exceeds(WIDE.repeat(100), 100));
        assertTrue(InputRules.exceeds(WIDE.repeat(101), 100));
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

    /** 文字にしても、打ち込まれた値が出ないことを確かめる。 */
    @Test
    void toStringDoesNotShowValues() {
        assertEquals("LoginRequest", new LoginRequest("name", "secret").toString());
        assertEquals("UserEntry", new UserEntry("n", "d", List.of(), "e", "h").toString());
    }

    /** 認証された人の名前が、ログインの名前であることを確かめる。 */
    @Test
    void loginUserNameIsLoginName() {
        assertEquals("login", new LoginUser(1, "login", "display", List.of()).getName());
    }

    /** E-7 の本文が、記号と欄の名前を持つことを確かめる。 */
    @Test
    void invalidInputResponseHasCodeAndFields() {
        ErrorResponse response = ErrorResponse.invalidInput(List.of("password"));

        assertEquals("E-7", response.code());
        assertEquals(List.of("password"), response.fields());
    }
}
