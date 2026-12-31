/*
 * 役割: ログインの名前を取り出す部品の単体のテスト。
 * 存在理由: 正しい値では今までと同じ名前を返し、違う値では例外にせず「ない」とすることを確かめるため。
 */
package com.example.expense.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.expense.domain.LoginUser;
import com.example.expense.domain.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.MapSession;

/** ログインの名前の取り出し。 */
class LoginNameIndexResolverTest {

    private final LoginNameIndexResolver resolver = new LoginNameIndexResolver();

    /** ログインした人の情報と、指定の値を持つ状態を作る。 */
    private static MapSession session(Object value) {
        MapSession session = new MapSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", value);
        return session;
    }

    /** ログインした人の情報からは、ログインの名前を返すことを確かめる。 */
    @Test
    void resolvesLoginName() {
        LoginUser user = new LoginUser(1, "taro", "山田 太郎", List.of(Role.APPLICANT));
        var context = new SecurityContextImpl(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));

        assertEquals(Map.of(FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, "taro"),
                resolver.resolveIndexesFor(session(context)));
    }

    /** 値がない、CSRF トークン、ほかの値、認証の情報がないときは、名前は「ない」になることを確かめる。 */
    @Test
    void otherValuesHaveNoName() {
        for (Object value : new Object[] {
            null, new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "token"), "text", new SecurityContextImpl()}) {
            assertEquals(Map.of(), resolver.resolveIndexesFor(session(value)), String.valueOf(value));
        }
    }
}
