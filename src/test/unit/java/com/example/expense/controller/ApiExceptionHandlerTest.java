/*
 * 役割: API の例外を応答に直す部品の単体のテスト。
 * 存在理由: 予期しない例外の中身を返さず、ほかは決まった状態コードになることを確かめるため。
 */
package com.example.expense.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.expense.service.ErrorRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.web.HttpRequestMethodNotSupportedException;

/** 例外の応答。 */
class ApiExceptionHandlerTest {

    private final ErrorRecorder recorder = mock(ErrorRecorder.class);

    /** 予期しない例外は番号だけを返し、ほかは決まった状態コードになることを確かめる。 */
    @Test
    void exceptionHandlerHidesUnexpectedError() {
        when(recorder.record(any())).thenReturn("id");
        ApiExceptionHandler handler = new ApiExceptionHandler(recorder);

        var unexpected = handler.handle(new IllegalStateException("secret"));
        var known = handler.handle(new HttpRequestMethodNotSupportedException("PUT"));

        assertEquals(500, unexpected.getStatusCode().value());
        assertEquals("id", unexpected.getBody().inquiryId());
        assertEquals(405, known.getStatusCode().value());
        assertNull(known.getBody());
        assertEquals(400, handler.unreadableBody().getStatusCode().value());
    }
}
