/*
 * 役割: 起動のクラスの単体のテスト。
 * 存在理由: メソッドを持つクラスすべてに単体のテストを入れる決まり(テスト計画書の T-1)のため。
 */
package com.example.expense;

import static org.mockito.Mockito.mockStatic;

import com.example.expense.support.UseFakeMail;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** アプリ全体が起こせることと、main が起動を呼ぶことを確かめる。 */
// @SpringBootTest はアプリ全体を起こす印。@ActiveProfiles で application-test.properties(H2)を読む
@UseFakeMail
@SpringBootTest
@ActiveProfiles("test")
class ExpenseApplicationTest {

    /** 中身が空でも、アプリの部品の組み立てに失敗すれば、このテストは失敗になる。 */
    @Test
    void contextLoads() {
    }

    /** main が、このクラスと引数を渡して起動を呼ぶことを確かめる。 */
    @Test
    void mainRunsApplication() {
        String[] args = {"--server.port=0"};

        // 静的メソッドを一時的に偽物に差し替える(本当には起動しない)。try を抜けると元に戻る
        try (MockedStatic<SpringApplication> spring = mockStatic(SpringApplication.class)) {
            ExpenseApplication.main(args);

            spring.verify(() -> SpringApplication.run(ExpenseApplication.class, args));
        }
    }
}
