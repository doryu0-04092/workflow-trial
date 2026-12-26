/*
 * 役割: メールを送った結果。
 * 存在理由: 送れたか、送れなければ記録に書いてよい状態コードと種類だけを、呼んだ側に返すため。
 */
package com.example.expense.mail;

/**
 * 送った結果。送信のサービスが返すエラーの文は、値が含まれることがあるので持たない。
 *
 * @param sent 送れたなら true
 * @param statusCode 送信のサービスが返した状態コード(ないときは null)
 * @param errorType 送れなかった理由の種類(送れたときは null)
 */
public record SendResult(boolean sent, Integer statusCode, String errorType) {

    /** 送れた。 */
    public static SendResult success() {
        return new SendResult(true, null, null);
    }

    /** 送れなかった。 */
    public static SendResult failure(Integer statusCode, String errorType) {
        return new SendResult(false, statusCode, errorType);
    }
}
