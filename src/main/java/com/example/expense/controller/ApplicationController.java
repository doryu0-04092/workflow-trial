/*
 * 役割: 経費の申請(API-4)、自分の申請の一覧(API-5)、申請の詳細(API-7)の受け口。
 * 存在理由: HTTP の受け渡し(入力の形の確認、サービスの呼び出し、応答の形)をまとめる。
 */
package com.example.expense.controller;

import com.example.expense.dto.ApplicationCreatedResponse;
import com.example.expense.dto.ApplicationRequest;
import com.example.expense.dto.ApplicationSummaryResponse;
import com.example.expense.dto.ErrorResponse;
import com.example.expense.dto.InputRules;
import com.example.expense.dto.LoginUser;
import com.example.expense.service.ApplicationService;
import com.example.expense.service.InvalidApplicationException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 経費の申請の API。 */
@RestController
public class ApplicationController {

    private final ApplicationService applicationService;

    /** 申請のサービスを受け取る。 */
    public ApplicationController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    /** 申請する。 */
    @PostMapping("/api/applications")
    public ResponseEntity<ApplicationCreatedResponse> apply(
            @AuthenticationPrincipal LoginUser user, @RequestBody ApplicationRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(applicationService.apply(user, body.amountValue(), body.contentText()));
    }

    /** 自分の申請の一覧。 */
    @GetMapping("/api/applications/mine")
    public List<ApplicationSummaryResponse> mine(@AuthenticationPrincipal LoginUser user) {
        return applicationService.mine(user);
    }

    /** 申請の詳細。見えないときは E-4。 */
    // {id} は文字のまま受け取る。数として読めない番号も、同じ「ない」にするため
    @GetMapping("/api/applications/{id}")
    public ResponseEntity<Object> detail(@AuthenticationPrincipal LoginUser user, @PathVariable("id") String id) {
        // map と orElseGet で、ある場合とない場合の応答を作り分ける
        return applicationService.detail(user, InputRules.applicationNumber(id))
                .<ResponseEntity<Object>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(ErrorResponse.NOT_FOUND));
    }

    /** 本文が JSON として読めないか、null か、項目の組でないときは、E-7(欄は両方)。読めなかった中身は返さない。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableBody() {
        return ResponseEntity.badRequest().body(ErrorResponse.invalidInput(List.of("amount", "content")));
    }

    /** 値が正しくないときは、E-7(正しくない欄の名前だけ)。 */
    @ExceptionHandler(InvalidApplicationException.class)
    public ResponseEntity<ErrorResponse> invalidApplication(InvalidApplicationException error) {
        return ResponseEntity.badRequest().body(ErrorResponse.invalidInput(error.fields()));
    }
}
