/*
 * 役割: 申請の受け口から本物のサービスまでをつないで確かめる(T-1b)。リポジトリは偽物にする。
 * 存在理由: 長さの数え方(コードポイント)と、見せない申請の応答を、部品をつないだ形で確かめるため。
 */
package com.example.expense.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.controller.ApplicationController;
import com.example.expense.dto.ApplicationRequest;
import com.example.expense.dto.ErrorResponse;
import com.example.expense.dto.LoginUser;
import com.example.expense.dto.Role;
import com.example.expense.entity.Application;
import com.example.expense.repository.ApplicationRepository;
import com.example.expense.service.ApplicationService;
import com.example.expense.service.InvalidApplicationException;
import com.example.expense.service.NotificationService;
import com.example.expense.service.OperationLog;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionOperations;

/** 申請の受け口とサービス。 */
class ApplicationControllerIntegrationTest {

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

    /** ない申請と読めない番号は、同じ 404 になることを確かめる。 */
    @Test
    void hiddenDetailIsNotFound() {
        for (String id : new String[] {"1", "abc"}) {
            ResponseEntity<Object> response = controller.detail(user, id);
            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertEquals(ErrorResponse.NOT_FOUND, response.getBody());
        }
    }
}
