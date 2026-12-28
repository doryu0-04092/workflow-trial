/*
 * 役割: テストで使う利用する人とパスワードを、テストが動くときに作る。
 * 存在理由: 実際のパスワードやメールアドレスを、コードに書かないため。
 */
package com.example.expense.support;

import com.example.expense.entity.UserAccount;
import com.example.expense.password.PasswordHashing;
import java.util.UUID;

/** テスト用の利用する人を作る部品。 */
public final class TestUsers {

    /** 静的メソッドだけの部品なので、外から作らせない。 */
    private TestUsers() {
    }

    /** ほかのテストと重ならない名前を作る。 */
    public static String uniqueName() {
        return "user-" + UUID.randomUUID();
    }

    /** その場限りのパスワードを作る。 */
    public static String newPassword() {
        return "pw-" + UUID.randomUUID();
    }

    /** 申請者の役割を持つ人を作る。メールアドレスは、例のドメインを使う。 */
    public static UserAccount applicant(String loginName, String password) {
        return account(loginName, password, true, false);
    }

    /** 役割を指定して作る。 */
    public static UserAccount account(String loginName, String password, boolean applicant, boolean approver) {
        return new UserAccount(null, loginName, "表示の名前 " + loginName, loginName + "@example.com",
                PasswordHashing.argon2().encode(password), applicant, approver, 0, null);
    }
}
