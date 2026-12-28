/*
 * 役割: 守りの設定が用意する部品の単体のテスト。
 * 存在理由: 合言葉の保存先、時計、Cookie の指定が、決めたとおりであることを確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.session.web.http.HttpSessionIdResolver;

/** 守りの設定の部品。 */
class SecurityConfigTest {

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/logout");

    /** 合言葉の保存先、時計、Cookie の指定が、決めたとおりであることを確かめる。 */
    @Test
    void securityParts() {
        SecurityConfig config = new SecurityConfig();

        assertInstanceOf(HttpSessionCsrfTokenRepository.class, config.csrfTokenRepository());
        assertEquals(java.time.ZoneOffset.UTC, config.clock().getZone());
        org.springframework.mock.web.MockHttpServletResponse cookieResponse = new MockHttpServletResponse();
        config.cookieSerializer().writeCookieValue(
                new org.springframework.session.web.http.CookieSerializer.CookieValue(
                        request, cookieResponse, "value"));
        String cookie = cookieResponse.getHeader("Set-Cookie");
        // 暗号化していない通信の要求でも、Secure を付ける
        assertTrue(cookie.contains("; Secure"));
        assertTrue(cookie.contains("; HttpOnly"));
        assertTrue(cookie.contains("; SameSite=Lax"));
    }

    /** 番号を取り出す部品が、渡した Cookie の指定で Cookie を書くことを確かめる。 */
    @Test
    void sessionIdResolverUsesGivenCookieSettings() {
        SecurityConfig config = new SecurityConfig();
        HttpSessionIdResolver resolver = config.sessionIdResolver(config.cookieSerializer());
        MockHttpServletResponse response = new MockHttpServletResponse();

        resolver.setSessionId(request, response, "value");

        assertInstanceOf(ScreenFileSessionIdResolver.class, resolver);
        String cookie = response.getHeader("Set-Cookie");
        assertTrue(cookie.contains("; Secure"), cookie);
        assertTrue(cookie.contains("; HttpOnly"), cookie);
        assertTrue(cookie.contains("; SameSite=Lax"), cookie);
    }
}
