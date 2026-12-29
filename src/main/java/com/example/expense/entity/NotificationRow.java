/*
 * 役割: 知らせを送るために読み出す1行の形(知らせ、申請、利用する人の表を合わせて読む)。
 * 存在理由: 知らせは本文を持たないので、送るときに申請と利用する人から作るため。
 */
package com.example.expense.entity;

import java.time.Instant;

/**
 * 送る知らせ。
 *
 * @param applicationId 申請の番号
 * @param amount 金額(円)
 * @param content 内容
 * @param result 結果(APPROVED、REJECTED)
 * @param applicantId 申請者の番号
 * @param applicantName 申請者の表示の名前
 * @param approverId 扱った承認者の番号
 * @param approverName 扱った承認者の表示の名前
 * @param handledAt 扱った日時
 */
public record NotificationRow(
        long applicationId,
        int amount,
        String content,
        String result,
        long applicantId,
        String applicantName,
        long approverId,
        String approverName,
        Instant handledAt) {
}
