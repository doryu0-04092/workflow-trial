/*
 * 役割: 申請中の申請の一覧(API-6)の、1件の応答の形。
 * 存在理由: 表の形を、そのまま応答に使わないため。
 */
package com.example.expense.dto;

/**
 * 一覧の1件。
 *
 * @param id 申請の番号
 * @param applicantName 申請者の表示の名前
 * @param amount 金額(円)
 * @param content 内容
 */
public record PendingApplicationResponse(long id, String applicantName, int amount, String content) {
}
