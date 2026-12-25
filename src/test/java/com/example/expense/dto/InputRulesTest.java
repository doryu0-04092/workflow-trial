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

    @Test
    void blankIncludesFullWidthSpace() {
        assertTrue(InputRules.isBlank(null));
        assertTrue(InputRules.isBlank(""));
        assertTrue(InputRules.isBlank(" 　\t\n"));
        assertFalse(InputRules.isBlank(" a "));
    }

    @Test
    void lengthIsCountedInCodePoints() {
        assertFalse(InputRules.exceeds(WIDE.repeat(100), 100));
        assertTrue(InputRules.exceeds(WIDE.repeat(101), 100));
    }

    @Test
    void loginRequestAcceptsBoundaries() {
        assertEquals(List.of(), new LoginRequest("a", " ").invalidFields());
        assertEquals(List.of(), new LoginRequest(WIDE.repeat(100), WIDE.repeat(128)).invalidFields());
    }

    @Test
    void loginRequestReportsInvalidFields() {
        List<String> both = List.of("loginName", "password");
        assertEquals(both, new LoginRequest(null, null).invalidFields());
        assertEquals(both, new LoginRequest("　", "").invalidFields());
        assertEquals(both, new LoginRequest(WIDE.repeat(101), WIDE.repeat(129)).invalidFields());
    }

    @Test
    void toStringDoesNotShowValues() {
        assertEquals("LoginRequest", new LoginRequest("name", "secret").toString());
        assertEquals("UserEntry", new UserEntry("n", "d", List.of(), "e", "h").toString());
    }

    @Test
    void loginUserNameIsLoginName() {
        assertEquals("login", new LoginUser(1, "login", "display", List.of()).getName());
    }

    @Test
    void invalidInputResponseHasCodeAndFields() {
        ErrorResponse response = ErrorResponse.invalidInput(List.of("password"));

        assertEquals("E-7", response.code());
        assertEquals(List.of("password"), response.fields());
    }
}
