/*
 * 役割: 予期しないエラーのフィルターの単体のテスト。
 * 存在理由: 呼ぶ先が失敗したときや、応答を送り始めたあとの扱いを、アプリを起こさずに確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.expense.service.ErrorRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** 予期しないエラーのフィルター。 */
class UnexpectedErrorFilterTest {

    private final ErrorResponseWriter writer = new ErrorResponseWriter(JsonMapper.shared());

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/logout");

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    /** 後ろの処理の例外が、問い合わせ番号だけの 500 になることを確かめる。 */
    @Test
    void filterTurnsExceptionIntoInquiryNumber() throws Exception {
        ErrorRecorder recorder = mock(ErrorRecorder.class);
        when(recorder.record(any())).thenReturn("id-1");
        UnexpectedErrorFilter filter = new UnexpectedErrorFilter(recorder, writer);

        filter.doFilter(request, response, (req, res) -> {
            res.getWriter();
            throw new IllegalStateException("secret");
        });

        assertEquals(500, response.getStatus());
        assertEquals("{\"inquiryId\":\"id-1\"}", response.getContentAsString());
    }

    /** 応答を送ったあとの例外は、記録だけにすることを確かめる。 */
    @Test
    void filterOnlyRecordsAfterResponseIsSent() throws Exception {
        ErrorRecorder recorder = mock(ErrorRecorder.class);
        UnexpectedErrorFilter filter = new UnexpectedErrorFilter(recorder, writer);

        filter.doFilter(request, response, (req, res) -> {
            res.flushBuffer();
            throw new IllegalStateException();
        });

        assertEquals(200, response.getStatus());
        assertEquals("", response.getContentAsString());
        verify(recorder).record(any());
    }

    /** 例外がなければ、要求がそのまま後ろに渡ることを確かめる。 */
    @Test
    void filterPassesNormalRequest() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        new UnexpectedErrorFilter(mock(ErrorRecorder.class), writer).doFilter(request, response, chain);

        assertEquals(request, chain.getRequest());
    }
}
