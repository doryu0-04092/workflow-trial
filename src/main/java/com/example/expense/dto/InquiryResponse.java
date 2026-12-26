/*
 * 役割: 予期しないエラーの応答の本文の形。
 * 存在理由: 内部の情報を出さず、問い合わせ番号だけを返すため。
 */
package com.example.expense.dto;

/**
 * 予期しないエラーの本文。
 *
 * @param inquiryId 問い合わせ番号
 */
public record InquiryResponse(String inquiryId) {
}
