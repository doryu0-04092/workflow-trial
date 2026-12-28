/*
 * 役割: 今の時刻を知る部品の用意。
 * 存在理由: 時刻を使う部品が同じ時計を受け取り、テストで差し替えられるようにするため。
 */
package com.example.expense.startup;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 時計の用意。 */
// @Configuration は部品の用意を書くクラスの印。@Bean の付いたメソッドの戻り値が部品になる
@Configuration
public class ClockConfig {

    /** 今の時刻を知る部品。テストで時計を差し替えられるようにする。 */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
