/*
 * 役割: 申請の入力の型の確かめと、URL の申請の番号の読み方の単体のテスト。
 * 存在理由: 小数や文字を整数に読み替えないことと、番号の境目を確かめるため。
 */
package com.example.expense.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigInteger;
import org.junit.jupiter.api.Test;

/** 申請の入力の形。 */
class ApplicationRequestTest {

    /** JSON の整数の3つの型は値になり、ほかの型は null になることを確かめる。 */
    @Test
    void onlyIntegersBecomeAmount() {
        BigInteger huge = new BigInteger("99999999999999999999");
        assertEquals(BigInteger.ONE, new ApplicationRequest(1, null).amountValue());
        assertEquals(BigInteger.valueOf(5_000_000_000L), new ApplicationRequest(5_000_000_000L, null).amountValue());
        assertEquals(huge, new ApplicationRequest(huge, null).amountValue());
        for (Object value : new Object[] {null, 1.0, "1", true, java.util.List.of(1), java.util.Map.of()}) {
            assertNull(new ApplicationRequest(value, null).amountValue());
        }
    }

    /** 文字だけが内容になり、記録用の文字に中身が出ないことを確かめる。 */
    @Test
    void onlyTextBecomesContent() {
        assertEquals("  あ ", new ApplicationRequest(1, "  あ ").contentText());
        assertNull(new ApplicationRequest(1, 2).contentText());
        assertNull(new ApplicationRequest(1, null).contentText());
        assertEquals("ApplicationRequest", new ApplicationRequest(123, "秘密の内容").toString());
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
}
