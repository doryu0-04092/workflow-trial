/*
 * 役割: 画面のファイル(src/main/resources/static)の書き方を、文字の検索で確かめる(T-1)。
 * 存在理由: 使わないと決めた書き方や、送信が URL に値を出す形が入ったら、CI で失敗にするため。
 */
package com.example.expense.screen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 画面のファイルの書き方。 */
class ScreenFileSourceTest {

    private static final Path ROOT = Path.of("src/main/resources/static");

    /** 拡張子が合う画面のファイル。 */
    private static List<Path> files(String suffix) throws IOException {
        try (Stream<Path> paths = Files.walk(ROOT)) {
            List<Path> found = paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(suffix)).toList();
            assertFalse(found.isEmpty(), suffix);
            return found;
        }
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    /** 文字を画面の部品として扱う書き方、文字をプログラムにする書き方、保存場所の localStorage がないことを確かめる。 */
    @Test
    void forbiddenWritingsAreNotUsed() throws IOException {
        Pattern forbidden = Pattern.compile("innerHTML|outerHTML|insertAdjacentHTML|document\\.write|\\beval\\s*\\("
                + "|new\\s+Function|setTimeout|setInterval|localStorage");
        for (String suffix : new String[] {".js", ".html"}) {
            for (Path path : files(suffix)) {
                assertFalse(forbidden.matcher(read(path)).find(), path.toString());
            }
        }
    }

    /** form はすべて method="post" で、プログラムや見た目を HTML に直接書かず、maxlength を使わないことを確かめる。 */
    @Test
    void htmlKeepsDecidedShape() throws IOException {
        Pattern form = Pattern.compile("<form\\b[^>]*>");
        Pattern inline = Pattern.compile("<style\\b|\\sstyle=|\\son[a-z]+=|maxlength|<script\\b(?![^>]*\\ssrc=)");
        int forms = 0;
        for (Path path : files(".html")) {
            // 説明のコメントは、書き方の決まりの言葉を含むので除いて調べる((?s) は、行をまたいで合わせる指定)
            String text = read(path).replaceAll("(?s)<!--.*?-->", "");
            Matcher matcher = form.matcher(text);
            while (matcher.find()) {
                forms++;
                assertTrue(matcher.group().contains("method=\"post\""), path + " " + matcher.group());
            }
            assertFalse(inline.matcher(text).find(), path.toString());
        }
        assertTrue(forms > 0);
    }

    /** favicon.svg に、プログラムの要素と、出来事に反応する属性がないことを確かめる。 */
    @Test
    void faviconHasNoProgram() throws IOException {
        String text = read(ROOT.resolve("favicon.svg"));

        assertFalse(Pattern.compile("<script|\\son[a-z]+\\s*=|javascript:", Pattern.CASE_INSENSITIVE)
                .matcher(text).find());
    }
}
