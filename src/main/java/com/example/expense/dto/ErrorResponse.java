/*
 * 役割: エラーの応答の本文の形。
 * 存在理由: どこで出すエラーも、同じ形と同じ文にするため。打ち込まれた値は入れない。
 */
package com.example.expense.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * エラーの本文。
 *
 * @param code 記号(E-1 など)
 * @param message 文
 * @param fields 正しくない欄の名前(E-7 のときだけ)
 */
// NON_NULL は、値が無い項目を JSON に出さない指定
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(String code, String message, List<String> fields) {

    /** E-1: CSRF とみなした。 */
    public static final ErrorResponse FORGED_REQUEST =
            new ErrorResponse("E-1", "この送信は受け付けられません。", null);

    /** E-2: ログインしていない。 */
    public static final ErrorResponse LOGIN_REQUIRED = new ErrorResponse("E-2", "ログインが必要です。", null);

    /** E-3: 役割が足りない。 */
    public static final ErrorResponse ROLE_NOT_ALLOWED = new ErrorResponse("E-3", "その操作はできません。", null);

    /** E-4: 指定した申請がない。または、見る権限がない(どちらかは明かさない)。 */
    public static final ErrorResponse NOT_FOUND = new ErrorResponse("E-4", "指定した申請がありません。", null);

    /** E-5: 申請中でない申請を、承認か却下しようとした。 */
    public static final ErrorResponse NOT_PENDING =
            new ErrorResponse("E-5", "この申請は申請中ではありません。", null);

    /** E-6: 自分の申請を、承認か却下しようとした。 */
    public static final ErrorResponse OWN_APPLICATION =
            new ErrorResponse("E-6", "自分の申請は承認も却下もできません。", null);

    /** E-8: ログインに失敗した(理由にかかわらず同じ)。 */
    public static final ErrorResponse LOGIN_FAILED = new ErrorResponse("E-8", "ログインできません。", null);

    /** E-9: 要求の本文が上限を超えた。打ち込まれた値と、大きさは返さない。 */
    public static final ErrorResponse TOO_LARGE =
            new ErrorResponse("E-9", "入力が長すぎます。短くして、もう一度送ってください。", null);

    /** E-7: 入力が正しくない。 */
    public static ErrorResponse invalidInput(List<String> fields) {
        return new ErrorResponse("E-7", "入力が正しくありません。", fields);
    }
}
