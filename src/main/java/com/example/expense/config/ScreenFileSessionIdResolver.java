/*
 * 役割: 要求の Cookie から、ログインの状態の番号を取り出す。画面のファイルを配るだけの要求では、番号を「ない」と答える。
 * 存在理由: 画面のファイルはログインなしで読めるので、ログインの状態をデータベースに読みに行かないようにするため。
 */
package com.example.expense.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Set;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.HttpSessionIdResolver;

/** 画面のファイルを除いて、部品の初めの取り出し方に任せる。 */
public class ScreenFileSessionIdResolver implements HttpSessionIdResolver {

    /** 画面のファイルの一覧。守りの設定の一覧を、そのまま使う。 */
    private static final Set<String> SCREEN_FILES = Set.of(SecurityConfig.SCREEN_FILES);

    private final CookieHttpSessionIdResolver cookie = new CookieHttpSessionIdResolver();

    /** Cookie の読み書きには、渡された指定を使う。 */
    public ScreenFileSessionIdResolver(CookieSerializer cookieSerializer) {
        cookie.setCookieSerializer(cookieSerializer);
    }

    /**
     * 画面のファイルへの GET では空を返す。パスは、符号を戻さず、{@code ?} より後ろを含まない形で、
     * 字のとおりに比べる。一致しない書き方は、今までどおり Cookie を読む側に倒す。
     */
    @Override
    public List<String> resolveSessionIds(HttpServletRequest request) {
        if ("GET".equals(request.getMethod()) && SCREEN_FILES.contains(request.getRequestURI())) {
            return List.of();
        }
        return cookie.resolveSessionIds(request);
    }

    /** ログインの状態の番号を Cookie に書く。画面のファイルかどうかは見ず、初めの取り出し方の部品に任せる。 */
    @Override
    public void setSessionId(HttpServletRequest request, HttpServletResponse response, String sessionId) {
        cookie.setSessionId(request, response, sessionId);
    }

    /** ログインの状態の Cookie を消す。画面のファイルかどうかは見ず、初めの取り出し方の部品に任せる。 */
    @Override
    public void expireSession(HttpServletRequest request, HttpServletResponse response) {
        cookie.expireSession(request, response);
    }
}
