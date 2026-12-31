/*
 * 役割: 申請の詳細(API-7)の応答の形。
 * 存在理由: 表の形を、そのまま応答に使わないため。
 */
package com.example.expense.dto;

import java.time.Instant;

/**
 * 申請の詳細。申請中は、扱った承認者の名前と日時を null にする(項目は置く)。
 * 申請した日時が残っていない申請は、申請した日時を null にする(項目は置く)。
 *
 * @param id 申請の番号
 * @param applicantName 申請者の表示の名前
 * @param amount 金額(円)
 * @param content 内容
 * @param status 申請の状態
 * @param handledByName 扱った承認者の表示の名前
 * @param handledAt 扱った日時(ISO 8601 の UTC の文字になる)
 * @param appliedAt 申請した日時(ISO 8601 の UTC の文字になる)
 */
public record ApplicationDetailResponse(
        long id,
        String applicantName,
        int amount,
        String content,
        String status,
        String handledByName,
        Instant handledAt,
        Instant appliedAt) {
}
