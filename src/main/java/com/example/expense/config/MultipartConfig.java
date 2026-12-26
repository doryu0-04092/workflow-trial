/*
 * 役割: 本文が multipart(ファイルを送る形式)のときの読み取りの設定。
 * 存在理由: 承認と却下は本文を使わないと決めている。部品の初めの形では、受け口に渡す前に本文を読み分けるため、
 * 形の壊れた本文で予期しないエラー(500)になる。承認と却下では読み分けをせず、本文を無視するため。
 */
package com.example.expense.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.multipart.MultipartResolver;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

/** multipart の読み取り。 */
@Configuration
public class MultipartConfig {

    /** 承認と却下を除いて、部品の初めの形のまま読み分ける。部品は、この名前(multipartResolver)で探す。 */
    @Bean
    public MultipartResolver multipartResolver() {
        // { } を続けると、そのクラスの一部のメソッドだけを置き換えた部品をその場で作れる(無名クラス)
        return new StandardServletMultipartResolver() {
            @Override
            public boolean isMultipart(HttpServletRequest request) {
                return !RestrictedEndpoints.DECISION.matches(request) && super.isMultipart(request);
            }
        };
    }
}
