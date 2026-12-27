/*
 * 役割: パスワードをハッシュにする道具の単体のテスト。
 * 存在理由: 標準入力から読むこと、出すのがハッシュだけであること、長さの上限を確かめるため。
 */
package com.example.expense.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.expense.config.PasswordHashing;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** ハッシュにする道具。 */
class PasswordHashToolTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    /** 道具を、指定の端末と入力で動かす。 */
    private int run(Console console, byte[] input) throws IOException {
        return PasswordHashTool.run(
                console, new ByteArrayInputStream(input), new PrintStream(out, true), new PrintStream(err, true));
    }

    /** 出力が、指定のパスワードのハッシュ1行だけであることを確かめる。 */
    private void assertHashOf(String password) {
        List<String> lines = out.toString().lines().toList();
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).startsWith("$argon2id$v=19$m=19456,t=2,p=1$"));
        assertTrue(PasswordHashing.argon2().matches(password, lines.get(0)));
        assertEquals("", err.toString());
    }

    /** 何も出力せず、理由を出して失敗したことを確かめる。 */
    private void assertRefused(int status) {
        assertEquals(1, status);
        assertEquals("", out.toString());
        assertFalse(err.toString().isEmpty());
    }

    /** 1行目だけを、空白を削らずに読むことを確かめる。 */
    @Test
    void readsOneLineAndPrintsOnlyHash() throws IOException {
        assertEquals(0, run(null, "  pw　 \r\nsecond\n".getBytes(StandardCharsets.UTF_8)));

        assertHashOf("  pw　 ");
    }

    /** 上限ちょうどの長さを受け付けることを確かめる。 */
    @Test
    void accepts128CodePoints() throws IOException {
        String password = "\uD842\uDFB7".repeat(128);

        assertEquals(0, run(null, password.getBytes(StandardCharsets.UTF_8)));

        assertHashOf(password);
    }

    /** 上限を超える長さを断り、値を出さないことを確かめる。 */
    @Test
    void refuses129CodePoints() throws IOException {
        assertRefused(run(null, "a".repeat(129).getBytes(StandardCharsets.UTF_8)));
        assertFalse(err.toString().contains("aaaa"));
    }

    /** 入力がないときに断ることを確かめる。 */
    @Test
    void refusesNoInput() throws IOException {
        assertRefused(run(null, new byte[0]));
    }

    /** 空の行を断ることを確かめる。 */
    @Test
    void refusesEmptyLine() throws IOException {
        assertRefused(run(null, "\n".getBytes(StandardCharsets.UTF_8)));
    }

    /** UTF-8 として読めない入力を断ることを確かめる。 */
    @Test
    void refusesBytesThatAreNotUtf8() throws IOException {
        assertRefused(run(null, new byte[] {(byte) 0x82, (byte) 0xA0}));
    }

    /** 端末から、対になっていないサロゲートを含むパスワードが届いたら、例外にせず断ることを確かめる。 */
    @Test
    void refusesUnpairedSurrogateFromConsole() throws IOException {
        // 前だけ、後ろだけ、順番が逆の3つ
        for (String password : new String[] {"pw\uD800", "\uDC00pw", "\uDC00\uD800"}) {
            Console console = mock(Console.class);
            when(console.readPassword(anyString())).thenReturn(password.toCharArray());

            assertRefused(run(console, new byte[0]));
            assertFalse(err.toString().contains("pw"));
        }
    }

    /** 標準入力に、サロゲートを UTF-8 の3バイトの形で書いた入力が来たら断ることを確かめる。 */
    @Test
    void refusesSurrogateBytesFromStandardInput() throws IOException {
        assertRefused(run(null, new byte[] {'p', 'w', (byte) 0xED, (byte) 0xA0, (byte) 0x80}));
    }

    /** 端末があるときは、表示しない読み方を使うことを確かめる。 */
    @Test
    void readsFromConsoleWithoutEcho() throws IOException {
        Console console = mock(Console.class);
        when(console.readPassword(anyString())).thenReturn("typed".toCharArray());

        assertEquals(0, run(console, new byte[0]));

        assertHashOf("typed");
    }

    /** 端末の入力が閉じられたときに断ることを確かめる。 */
    @Test
    void refusesClosedConsole() throws IOException {
        assertRefused(run(mock(Console.class), new byte[0]));
    }

    /** 失敗のときだけ、終える処理を呼ぶことを確かめる。 */
    @Test
    void exitIsCalledOnlyOnFailure() throws IOException {
        List<Integer> exits = new ArrayList<>();

        PasswordHashTool.launch(null, new ByteArrayInputStream(new byte[0]),
                new PrintStream(out), new PrintStream(err), exits::add);
        PasswordHashTool.launch(null, new ByteArrayInputStream("pw".getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out), new PrintStream(err), exits::add);

        assertEquals(List.of(1), exits);
    }

    /** 入口が、標準入力と標準出力につながっていることを確かめる。 */
    @Test
    void mainReadsStandardInput() throws IOException {
        InputStream originalIn = System.in;
        PrintStream originalOut = System.out;
        System.setIn(new ByteArrayInputStream("pw".getBytes(StandardCharsets.UTF_8)));
        System.setOut(new PrintStream(out, true));
        try {
            PasswordHashTool.main(new String[0]);
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
        }
        assertHashOf("pw");
    }

    /** 端末から対になっていないサロゲートを含むパスワードが届いても、例外にせず、終了の番号 1 で断ることを確かめる。 */
    @Test
    void consolePasswordWithUnpairedSurrogateIsRefusedWithoutException() throws IOException {
        Console console = mock(Console.class);
        when(console.readPassword(anyString())).thenReturn("pw\uD800".toCharArray());

        assertRefused(run(console, new byte[0]));
    }
}
