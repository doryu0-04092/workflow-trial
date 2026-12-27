/*
 * 役割: 「このテストは偽の部品を使う」という印。
 * 存在理由: 差し替えを1か所(FakeMailConfig)にまとめ、アプリを起動するテストがすべて通ることを検索で確かめられるようにするため。
 */
package com.example.expense.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Import;

/** メール送信を偽の部品に差し替える。 */
// @interface は、印(アノテーション)を自分で作る書き方。@Import を付けると、この印で設定が読み込まれる
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Import(FakeMailConfig.class)
public @interface UseFakeMail {
}
