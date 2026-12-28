/*
 * 役割: 承認者の扱い(承認と却下)の種類と、それぞれの移り先の状態や呼び名。
 * 存在理由: 承認と却下は、移り先と記録の言葉だけが違うので、1つの流れで扱えるようにするため。
 */
package com.example.expense.domain;

/** 承認か却下か。 */
public enum Decision {
    /** 承認。 */
    APPROVE("APPROVED", "承認", "POST /api/applications/{番号}/approve"),
    /** 却下。 */
    REJECT("REJECTED", "却下", "POST /api/applications/{番号}/reject");

    private final String status;

    private final String operation;

    private final String endpoint;

    /** 移り先の状態、記録に書く操作の名前、記録に書く入口の名前を受け取る。 */
    Decision(String status, String operation, String endpoint) {
        this.status = status;
        this.operation = operation;
        this.endpoint = endpoint;
    }

    /** 移り先の状態。 */
    public String status() {
        return status;
    }

    /** 記録に書く操作の名前。 */
    public String operation() {
        return operation;
    }

    /** 記録に書く入口の名前(送られた番号の文字は入れない)。 */
    public String endpoint() {
        return endpoint;
    }
}
