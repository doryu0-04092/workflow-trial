/*
 * 役割: 結合のテスト(T-1b。本物の PostgreSQL を使う)の「表の作り」のうち、申請の表の分。本物の PostgreSQL に直接書き込む。
 * 存在理由: applications の列と制約がテーブル定義書のとおりで、空白とみなす範囲がアプリの確かめと同じことを確かめるため。
 */
package com.example.expense.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.expense.dto.InputRules;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 申請の表の作り。 */
class ApplicationSchemaIT {

    private static final String URL = System.getenv("E2E_DB_URL");

    private static final String USERNAME = System.getenv("E2E_DB_USERNAME");

    private static final String PASSWORD = System.getenv("E2E_DB_PASSWORD");

    /** 2つ分の大きさを使う文字(サロゲートペア)。PostgreSQL は1文字と数える。 */
    private static final String WIDE = "\uD842\uDFB7";

    private static final String INSERT = """
            INSERT INTO applications (applicant_id, amount, content, status, handled_by, handled_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    private Connection connection;

    private long userId;

    /** 表を作る道具を、アプリを起こさずに動かす。 */
    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(URL, USERNAME, PASSWORD).load().migrate();
    }

    /** テストごとに、データベースにつなぎ、利用する人を1人入れる。 */
    @BeforeEach
    void connect() throws SQLException {
        connection = DriverManager.getConnection(URL, USERNAME, PASSWORD);
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO users (login_name, display_name, email, password_hash, is_applicant, is_approver)
                VALUES (?, 'd', 'a@example.com', 'h', true, true) RETURNING id
                """)) {
            statement.setString(1, "a-" + UUID.randomUUID());
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                userId = rows.getLong(1);
            }
        }
    }

    /** つないだ接続を閉じる。 */
    @AfterEach
    void close() throws SQLException {
        connection.close();
    }

    /** 合う値の並び(申請中)。 */
    private Object[] application() {
        return new Object[] {userId, 100, "内容", "PENDING", null, null};
    }

    /** 合う値のうち、指定の1か所だけを差し替える。 */
    private Object[] application(int column, Object value) {
        Object[] values = application();
        values[column] = value;
        return values;
    }

    /** 値を順に差し込んで、1行入れる。 */
    private void insert(Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            statement.executeUpdate();
        }
    }

    /** 失敗して、指定の SQLState になることを確かめる(制約が拒んだことの見分け)。 */
    private void assertRejected(String state, Object... values) {
        SQLException error = assertThrows(SQLException.class, () -> insert(values));
        assertEquals(state, error.getSQLState(), error.getMessage());
    }

    /** 列の名前、型、長さ、空を許すかが、テーブル定義書のとおりであることを確かめる。 */
    @Test
    void columns() throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT column_name, data_type, character_maximum_length, is_nullable
                FROM information_schema.columns WHERE table_name = 'applications' ORDER BY ordinal_position
                """); ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                columns.add(rows.getString(1) + " " + rows.getString(2) + " " + rows.getString(3) + " "
                        + rows.getString(4));
            }
        }
        assertEquals(List.of(
                "id bigint null NO",
                "applicant_id bigint null NO",
                "amount integer null NO",
                "content character varying 200 NO",
                "status text null NO",
                "handled_by bigint null YES",
                "handled_at timestamp with time zone null YES"), columns);
    }

    /** 合う値と、境界の値が入ることを確かめる。 */
    @Test
    void acceptsValidValues() throws SQLException {
        insert(application(1, 1));
        insert(application(1, 1_000_000));
        insert(application(2, "a".repeat(200)));
        insert(application(2, WIDE.repeat(200)));
        for (String status : new String[] {"APPROVED", "REJECTED"}) {
            insert(userId, 1, "a", status, userId, OffsetDateTime.now());
        }
    }

    /** 範囲の外、長さ超過、必須、結び付き、状態と扱った承認者の組み合わせを拒むことを確かめる。 */
    @Test
    void rejectsInvalidValues() {
        assertRejected("23514", application(1, 0));
        assertRejected("23514", application(1, 1_000_001));
        assertRejected("23514", application(1, -1));
        assertRejected("22001", application(2, "a".repeat(201)));
        assertRejected("22001", application(2, WIDE.repeat(201)));
        assertRejected("23514", application(2, ""));
        for (int column = 0; column <= 3; column++) {
            assertRejected("23502", application(column, null));
        }
        assertRejected("23503", application(0, -1L));
        assertRejected("23514", application(3, "OTHER"));
        assertRejected("23514", application(4, userId));
        assertRejected("23514", application(5, OffsetDateTime.now()));
        for (String status : new String[] {"APPROVED", "REJECTED"}) {
            assertRejected("23514", userId, 1, "a", status, null, null);
            assertRejected("23514", userId, 1, "a", status, userId, null);
            assertRejected("23514", userId, 1, "a", status, null, OffsetDateTime.now());
            assertRejected("23503", userId, 1, "a", status, -1L, OffsetDateTime.now());
        }
    }

    /**
     * 空白の範囲が、アプリの確かめ(InputRules.isBlank)とデータベースの制約で同じことを確かめる。
     * 空白とみなす文字は1つずつ拒まれ、それ以外の文字(1つ分の大きさの全部)はすべて入る。
     */
    @Test
    void blankRangeMatchesApplication() throws SQLException {
        StringBuilder spaces = new StringBuilder();
        List<String> others = new ArrayList<>();
        // 0 は NUL で、PostgreSQL の文字の列に入れられない。サロゲートは、片方だけでは文字にならない
        for (int codePoint = 1; codePoint <= Character.MAX_VALUE; codePoint++) {
            if (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
                continue;
            }
            String value = Character.toString(codePoint);
            if (InputRules.isBlank(value)) {
                spaces.append(value);
                assertRejected("23514", application(2, value));
            } else {
                others.add(value);
            }
        }
        assertRejected("23514", application(2, spaces.toString()));
        insert(application(2, spaces + "a"));

        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
            for (String value : others) {
                statement.setObject(1, userId);
                statement.setObject(2, 1);
                statement.setString(3, value);
                statement.setString(4, "PENDING");
                statement.setObject(5, null);
                statement.setObject(6, null);
                statement.addBatch();
            }
            // 1つでも拒まれれば、ここで例外になる
            assertEquals(others.size(), statement.executeBatch().length);
        } finally {
            // 大量の行は残さない
            connection.rollback();
        }
    }
}
