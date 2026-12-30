/*
 * 役割: 要求の本文の大きさに上限を掛け、超えた要求を、全部読み込む前に E-9 で断る。
 * 存在理由: 大きな本文を読み込むと、メモリーを使いすぎる恐れがあるため。ログインの状態と CSRF トークンの確かめより前で断るので、
 * 断る要求ではログインの状態を読まず、作らず、データベースを使わない。
 */
package com.example.expense.web;

import com.example.expense.dto.ErrorResponse;
import com.example.expense.log.OperationLog;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.security.web.header.writers.ContentSecurityPolicyHeaderWriter;
import org.springframework.security.web.header.writers.HstsHeaderWriter;
import org.springframework.security.web.header.writers.XContentTypeOptionsHeaderWriter;
import org.springframework.security.web.header.writers.XXssProtectionHeaderWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 本文の大きさの上限を確かめるフィルター。 */
@Component
// 予期しないエラーのフィルターの後ろで、ログインの状態を扱うフィルターより手前に置く
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestSizeLimitFilter extends OncePerRequestFilter {

    /** 本文の上限(受け取ったバイトの数)。ちょうどは通し、超えたら断る。 */
    static final int MAX_BODY_BYTES = 5120;

    /**
     * ここで返す応答は Spring Security を通らないので、セキュリティヘッダーを自分で付ける。
     * Spring Security が使うものと同じ書く部品を、初めの値のまま使う。HSTS の部品は、暗号化した通信
     * (要求の isSecure が真)のときだけ書く。
     */
    private final List<HeaderWriter> securityHeaders = List.of(
            new CacheControlHeadersWriter(),
            new XContentTypeOptionsHeaderWriter(),
            new XXssProtectionHeaderWriter(),
            new HstsHeaderWriter(),
            new XFrameOptionsHeaderWriter(),
            new ContentSecurityPolicyHeaderWriter(SecurityHeaders.CONTENT_SECURITY_POLICY));

    private final OperationLog operationLog;

    private final ErrorResponseWriter writer;

    /** 操作の記録の部品と、応答を書く部品を受け取る。 */
    public RequestSizeLimitFilter(OperationLog operationLog, ErrorResponseWriter writer) {
        this.operationLog = operationLog;
        this.writer = writer;
    }

    /**
     * 大きさの欄があれば、その値で決める。欄がなければ(-1)、上限より1バイト多いところまで読んで決め、
     * 読んだ中身を後ろの処理に渡し直す。後ろの処理の例外は、捕まえない。
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long declared = request.getContentLengthLong();
        if (declared > MAX_BODY_BYTES) {
            reject(request, response);
            return;
        }
        if (declared >= 0) {
            chain.doFilter(request, response);
            return;
        }
        // 本文の読み取りに失敗すると、サーバーの部品はその場で応答を送ることがあり、あとから付けたヘッダーは届かない。
        // そのため、読み始める前に付ける(上限の中の要求では、Spring Security が同じ値を付けるので、二重にはならない)。
        // 本文がない要求(GET など)は読み取りに失敗しないので、何も付けずに、応答を今までと変えない
        if (request.getHeader("Transfer-Encoding") != null) {
            writeSecurityHeaders(request, response);
        }
        byte[] body;
        try {
            body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        } catch (IOException e) {
            // 送る側の失敗で読み取れないときは、予期しないエラーにせず、本文も記録もなしで断る
            writeSecurityHeaders(request, response);
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        if (body.length > MAX_BODY_BYTES) {
            reject(request, response);
            return;
        }
        chain.doFilter(new CachedBodyRequest(request, body), response);
    }

    /** 記録を残し、E-9 を返す。sendError は /error に回るので使わず、直接書く。 */
    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        operationLog.oversizedRejected(request.getMethod(), request.getRequestURI());
        writeSecurityHeaders(request, response);
        writer.write(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, ErrorResponse.TOO_LARGE);
    }

    /** セキュリティヘッダーを付ける。 */
    private void writeSecurityHeaders(HttpServletRequest request, HttpServletResponse response) {
        securityHeaders.forEach(header -> header.writeHeaders(request, response));
    }
}
