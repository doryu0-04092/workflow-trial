/*
 * 役割: 利用する人の一覧が使えないので、起動を止める、という例外。
 * 存在理由: 一覧の中身が記録に出ないように、原因の例外(文に中身が含まれることがある)をつながない形にするため。
 */
package com.example.expense.service;

/** 一覧が使えない。文には、何番目のどの項目かだけを書く。 */
public class UserListException extends IllegalStateException {

    public UserListException(String message) {
        super(message);
    }
}
