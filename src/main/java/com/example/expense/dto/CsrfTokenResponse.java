/*
 * 役割: CSRF トークンの受け取り(API-10)の応答の形。
 * 存在理由: 画面のプログラムに、CSRF トークンと、付けるヘッダーの名前を渡すため。
 */
package com.example.expense.dto;

/**
 * CSRF トークン。
 *
 * @param token CSRF トークンの値
 * @param headerName 送るときのヘッダーの名前
 */
public record CsrfTokenResponse(String token, String headerName) {
}
