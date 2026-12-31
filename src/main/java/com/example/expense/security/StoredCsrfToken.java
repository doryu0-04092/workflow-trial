/*
 * 役割: ログインの状態に保存する「CSRF トークン」の形。
 * 存在理由: データベースから読んだ値が、部品が作る形の CSRF トークンのときだけ、CSRF トークンを組み立てるため。
 * ヘッダーと項目の名前は値に入れず、部品の初めの名前で作る。
 */
package com.example.expense.security;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * CSRF トークンの保存の形。
 *
 * @param token CSRF トークンの値(部品が作る、36文字の UUID)
 */
record StoredCsrfToken(String token) {

    /** 種類の印。 */
    static final String KIND_VALUE = "csrfToken";

    /** 部品(HttpSessionCsrfTokenRepository)の初めのヘッダーの名前。 */
    private static final String HEADER_NAME = "X-CSRF-TOKEN";

    /** 部品(HttpSessionCsrfTokenRepository)の初めの項目の名前。 */
    private static final String PARAMETER_NAME = "_csrf";

    private static final Set<String> ITEMS = Set.of(StoredValues.KIND, "token");

    /** UUID の形。英数字の 8-4-4-4-12 文字(英字は小文字)。 */
    private static final Pattern TOKEN =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /**
     * ログインの状態に入れようとしている CSRF トークンから作る。名前か値の形が部品の初めのものと違えば空
     * (違う形を保存すると、読み戻したときに別の中身になるか、読めなくなるため)。
     */
    static Optional<StoredCsrfToken> from(DefaultCsrfToken token) {
        if (!HEADER_NAME.equals(token.getHeaderName()) || !PARAMETER_NAME.equals(token.getParameterName())) {
            return Optional.empty();
        }
        return of(token.getToken());
    }

    /** 読んだ JSON が、決めた項目と形のとおりのときだけ作る。 */
    static Optional<StoredCsrfToken> read(JsonNode node) {
        if (!StoredValues.hasExactly(node, ITEMS)) {
            return Optional.empty();
        }
        return StoredValues.text(node.get("token")).flatMap(StoredCsrfToken::of);
    }

    /** CSRF トークンの形のときだけ作る。 */
    private static Optional<StoredCsrfToken> of(String token) {
        return TOKEN.matcher(token).matches() ? Optional.of(new StoredCsrfToken(token)) : Optional.empty();
    }

    /** 渡された空の組に、保存する項目を書いて返す。 */
    ObjectNode write(ObjectNode node) {
        return node.put(StoredValues.KIND, KIND_VALUE).put("token", token);
    }

    /**
     * CSRF トークンを組み立てる。部品の DefaultCsrfToken を使う。この部品は文字にしても値が出ないので、
     * ほかの部品が中の値を記録に書いても、CSRF トークンは出ない。
     */
    DefaultCsrfToken toCsrfToken() {
        return new DefaultCsrfToken(HEADER_NAME, PARAMETER_NAME, token);
    }
}
