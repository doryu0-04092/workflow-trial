/*
 * 役割: ログインの状態の番号を取り出す部品の単体のテスト。
 * 存在理由: 画面のファイルへの GET だけが番号「ない」になり、ほかは部品の初めの取り出し方のままであることを確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.CookieSerializer;

/** 番号の取り出し方。 */
class ScreenFileSessionIdResolverTest {

    private final CookieSerializer serializer = new SecurityConfig().cookieSerializer();

    private final ScreenFileSessionIdResolver resolver = new ScreenFileSessionIdResolver(serializer);

    /** ログインの状態の番号「abc」の Cookie(値は Base64)を持つ要求。 */
    private static MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setCookies(new Cookie("SESSION", "YWJj"));
        return request;
    }

    /** 一覧にあるパスの GET は、? の後ろがあっても、Cookie を読まずに番号が「ない」になる。 */
    @Test
    void getOfScreenFileHasNoSessionId() {
        CookieSerializer unused = mock(CookieSerializer.class);
        ScreenFileSessionIdResolver withMock = new ScreenFileSessionIdResolver(unused);

        for (String path : SecurityConfig.SCREEN_FILES) {
            assertEquals(List.of(), withMock.resolveSessionIds(request("GET", path)), path);
            MockHttpServletRequest queried = request("GET", path);
            queried.setQueryString("id=1");
            assertEquals(List.of(), withMock.resolveSessionIds(queried), path);
        }
        verifyNoInteractions(unused);
    }

    /** GET 以外、一覧にないパス、符号や飾りを付けたパスは、部品の初めの取り出し方と同じ番号になる。 */
    @Test
    void otherRequestsAreLeftToCookieResolver() {
        CookieHttpSessionIdResolver standard = new CookieHttpSessionIdResolver();
        standard.setCookieSerializer(serializer);
        String[][] cases = {
            {"POST", "/index.html"}, {"HEAD", "/index.html"}, {"PUT", "/"}, {"DELETE", "/js/common.js"},
            {"get", "/index.html"}, {"GET", "/api/me"}, {"GET", "/js/none.js"}, {"GET", ""},
            {"GET", "/%69ndex.html"}, {"GET", "/index%2Ehtml"}, {"GET", "/INDEX.HTML"}, {"GET", "/index.html;x=1"},
            {"GET", "/index.html/"}, {"GET", "//index.html"}, {"GET", "/js/../api/me"}};

        for (String[] target : cases) {
            MockHttpServletRequest sent = request(target[0], target[1]);
            assertEquals(List.of("abc"), standard.resolveSessionIds(sent), target[0] + " " + target[1]);
            assertEquals(List.of("abc"), resolver.resolveSessionIds(sent), target[0] + " " + target[1]);
        }
    }

    /** Cookie のない要求は、番号が「ない」になる。 */
    @Test
    void requestWithoutCookieHasNoSessionId() {
        assertEquals(List.of(), resolver.resolveSessionIds(new MockHttpServletRequest("GET", "/api/me")));
    }

    /** Cookie の読み取りの失敗は、握りつぶさずにそのまま伝わる。 */
    @Test
    void failureOfCookieReadingPropagates() {
        CookieSerializer broken = mock(CookieSerializer.class);
        IllegalStateException failure = new IllegalStateException("broken");
        when(broken.readCookieValues(any())).thenThrow(failure);

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> new ScreenFileSessionIdResolver(broken)
                        .resolveSessionIds(new MockHttpServletRequest("GET", "/api/me"))));
    }

    /** 番号を書く操作と消す操作は、画面のファイルへの GET でも、渡した Cookie の指定にそのまま渡る。 */
    @Test
    void writingAndExpiringArePassedOn() {
        CookieSerializer target = mock(CookieSerializer.class);
        ScreenFileSessionIdResolver withMock = new ScreenFileSessionIdResolver(target);
        MockHttpServletRequest sent = new MockHttpServletRequest("GET", "/index.html");
        MockHttpServletResponse response = new MockHttpServletResponse();

        withMock.setSessionId(sent, response, "abc");
        verify(target).writeCookieValue(argThat(value -> value.getCookieValue().equals("abc")
                && value.getRequest() == sent && value.getResponse() == response));

        MockHttpServletRequest other = new MockHttpServletRequest("GET", "/index.html");
        withMock.expireSession(other, response);
        verify(target).writeCookieValue(argThat(value -> value.getCookieValue().isEmpty()
                && value.getRequest() == other && value.getResponse() == response));
    }
}
