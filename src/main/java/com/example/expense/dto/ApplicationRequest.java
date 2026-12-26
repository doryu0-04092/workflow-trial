/*
 * 役割: 経費の申請(API-4)の入力の形と、型の確かめ。
 * 存在理由: 小数や文字を、整数や文字に読み替えずに受け取るため。値の範囲はサービスで確かめる。
 */
package com.example.expense.dto;

import java.math.BigInteger;

/**
 * 申請の入力。決めていない項目(申請者の番号、状態など)は、読み捨てる。
 *
 * @param amount 金額(届いた値のまま)
 * @param content 内容(届いた値のまま)
 */
// 型を Object にすると、数や真偽の値が文字に置き換わらず、届いた型のまま入る
public record ApplicationRequest(Object amount, Object content) {

    /** 金額が JSON の整数ならその値、そうでなければ(小数、指数、文字、無いなど) null。 */
    public BigInteger amountValue() {
        // JSON の整数は、大きさに応じて Integer、Long、BigInteger のどれかになる(小数と指数は Double)
        if (amount instanceof Integer || amount instanceof Long || amount instanceof BigInteger) {
            return new BigInteger(amount.toString());
        }
        return null;
    }

    /** 内容が文字ならその値、そうでなければ null。 */
    public String contentText() {
        // instanceof の後ろの名前は、型が合ったときにその型として使える変数
        return content instanceof String text ? text : null;
    }

    /** 記録などに入っても、申請の内容が出ないようにする。 */
    @Override
    public String toString() {
        return "ApplicationRequest";
    }
}
