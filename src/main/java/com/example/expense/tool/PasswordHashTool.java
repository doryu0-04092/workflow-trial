/*
 * 役割: 最初のパスワードを、保存する形(ハッシュ)に変える手元の道具。
 * 存在理由: パスワードを、コマンドの引数(画面や履歴に残る)でなく標準入力から受け取るため。
 * Spring の部品にはせず、手で呼ぶ入口(main)だけを持つ。
 */
package com.example.expense.tool;

import com.example.expense.config.PasswordHashing;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.function.IntConsumer;

/** パスワードをハッシュにする道具。 */
public final class PasswordHashTool {

    /** 入口のメソッドだけを持つので、外から作らせない。 */
    private PasswordHashTool() {
    }

    /** 道具の入口。成功なら終了の番号 0、失敗なら 1。 */
    public static void main(String[] args) throws IOException {
        // System::exit は、終了の番号を渡してプログラムを終える処理を渡す書き方
        launch(System.console(), System.in, System.out, System.err, System::exit);
    }

    /** 失敗のときだけ、終了の番号を渡して終える。テストでは、終える処理を差し替える。 */
    static void launch(Console console, InputStream in, PrintStream out, PrintStream err, IntConsumer exit)
            throws IOException {
        int status = run(console, in, out, err);
        if (status != 0) {
            exit.accept(status);
        }
    }

    /**
     * パスワードを1行読み、ハッシュだけを出力する。
     *
     * @param console 端末(画面に表示せずに読める。端末でないときは null)
     * @param in 端末がないときに読む先(UTF-8)
     * @param out ハッシュを出す先
     * @param err 断る理由を出す先
     * @return 終了の番号
     */
    static int run(Console console, InputStream in, PrintStream out, PrintStream err) throws IOException {
        String password;
        try {
            password = console == null ? readLine(in) : readHidden(console);
        } catch (CharacterCodingException e) {
            err.println("パスワードを UTF-8 の文字として読めません。");
            return 1;
        }
        if (password == null || password.isEmpty()) {
            err.println("パスワードがありません。");
            return 1;
        }
        if (PasswordHashing.isTooLong(password)) {
            err.println("パスワードが長すぎます(128文字まで)。");
            return 1;
        }
        // 照合の部品は、この値を渡すと例外になる。ログインでも受け付けないので、ここで断る
        if (PasswordHashing.hasUnpairedSurrogate(password)) {
            err.println("パスワードに、文字として正しくない値(対になっていないサロゲート)があります。");
            return 1;
        }
        out.println(PasswordHashing.argon2().encode(password));
        return 0;
    }

    /** 端末から、画面に表示せずにパスワードを読む。入力が閉じられたら null。 */
    private static String readHidden(Console console) {
        char[] typed = console.readPassword("パスワード: ");
        return typed == null ? null : new String(typed);
    }

    /** 標準入力から UTF-8 の1行を読む。入力がなければ null。 */
    private static String readLine(InputStream in) throws IOException {
        // newDecoder を渡すと、読めないバイトを別の文字に置き換えず、例外にする
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8.newDecoder())).readLine();
    }
}
