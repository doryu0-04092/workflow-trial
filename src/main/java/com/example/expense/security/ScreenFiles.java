/*
 * 役割: ログインなしで読める画面のファイルの一覧。
 * 存在理由: 入口の許可の設定と、ログインの状態の番号を取り出す部品が、同じ一覧を使うため。
 */
package com.example.expense.security;

/** 画面のファイルの一覧。 */
final class ScreenFiles {

    /**
     * ログインなしで読める画面のファイル(GET だけ)。置き場所ごとの指定はせず、1つずつ挙げる。
     * ファイルを足すときは、ここにも足す。挙げていないものは、守りの設定の denyAll で拒む。
     */
    static final String[] SCREEN_FILES = {
        "/",
        "/index.html",
        "/s2-my-applications.html",
        "/s3-new-application.html",
        "/s4-pending.html",
        "/s5-detail.html",
        "/css/style.css",
        "/js/common.js",
        "/js/login.js",
        "/js/my-applications.js",
        "/js/new-application.js",
        "/js/pending.js",
        "/js/detail.js",
        "/favicon.svg"
    };

    /** 値だけのクラスなので、外から作らせない。 */
    private ScreenFiles() {
    }
}
