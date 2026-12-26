/*
 * 役割: 内部でのエラーの処理の回し先(/error)。
 * 存在理由: 部品が既定で返すエラーの本文(内部の情報を含みうる)を使わないため。
 */
package com.example.expense.controller;

import com.example.expense.dto.InquiryResponse;
import com.example.expense.service.ErrorRecorder;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** エラーの回し先。外から呼ぶことは、Spring Security の設定が拒む。 */
// ErrorController を実装した部品があると、部品が用意するエラーの受け口は作られない
@RestController
public class ErrorPageController implements ErrorController {

    private final ErrorRecorder errorRecorder;

    /** エラーを記録する部品を受け取る。 */
    public ErrorPageController(ErrorRecorder errorRecorder) {
        this.errorRecorder = errorRecorder;
    }

    /** 400 番台は状態コードだけを、それ以外は問い合わせ番号を返す。 */
    @RequestMapping("/error")
    public ResponseEntity<InquiryResponse> error(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        // instanceof の後ろの名前は、型が合ったときにその型として使える変数
        int status = code instanceof Integer number ? number : 500;
        if (status < 500) {
            return ResponseEntity.status(status).build();
        }
        Object error = request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
        return ResponseEntity.status(status)
                .body(new InquiryResponse(errorRecorder.record((Throwable) error)));
    }
}
