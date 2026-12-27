/*
 * 役割: 利用する人の一覧がなくても、ジョブが起動して終わることを確かめる(T-1b)。
 * 存在理由: ジョブには一覧を渡さないため。単体と結合のテスト用の設定(空の一覧がある)は読まない。
 */
package com.example.expense.startup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.config.UserRegistrationRunner;
import com.example.expense.support.UseFakeMail;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.web.context.WebApplicationContext;

/** 一覧のないジョブの起動。 */
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, args = {
    "--spring.profiles.active=job",
    "--spring.datasource.url=jdbc:h2:mem:joblist;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"})
class JobWithoutUserListIntegrationTest {

    @Autowired
    private ApplicationContext context;

    /** 起動できて、サーバーを立てない指定が読まれ、登録の呼び出しがないことを確かめる。 */
    @Test
    void startsAndFinishes() {
        // テストの枠組みは起動の型を自分で決めるので、本番の指定と同じ型(NONE)で起こし、本番の指定が読まれたことも確かめる
        assertFalse(context instanceof WebApplicationContext);
        assertEquals("none", context.getEnvironment().getProperty("spring.main.web-application-type"));
        assertTrue(context.getBeansOfType(UserRegistrationRunner.class).isEmpty());
    }
}
