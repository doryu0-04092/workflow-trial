/*
 * 役割: 読んだ本文を渡し直す要求の単体のテスト。
 * 存在理由: 渡し直した本文の読み方を、サーバーを立てずに確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.servlet.ServletInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** 渡し直す本文。 */
class CachedBodyRequestTest {

    private static CachedBodyRequest cached(MockHttpServletRequest original, String body) {
        return new CachedBodyRequest(original, body.getBytes(StandardCharsets.UTF_8));
    }

    /** 渡し直した本文は、バイトでも文字(UTF-8)でも読め、片方を使うともう片方は使えないことを確かめる。 */
    @Test
    void cachedBodyCanBeReadAsBytesOrText() throws Exception {
        MockHttpServletRequest original = new MockHttpServletRequest("POST", "/api/login");

        CachedBodyRequest asText = cached(original, "日本語");
        assertEquals("日本語", asText.getReader().readLine());
        assertSame(asText.getReader(), asText.getReader());
        assertThrows(IllegalStateException.class, asText::getInputStream);

        original.setCharacterEncoding("UTF-16BE");
        assertEquals("a", new CachedBodyRequest(original, new byte[] {0, 'a'}).getReader().readLine());

        CachedBodyRequest asBytes = cached(original, "ab");
        ServletInputStream stream = asBytes.getInputStream();
        assertSame(stream, asBytes.getInputStream());
        assertThrows(IllegalStateException.class, asBytes::getReader);
        assertTrue(stream.isReady());
        assertFalse(stream.isFinished());
        assertEquals(2, stream.available());
        assertEquals('a', stream.read());
        assertEquals(1, stream.read(new byte[4], 0, 4));
        assertEquals(-1, stream.read());
        assertTrue(stream.isFinished());
        assertThrows(UnsupportedOperationException.class, () -> stream.setReadListener(null));
        stream.close();
    }

    /** フォームの形式の POST では、URL の値と本文の値が、両方読めることを確かめる。形式の大文字は区別しない。 */
    @Test
    void formPostKeepsParameters() {
        MockHttpServletRequest original = new MockHttpServletRequest("POST", "/api/logout");
        original.setContentType("Application/X-WWW-Form-Urlencoded; charset=UTF-8");
        original.addParameter("a", "url");

        CachedBodyRequest request = cached(original, "a=body&b=%E6%97%A5+x&c&&d=日");

        assertArrayEquals(new String[] {"url", "body"}, request.getParameterValues("a"));
        assertEquals("url", request.getParameter("a"));
        assertEquals("日 x", request.getParameter("b"));
        assertEquals("", request.getParameter("c"));
        assertEquals("日", request.getParameter("d"));
        assertNull(request.getParameter("missing"));
        assertEquals(List.of("a", "b", "c", "d"), Collections.list(request.getParameterNames()));
        // 2回目も同じ中身(読み分けは本文を書き換えない)
        assertEquals("日 x", request.getParameter("b"));
    }

    /** 読めない組と、1,000 を超える数の値は、サーバーの部品と同じく例外になることを確かめる。 */
    @Test
    void brokenOrTooManyFormParametersThrow() {
        MockHttpServletRequest original = new MockHttpServletRequest("POST", "/api/logout");
        original.setContentType("application/x-www-form-urlencoded");

        for (String body : new String[] {"a=%zz", "a=%FF", "=x", "a&".repeat(1001)}) {
            assertThrows(InvalidParameterException.class, () -> cached(original, body).getParameter("a"), body);
        }
        assertEquals(1000, cached(original, "a&".repeat(1000)).getParameterValues("a").length);
        original.addParameter("a", "url");
        assertThrows(InvalidParameterException.class,
                () -> cached(original, "a&".repeat(1000)).getParameter("a"));
    }

    /** 知らない文字の扱いが指定されたフォームも、値を読めることを確かめる。 */
    @Test
    void formPostWithUnknownEncodingIsStillRead() {
        MockHttpServletRequest original = new MockHttpServletRequest("POST", "/api/logout");
        original.setContentType("application/x-www-form-urlencoded");
        for (String encoding : new String[] {"no-such-charset", "bad name"}) {
            original.setCharacterEncoding(encoding);

            assertEquals("1", cached(original, "a=1").getParameter("a"));
        }
    }

    /** フォームの形式の POST でなければ、本文を値にしないことを確かめる。 */
    @Test
    void otherRequestsDoNotReadParametersFromBody() {
        for (String[] target : new String[][] {{"GET", "application/x-www-form-urlencoded"},
            {"POST", "application/json"}, {"POST", null}}) {
            MockHttpServletRequest original = new MockHttpServletRequest(target[0], "/api/logout");
            original.setContentType(target[1]);

            assertNull(cached(original, "a=1").getParameter("a"));
        }
    }
}
