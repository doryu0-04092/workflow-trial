/*
 * 役割: パスワードをハッシュにする道具を、壊れた文字の入力で、壊れる前提で試す(壊す役の3回目のテスト)。
 * 存在理由: ログインで壊れた文字を E-7 にした直し(1ef1b0e)と、道具の扱いが食い違って落ちないかを確かめるため。
 * 受け入れたのは、端末から壊れた文字が届く1件。扱いは、処理の設計書「最初のパスワード」に書いた。
 */
package com.example.expense.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Console;
import java.io.IOException;
import java.io.PrintStream;
import org.junit.jupiter.api.Test;

/** ハッシュにする道具の境目(3回目)。 */
class PasswordHashToolBreaker3Test {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    /** 道具を、指定の端末と入力で動かす。 */
    private int run(Console console, byte[] input) throws IOException {
        return PasswordHashTool.run(
                console, new ByteArrayInputStream(input), new PrintStream(out, true), new PrintStream(err, true));
    }

    /** 何も出力せず、理由を出して失敗したことを確かめる。 */
    private void assertRefused(int status) {
        assertEquals(1, status);
        assertEquals("", out.toString());
        assertFalse(err.toString().isEmpty());
    }

    /**
     * 観点1(例外: 呼んだ先の失敗)。仕様に決まりがないので、一般的な期待(想定していない例外で処理を止めず、
     * 理由を出して終了の番号 1 で断る)を置く。
     * 端末から、対になっていないサロゲートを含むパスワードが届く(このパスワードは、ログインでは必ず E-7 になる)。
     */
    @Test
    void consolePasswordWithUnpairedSurrogateIsRefusedWithoutException() throws IOException {
        Console console = mock(Console.class);
        when(console.readPassword(anyString())).thenReturn("pw\uD800".toCharArray());

        assertRefused(run(console, new byte[0]));
    }
}
