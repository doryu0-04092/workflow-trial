/*
 * 役割: ログインの状態を保存するときに、ログインの名前を取り出して、PRINCIPAL_NAME の列に入れる部品。
 * 存在理由: 部品(Spring Session)の初めの取り出し方は、値の形を確かめずに読むので、ログインした人の値と
 * CSRF トークンを入れ替えられると例外になるため。
 */
package com.example.expense.security;

import java.util.Map;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.IndexResolver;
import org.springframework.session.Session;

/** ログインした人の情報のときだけ、ログインの名前を返す。 */
public class LoginNameIndexResolver implements IndexResolver<Session> {

    /** ログインの名前を返す。値がログインした人の情報でなければ、名前は「ない」(空の組)とする。 */
    @Override
    public Map<String, String> resolveIndexesFor(Session session) {
        Object value = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        if (value instanceof SecurityContext context && context.getAuthentication() != null) {
            return Map.of(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME,
                    context.getAuthentication().getName());
        }
        return Map.of();
    }
}
