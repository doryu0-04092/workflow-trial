/*
 * 役割: ログインしている人の情報。ログインの状態に保存する。
 * 存在理由: ログインの状態に、パスワードもそのハッシュも入れないため(入れる欄を持たない形にする)。
 */
package com.example.expense.domain;

import java.io.Serializable;
import java.security.Principal;
import java.util.List;

/**
 * ログインしている人。
 *
 * @param id 利用する人の番号
 * @param loginName ログインの名前
 * @param displayName 表示の名前
 * @param roles 役割
 */
// Principal は「認証された人」を表す Java の約束。Spring Session は getName の値を PRINCIPAL_NAME の列に入れる
public record LoginUser(long id, String loginName, String displayName, List<Role> roles)
        implements Principal, Serializable {

    /** 認証された人の名前として、ログインの名前を返す。 */
    @Override
    public String getName() {
        return loginName;
    }
}
