/*
 * 役割: URL の申請の番号の読み方。
 * 存在理由: 受け口と操作の記録が、同じ読み方を使うため。
 */
package com.example.expense.domain;

/** 申請の番号。 */
public final class ApplicationNumber {

    /** 静的メソッドだけのクラスなので、外から作らせない。 */
    private ApplicationNumber() {
    }

    /**
     * URL の申請の番号を読む。半角の数字(前に - が付いてもよい)で、long に収まるときだけ値を返し、
     * それ以外は null。
     */
    public static Long parse(String text) {
        if (!text.matches("-?[0-9]+")) {
            return null;
        }
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
