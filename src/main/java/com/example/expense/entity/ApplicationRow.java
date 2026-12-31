/*
 * 役割: 読み出した申請の1行の形(表示の名前を、users の表から合わせて読む)。
 * 存在理由: データベースの形を、API の応答の形と分けるため。
 */
package com.example.expense.entity;

import java.time.Instant;

/**
 * 読み出した申請。
 *
 * @param id 申請の番号
 * @param applicantName 申請者の表示の名前
 * @param amount 金額(円)
 * @param content 内容
 * @param status 申請の状態(PENDING、APPROVED、REJECTED)
 * @param handledByName 扱った承認者の表示の名前(申請中は null)
 * @param handledAt 扱った日時(申請中は null)
 * @param appliedAt 申請した日時(残っていない申請は null)
 */
public record ApplicationRow(
        long id,
        String applicantName,
        int amount,
        String content,
        String status,
        String handledByName,
        Instant handledAt,
        Instant appliedAt) {
}
