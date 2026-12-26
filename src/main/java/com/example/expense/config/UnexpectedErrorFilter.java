/*
 * 役割: いちばん手前で、受け口の外(ログインの状態の読み書きなど)で起きた例外を受け止める。
 * 存在理由: そのままにすると、サーバーが例外の文(値が含まれることがある)を記録に書くため。
 */
package com.example.expense.config;

import com.example.expense.dto.InquiryResponse;
import com.example.expense.service.ErrorRecorder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 予期しないエラーを受け止めるフィルター(要求の前後に処理を挟む部品)。 */
@Component
// ログインの状態を扱うフィルターより手前に置く
@Order(Ordered.HIGHEST_PRECEDENCE)
public class UnexpectedErrorFilter extends OncePerRequestFilter {

    private final ErrorRecorder errorRecorder;

    private final ErrorResponseWriter writer;

    /** エラーを記録する部品と、応答を書く部品を受け取る。 */
    public UnexpectedErrorFilter(ErrorRecorder errorRecorder, ErrorResponseWriter writer) {
        this.errorRecorder = errorRecorder;
        this.writer = writer;
    }

    /** 後ろの処理を呼び、例外が出たら記録して、問い合わせ番号だけの応答に置き換える。 */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException {
        try {
            chain.doFilter(request, response);
        } catch (Exception error) {
            String inquiryId = errorRecorder.record(error);
            // 応答を送り始めたあとは、書き換えられないので記録だけにする
            if (!response.isCommitted()) {
                response.resetBuffer();
                writer.write(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, new InquiryResponse(inquiryId));
            }
        }
    }
}
