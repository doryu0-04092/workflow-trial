/*
 * 役割: 受け口の中で起きた例外を、応答に変える。
 * 存在理由: 予期しないエラーで内部の情報を出さず、問い合わせ番号だけを返すため。
 */
package com.example.expense.controller;

import com.example.expense.dto.InquiryResponse;
import com.example.expense.service.ErrorRecorder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 例外の応答。 */
// @RestControllerAdvice は、すべての受け口の例外をまとめて扱う印
@RestControllerAdvice
public class ApiExceptionHandler {

    private final ErrorRecorder errorRecorder;

    /** エラーを記録する部品を受け取る。 */
    public ApiExceptionHandler(ErrorRecorder errorRecorder) {
        this.errorRecorder = errorRecorder;
    }

    /** 本文を読めない要求は、400 だけを返す(読めなかった中身は返さず、記録もしない)。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Void> unreadableBody() {
        return ResponseEntity.badRequest().build();
    }

    /** 部品が状態コードを決めている例外(415 など)はその番号を、ほかは予期しないエラーを返す。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<InquiryResponse> handle(Exception error) {
        // instanceof の後ろの名前は、型が合ったときにその型として使える変数
        if (error instanceof ErrorResponse known) {
            return ResponseEntity.status(known.getStatusCode()).build();
        }
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new InquiryResponse(errorRecorder.record(error)));
    }
}
