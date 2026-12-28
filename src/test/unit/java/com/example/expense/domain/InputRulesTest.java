/*
 * 役割: 入力の扱いの決まりと、入力の形の小さな型の単体のテスト。
 * 存在理由: 空白と壊れた文字の見分け、申請の番号の読み方、文字にしても値が出ないことを確かめるため。
 */
package com.example.expense.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.dto.LoginRequest;
import com.example.expense.service.UserEntry;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 空欄と番号。 */
class InputRulesTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    /** 改行できない空白などを含めて空白とみなし、幅のない文字は空白とみなさないことを確かめる。 */
    @Test
    void spaceRangeIncludesNoBreakSpaces() {
        for (char space : new char[] {' ', '\t', '\u00A0', '\u2007', '\u202F', '\u3000', '\u2028'}) {
            String text = String.valueOf(space);
            assertTrue(InputRules.isSpace(space), "U+" + Integer.toHexString(space));
            assertTrue(InputRules.isBlank(text + text));
            assertTrue(InputRules.hasSurroundingSpace(text + "a"));
            assertTrue(InputRules.hasSurroundingSpace("a" + text));
            assertFalse(InputRules.hasSurroundingSpace("a" + text + "b"));
        }
        assertFalse(InputRules.isBlank("\u200B"));
        assertFalse(InputRules.isBlank("\uFEFF"));
        assertFalse(InputRules.hasSurroundingSpace(WIDE));
    }

    /** 対になっていないサロゲートだけを、壊れた文字とみなすことを確かめる。 */
    @Test
    void unpairedSurrogateIsDetected() {
        for (String broken : new String[] {"\uD800", "\uDFFF", "a\uD800b", "\uDC00\uD800", WIDE + "\uD842"}) {
            assertTrue(InputRules.hasUnpairedSurrogate(broken));
        }
        assertFalse(InputRules.hasUnpairedSurrogate(""));
        assertFalse(InputRules.hasUnpairedSurrogate("a" + WIDE + "\uD7FF\uE000"));
    }

    /** 番号は半角の数字で long に収まるときだけ読めることを確かめる。 */
    @Test
    void applicationNumberReadsOnlyAsciiLong() {
        assertEquals(0L, InputRules.applicationNumber("0"));
        assertEquals(-1L, InputRules.applicationNumber("-1"));
        assertEquals(7L, InputRules.applicationNumber("007"));
        assertEquals(Long.MAX_VALUE, InputRules.applicationNumber("9223372036854775807"));
        for (String text : new String[] {"", "-", "+1", "1.0", "1e3", "a", "１", "1\n", " 1",
            "9223372036854775808", "-9223372036854775809"}) {
            assertNull(InputRules.applicationNumber(text), text);
        }
    }

    /** 文字にしても、打ち込まれた値が出ないことを確かめる。 */
    @Test
    void toStringDoesNotShowValues() {
        assertEquals("LoginRequest", new LoginRequest("name", "secret").toString());
        assertEquals("UserEntry", new UserEntry("n", "d", List.of(), "e", "h").toString());
    }
}
