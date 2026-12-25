/*
 * 役割: 合言葉の受け取り(API-10)の応答の形。
 * 存在理由: 画面のプログラムに、合言葉と、付けるヘッダーの名前を渡すため。
 */
package com.example.expense.dto;

/**
 * 合言葉。
 *
 * @param token 合言葉の値
 * @param headerName 送るときのヘッダーの名前
 */
public record CsrfTokenResponse(String token, String headerName) {
}
