/*
 * 役割: 利用する人の役割の名前。
 * 存在理由: API の応答と、利用する人の一覧で、同じ名前を使うため。
 */
package com.example.expense.domain;

/** 役割。名前がそのまま API と一覧の値になる。 */
public enum Role {
    /** 申請者。 */
    APPLICANT,
    /** 承認者。 */
    APPROVER
}
