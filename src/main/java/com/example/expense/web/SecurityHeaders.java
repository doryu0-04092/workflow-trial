/*
 * 役割: 応答に付けるセキュリティヘッダーの値。
 * 存在理由: 守りの設定と、本文の大きさのフィルターが、同じ値を使うため。
 */
package com.example.expense.web;

/** セキュリティヘッダーの値。 */
public final class SecurityHeaders {

    /** 読み込んでよいものを、自分のサイトのものに絞る指定。 */
    public static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'";

    /** 値だけのクラスなので、外から作らせない。 */
    private SecurityHeaders() {
    }
}
