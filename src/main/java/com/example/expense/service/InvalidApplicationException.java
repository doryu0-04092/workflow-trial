/*
 * 役割: 申請の値が正しくないことを表す例外。
 * 存在理由: どの欄が正しくないかを、受け口に伝えるため(打ち込まれた値は持たない)。
 */
package com.example.expense.service;

import java.util.List;

/** 申請の入力が正しくない。 */
public class InvalidApplicationException extends RuntimeException {

    private final List<String> fields;

    /** 正しくない欄の名前を受け取る。 */
    public InvalidApplicationException(List<String> fields) {
        super("申請の入力が正しくない");
        this.fields = List.copyOf(fields);
    }

    /** 正しくない欄の名前。 */
    public List<String> fields() {
        return fields;
    }
}
