/*
 * 役割: E2E テスト(テスト計画書の T-3)の土台。アプリが起動して、本物の PostgreSQL 18 につながることを確かめる。
 * 存在理由: 名前が IT で終わるテストは、単体のテストと分けて、verify の段で動く(maven-failsafe-plugin)。
 * つなぐ先は、環境変数 SPRING_DATASOURCE_URL などで渡す。このファイルや設定には書かない。
 */
package com.example.expense;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** アプリを起動して、つないだ DB の種類と版を確かめる。 */
// webEnvironment = RANDOM_PORT は、空いている番号の口で、サーバーを本当に起こす指定
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DatabaseConnectionIT {

    /** アプリが使う DB への接続の入口。 */
    @Autowired
    private DataSource dataSource;

    /**
     * つないだ先が PostgreSQL の 18 版であることを確かめる。
     * 接続先を渡し忘れると、メモリの上の H2 につながるので、種類の確かめで失敗になる。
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
