/*
 * 役割: 申請の受け口の単体のテスト。サービスは偽物にする。
 * 存在理由: 読めない本文と、扱えない理由ごとの応答の形を確かめるため。
 */
package com.example.expense.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import com.example.expense.dto.ErrorResponse;
import com.example.expense.service.ApplicationService;
import com.example.expense.service.HandlingRefusedException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** 申請の受け口。 */
class ApplicationControllerTest {

    private final ApplicationController controller = new ApplicationController(mock(ApplicationService.class));

    /** 読めない本文は、両方の欄の E-7 になることを確かめる。 */
    @Test
    void unreadableBodyIsInvalidInput() {
        ResponseEntity<ErrorResponse> response = controller.unreadableBody();

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(ErrorResponse.invalidInput(List.of("amount", "content")), response.getBody());
    }

    /** 扱えない理由ごとに、E-4(404)、E-5(409)、E-6(403)の応答になることを確かめる。 */
    @Test
    void refusalReasonsBecomeDecidedResponses() {
        assertRefusal(HandlingRefusedException.Reason.NOT_FOUND, HttpStatus.NOT_FOUND, ErrorResponse.NOT_FOUND);
        assertRefusal(HandlingRefusedException.Reason.NOT_PENDING, HttpStatus.CONFLICT, ErrorResponse.NOT_PENDING);
        assertRefusal(HandlingRefusedException.Reason.OWN_APPLICATION, HttpStatus.FORBIDDEN,
                ErrorResponse.OWN_APPLICATION);
    }

    /** 理由に対する状態コードと本文を確かめる。 */
    private void assertRefusal(HandlingRefusedException.Reason reason, HttpStatus status, ErrorResponse body) {
        ResponseEntity<ErrorResponse> response = controller.handlingRefused(new HandlingRefusedException(reason));
        assertEquals(status, response.getStatusCode());
        assertEquals(body, response.getBody());
    }
}
