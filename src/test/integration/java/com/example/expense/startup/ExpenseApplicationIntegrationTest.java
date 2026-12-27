/*
 * 役割: アプリ全体が起こせることを確かめる(T-1b)。
 * 存在理由: 部品の組み立ての失敗を、CI で見つけるため。
 */
package com.example.expense.startup;

import com.example.expense.support.UseFakeMail;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** アプリ全体の起動。 */
// @SpringBootTest はアプリ全体を起こす印。@ActiveProfiles で application-test.properties(H2)を読む
@UseFakeMail
@SpringBootTest
@ActiveProfiles("test")
class ExpenseApplicationIntegrationTest {

    /** 中身が空でも、アプリの部品の組み立てに失敗すれば、このテストは失敗になる。 */
    @Test
    void contextLoads() {
    }
}
