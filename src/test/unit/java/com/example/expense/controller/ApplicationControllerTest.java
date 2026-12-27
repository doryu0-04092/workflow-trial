/*
 * 役割: 申請の受け口の単体のテスト。サービスは本物を使い、リポジトリを偽物にする。
 * 存在理由: 入力の受け渡し、応答の形、長さの数え方(コードポイント)、呼んだ先が失敗したときの動きを確かめるため。
 */
package com.example.expense.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.dto.ApplicationRequest;
import com.example.expense.dto.ErrorResponse;
import com.example.expense.dto.LoginUser;
import com.example.expense.dto.Role;
import com.example.expense.entity.Application;
import com.example.expense.repository.ApplicationRepository;
import com.example.expense.service.ApplicationService;
import com.example.expense.service.HandlingRefusedException;
import com.example.expense.service.InvalidApplicationException;
import com.example.expense.service.NotificationService;
import com.example.expense.service.OperationLog;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionOperations;

/** 申請の受け口。 */
class ApplicationControllerTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    private final ApplicationRepository repository = mock(ApplicationRepository.class);

    private final ApplicationController controller =
            new ApplicationController(
                    new ApplicationService(repository, mock(OperationLog.class), Clock.systemUTC(),
                            mock(NotificationService.class), TransactionOperations.withoutTransaction()));

    private final LoginUser user = new LoginUser(1, "n", "表示", List.of(Role.APPLICANT));

    /** 200文字(コードポイント)の内容が、リポジトリまで渡ることを確かめる。 */
    @Test
    void contentOf200CodePointsIsPassed() {
        // 本物のリポジトリは番号を書き込むが、偽物は書き込まないので、ここでは書き込みで止める
        when(repository.insert(any(Application.class))).thenThrow(new IllegalStateException("stop"));

        assertThrows(IllegalStateException.class,
                () -> controller.apply(user, new ApplicationRequest(1, WIDE.repeat(200))));

        verify(repository).insert(any(Application.class));
    }

    /** 201文字(コードポイント)の内容は、書き込まずに E-7 の欄になることを確かめる。 */
    @Test
    void contentOf201CodePointsIsRejected() {
        InvalidApplicationException error = assertThrows(InvalidApplicationException.class,
                () -> controller.apply(user, new ApplicationRequest(1, WIDE.repeat(201))));

        assertEquals(List.of("content"), error.fields());
        ResponseEntity<ErrorResponse> response = controller.invalidApplication(error);
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(ErrorResponse.invalidInput(List.of("content")), response.getBody());
        verifyNoInteractions(repository);
    }

    /** 読めない本文は、両方の欄の E-7 になることを確かめる。 */
    @Test
    void unreadableBodyIsInvalidInput() {
        ResponseEntity<ErrorResponse> response = controller.unreadableBody();

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(ErrorResponse.invalidInput(List.of("amount", "content")), response.getBody());
    }

    /** ない申請と読めない番号は、同じ 404 になることを確かめる。 */
    @Test
    void hiddenDetailIsNotFound() {
        for (String id : new String[] {"1", "abc"}) {
            ResponseEntity<Object> response = controller.detail(user, id);
            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertEquals(ErrorResponse.NOT_FOUND, response.getBody());
        }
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
