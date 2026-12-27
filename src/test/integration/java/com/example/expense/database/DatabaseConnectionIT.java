/*
 * 役割: 結合のテスト(T-1b。本物の PostgreSQL を使う)の土台。アプリが起動して、本物の PostgreSQL 18 につながることを確かめる。
 * 存在理由: 名前が IT で終わるテストは、H2 を使うテストと分けて、verify の段で動く(maven-failsafe-plugin)。
 * つなぐ先は、環境変数(E2E_DB_URL など)で渡す。値は、このファイルや設定には書かない。
 */
package com.example.expense.database;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.expense.support.UseFakeMail;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** アプリを起動して、つないだ DB の種類と版を確かめる。 */
// webEnvironment = RANDOM_PORT は、空いている番号の口で、サーバーを本当に起こす指定
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// application-e2e.properties(つなぐ先を環境変数から読む指定)を使う
@ActiveProfiles("e2e")
class DatabaseConnectionIT {

    /** アプリが使う DB への接続の入口。 */
    @Autowired
    private DataSource dataSource;

    /**
     * つないだ先が PostgreSQL の 18 版であることを確かめる。
     * 接続先の環境変数を渡し忘れると、起動に失敗して、テストは失敗になる。
     */
    @Test
    void connectsToPostgresql18() throws SQLException {
        // try の () に書いた接続は、抜けるときに自動で閉じる
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();

            assertEquals("PostgreSQL", metaData.getDatabaseProductName());
            assertEquals(18, metaData.getDatabaseMajorVersion());
        }
    }
}
