/*
 * 役割: 申請の番号の読み方の単体のテスト。
 * 存在理由: URL の番号を、決めた形のときだけ読むことを確かめるため。
 */
package com.example.expense.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 申請の番号。 */
class ApplicationNumberTest {

    /** 番号は半角の数字で long に収まるときだけ読めることを確かめる。 */
    @Test
    void applicationNumberReadsOnlyAsciiLong() {
        assertEquals(0L, ApplicationNumber.parse("0"));
        assertEquals(-1L, ApplicationNumber.parse("-1"));
        assertEquals(7L, ApplicationNumber.parse("007"));
        assertEquals(Long.MAX_VALUE, ApplicationNumber.parse("9223372036854775807"));
        for (String text : new String[] {"", "-", "+1", "1.0", "1e3", "a", "１", "1\n", " 1",
            "9223372036854775808", "-9223372036854775809"}) {
            assertNull(ApplicationNumber.parse(text), text);
        }
    }
}
