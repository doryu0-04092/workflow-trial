/*
 * 役割: 承認か却下ができないことを表す例外(E-4、E-5、E-6)。
 * 存在理由: どの場合かを、HTTP を知らない形で、受け口に伝えるため。
 */
package com.example.expense.service;

/** 承認も却下もできない。 */
public class HandlingRefusedException extends RuntimeException {

    /** できない理由。 */
    public enum Reason {
        /** ないか、見る権限がない(E-4)。 */
        NOT_FOUND,
        /** 見えるが、申請中でない(E-5)。 */
        NOT_PENDING,
        /** 見えるが、自分の申請(E-6)。 */
        OWN_APPLICATION
    }

    private final Reason reason;

    /** 理由を受け取る。 */
    public HandlingRefusedException(Reason reason) {
        super("承認も却下もできない");
        this.reason = reason;
    }

    /** できない理由。 */
    public Reason reason() {
        return reason;
    }
}
