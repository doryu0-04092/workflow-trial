/*
 * 役割: エラーの行き先の受け口の単体のテスト。
 * 存在理由: 状態コードを保つことと、500 番台だけを記録して問い合わせ番号を返すことを確かめるため。
 */
package com.example.expense.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.service.ErrorRecorder;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** エラーの行き先。 */
class ErrorPageControllerTest {

    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private final ErrorRecorder recorder = mock(ErrorRecorder.class);

    /** 400 番台は、本文も記録もなしで状態コードを保つことを確かめる。 */
    @Test
    void errorPageKeepsClientStatusWithoutBody() {
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 400);

        var result = new ErrorPageController(recorder).error(request);

        assertEquals(400, result.getStatusCode().value());
        assertNull(result.getBody());
        verifyNoInteractions(recorder);
    }

    /** 500 番台は、記録して問い合わせ番号を返すことを確かめる。 */
    @Test
    void errorPageReturnsInquiryNumberForServerError() {
        IllegalStateException error = new IllegalStateException();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 503);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, error);
        when(recorder.record(error)).thenReturn("id");

        var result = new ErrorPageController(recorder).error(request);

        assertEquals(503, result.getStatusCode().value());
        assertEquals("id", result.getBody().inquiryId());
    }

    /** 状態コードがないときは、500 として扱うことを確かめる。 */
    @Test
    void errorPageWithoutStatusIsServerError() {
        when(recorder.record(null)).thenReturn("id");

        var result = new ErrorPageController(recorder).error(request);

        assertEquals(500, result.getStatusCode().value());
        assertEquals("id", result.getBody().inquiryId());
    }
}
