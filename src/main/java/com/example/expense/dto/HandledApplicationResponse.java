/*
 * 役割: 承認(API-8)と却下(API-9)の応答の形。
 * 存在理由: 表の形を、そのまま応答に使わないため。
 */
package com.example.expense.dto;

/**
 * 扱った申請。
 *
 * @param id 申請の番号
 * @param status 扱ったあとの状態(APPROVED か REJECTED)
 */
public record HandledApplicationResponse(long id, String status) {
}
