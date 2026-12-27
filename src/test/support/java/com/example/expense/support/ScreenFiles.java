/*
 * 役割: 画面のファイル(static の下)の置き場所と、その URL の一覧を返す部品。
 * 存在理由: 結合と E2E のテストが、同じ一覧で画面のファイルを確かめるため。
 */
package com.example.expense.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** 画面のファイルの一覧。 */
public final class ScreenFiles {

    /** 画面のファイルの置き場所。 */
    public static final Path ROOT = Path.of("src/main/resources/static");

    /** 静的なものだけの部品なので、外から作らせない。 */
    private ScreenFiles() {
    }

    /** 画面のファイルの URL(static の下のすべてのファイル)。 */
    public static List<String> screenFiles() throws IOException {
        try (Stream<Path> paths = Files.walk(ROOT)) {
            return paths.filter(Files::isRegularFile)
                    .map(path -> "/" + ROOT.relativize(path).toString().replace('\\', '/'))
                    .sorted().toList();
        }
    }
}
