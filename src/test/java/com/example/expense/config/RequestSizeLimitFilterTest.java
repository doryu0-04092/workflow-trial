/*
 * 役割: 本文の大きさを確かめるフィルターと、読んだ本文を渡し直す要求の単体のテスト。
 * 存在理由: 読む量、読み取りの失敗、後ろの処理の例外、渡し直した本文の読み方を、サーバーを立てずに確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.service.OperationLog;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** 本文の大きさの上限。 */
@ExtendWith(OutputCaptureExtension.class)
class RequestSizeLimitFilterTest {

    private final RequestSizeLimitFilter filter =
            new RequestSizeLimitFilter(new OperationLog(), new ErrorResponseWriter(JsonMapper.shared()));

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    /** 後ろの処理に渡った要求。 */
    private final List<HttpServletRequest> passed = new ArrayList<>();

    private final FilterChain chain = (request, res) -> passed.add((HttpServletRequest) request);

    /** 大きさの欄の値と、読み出される量を指定できる要求。 */
    private static final class Sent extends MockHttpServletRequest {

        private final long declared;

        private final ByteArrayInputStream source;

        private final int size;

        private IOException failure;

        private Sent(long declared, byte[] content) {
            super("POST", "/api/login");
            this.declared = declared;
            this.size = content.length;
            this.source = new ByteArrayInputStream(content);
        }

        private int readCount() {
            return size - source.available();
        }

        @Override
        public long getContentLengthLong() {
            return declared;
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override
                public int read() throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    return source.read();
                }

                @Override
                public int read(byte[] target, int offset, int length) throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    return source.read(target, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return source.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }

    private static byte[] bytes(int length) {
        return "a".repeat(length).getBytes(StandardCharsets.UTF_8);
    }

    /** 守りのヘッダーが、すべて決まった値で付いている。 */
    private void assertSecurityHeaders() {
        assertEquals("no-cache, no-store, max-age=0, must-revalidate", response.getHeader("Cache-Control"));
        assertEquals("no-cache", response.getHeader("Pragma"));
        assertEquals("0", response.getHeader("Expires"));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", response.getHeader("X-Frame-Options"));
        assertEquals("0", response.getHeader("X-XSS-Protection"));
        assertEquals(SecurityConfig.CONTENT_SECURITY_POLICY, response.getHeader("Content-Security-Policy"));
    }

    /** 大きさの欄が上限を超えると、1バイトも読まず、後ろを呼ばずに E-9 を返し、記録することを確かめる。 */
    @Test
    void declaredOverLimitIsRefusedWithoutReading(CapturedOutput output) throws Exception {
        Sent request = new Sent(5121, "secret-marker".getBytes(StandardCharsets.UTF_8));

        filter.doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertEquals("{\"code\":\"E-9\",\"message\":\"入力が長すぎます。短くして、もう一度送ってください。\"}",
                response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(0, request.readCount());
        assertTrue(passed.isEmpty());
        assertSecurityHeaders();
        assertNull(response.getHeader("Strict-Transport-Security"));
        assertTrue(output.getOut().contains("(E-9) 入口=POST /api/login 利用する人=番号なし(確かめる前)"));
        assertFalse(output.getAll().contains("secret-marker"));
        assertFalse(output.getAll().contains("問い合わせ番号"));
    }

    /** 暗号化した通信の要求では、HSTS も付くことを確かめる。 */
    @Test
    void secureRequestGetsHsts() throws Exception {
        Sent request = new Sent(5121, new byte[0]);
        request.setSecure(true);

        filter.doFilter(request, response, chain);

        assertEquals("max-age=31536000 ; includeSubDomains", response.getHeader("Strict-Transport-Security"));
    }

    /** 大きさの欄が上限以下なら、読まずに、要求をそのまま後ろに渡すことを確かめる。 */
    @Test
    void declaredWithinLimitPassesAsIs() throws Exception {
        for (long declared : new long[] {0, 5120}) {
            Sent request = new Sent(declared, bytes(10));

            filter.doFilter(request, new MockHttpServletResponse(), chain);

            assertSame(request, passed.get(passed.size() - 1));
            assertEquals(0, request.readCount());
        }
        assertEquals(2, passed.size());
    }

    /** 大きさの欄がなく上限を超えるときは、5,121 バイトより多く読まずに E-9 にすることを確かめる。 */
    @Test
    void unknownLengthReadsAtMostOneByteOverLimit() throws Exception {
        Sent request = new Sent(-1, bytes(100_000));

        filter.doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertEquals(5121, request.readCount());
        assertTrue(passed.isEmpty());
    }

    /** 大きさの欄がなくちょうど上限の本文は、同じ中身で後ろに渡すことを確かめる。 */
    @Test
    void unknownLengthWithinLimitIsPassedOn() throws Exception {
        for (int length : new int[] {0, 5120}) {
            filter.doFilter(new Sent(-1, bytes(length)), new MockHttpServletResponse(), chain);

            assertArrayEquals(bytes(length), passed.get(passed.size() - 1).getInputStream().readAllBytes());
        }
    }

    /** 大きさの欄がない本文の読み取りが失敗したら、400、本文なし、記録なしにすることを確かめる。 */
    @Test
    void readFailureIsBadRequestWithoutBodyOrLog(CapturedOutput output) throws Exception {
        Sent request = new Sent(-1, bytes(1));
        request.failure = new IOException("secret-marker");

        filter.doFilter(request, response, chain);

        assertEquals(400, response.getStatus());
        assertEquals("", response.getContentAsString());
        assertTrue(passed.isEmpty());
        assertSecurityHeaders();
        assertFalse(output.getAll().contains("操作="));
        assertFalse(output.getAll().contains("secret-marker"));
    }

    /** 後ろの処理の例外は、そのまま呼び出し元に届くことを確かめる。 */
    @Test
    void exceptionsFromLaterProcessingAreNotCaught() {
        for (Exception thrown : new Exception[] {new IOException("x"), new ServletException("y"),
            new IllegalStateException("z")}) {
            for (long declared : new long[] {-1, 1}) {
                FilterChain failing = (request, res) -> {
                    if (thrown instanceof IOException io) {
                        throw io;
                    }
                    if (thrown instanceof ServletException servlet) {
                        throw servlet;
                    }
                    throw (RuntimeException) thrown;
                };

                Exception caught = assertThrows(Exception.class,
                        () -> filter.doFilter(new Sent(declared, bytes(1)), new MockHttpServletResponse(), failing));

                assertSame(thrown, caught);
            }
        }
    }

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

    /** 大きさを知らせない分割の要求は、読み始める前に守りのヘッダーを付け、それ以外は付けないことを確かめる。 */
    @Test
    void securityHeadersAreSetBeforeReadingChunkedBody() throws Exception {
        for (boolean chunked : new boolean[] {true, false}) {
            MockHttpServletResponse sent = new MockHttpServletResponse();
            Sent request = new Sent(-1, bytes(1));
            if (chunked) {
                request.addHeader("Transfer-Encoding", "chunked");
            }

            filter.doFilter(request, sent, chain);

            assertEquals(chunked, sent.getHeader("Cache-Control") != null);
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
