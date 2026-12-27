/*
 * 役割: アプリを起動するテストの共通の設定。メール送信を偽の部品に差し替える。
 * 存在理由: 手元の環境に有効にする設定と本物の鍵があっても、テストで本物のメールを送らないようにするため。
 * 部品の自動の探索に拾われないように、@Configuration は付けず、UseFakeMail などから読み込む。
 */
package com.example.expense.support;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 偽の部品の用意。 */
public class FakeMailConfig {

    /** 本番の部品より優先して使う偽の部品。 */
    @Bean
    @Primary
    public FakeMailSender fakeMailSender() {
        return new FakeMailSender();
    }
}
