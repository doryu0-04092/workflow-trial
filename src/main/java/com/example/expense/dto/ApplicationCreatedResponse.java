/*
 * 役割: 経費の申請(API-4)の応答の形。
 * 存在理由: 表の形を、そのまま応答に使わないため。
 */
package com.example.expense.dto;

/**
 * できた申請。
 *
 * @param id 申請の番号
 * @param amount 金額(円)
 * @param content 内容
 * @param status 申請の状態
 */
public record ApplicationCreatedResponse(long id, int amount, String content, String status) {
}
