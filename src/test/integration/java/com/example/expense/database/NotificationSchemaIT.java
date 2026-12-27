/*
 * 役割: 結合のテスト(T-1b。本物の PostgreSQL を使う)の「表の作り」のうち、知らせの表の分。本物の PostgreSQL に直接書き込む。
 * 存在理由: notifications の列と制約がテーブル定義書のとおりであることを確かめるため。
 */
package com.example.expense.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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

/** 知らせの表の作り。 */
class NotificationSchemaIT {

    private static final String URL = System.getenv("E2E_DB_URL");

    private static final String USERNAME = System.getenv("E2E_DB_USERNAME");

    private static final String PASSWORD = System.getenv("E2E_DB_PASSWORD");

    private static final String INSERT = """
            INSERT INTO notifications (application_id, status, send_count, next_send_at) VALUES (?, ?, ?, ?)
            """;

    private Connection connection;

    private long userId;

    private long applicationId;

    /** 表を作る道具を、アプリを起こさずに動かす。 */
    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(URL, USERNAME, PASSWORD).load().migrate();
    }

    /** テストごとに、利用する人と申請を1件ずつ入れる。 */
    @BeforeEach
    void connect() throws SQLException {
        connection = DriverManager.getConnection(URL, USERNAME, PASSWORD);
        userId = returningId("INSERT INTO users (login_name, display_name, email, password_hash, is_applicant,"
                + " is_approver) VALUES ('n-" + UUID.randomUUID() + "', 'd', 'a@example.com', 'h', true, true)"
                + " RETURNING id");
        applicationId = newApplication();
    }

    /** つないだ接続を閉じる。 */
    @AfterEach
    void close() throws SQLException {
        connection.close();
    }

    /** 1行入れて、振られた番号を返す。 */
    private long returningId(String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
        }
    }

    /** 申請中の申請を1件入れる。 */
    private long newApplication() throws SQLException {
        return returningId("INSERT INTO applications (applicant_id, amount, content, status) VALUES (" + userId
                + ", 1, 'a', 'PENDING') RETURNING id");
    }

    /** 値を順に差し込んで、知らせを1行入れる。 */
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

    /** 列の名前、型、空を許すか、初めの値が、テーブル定義書のとおりであることを確かめる。 */
    @Test
    void columns() throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT column_name, data_type, is_nullable, column_default
                FROM information_schema.columns WHERE table_name = 'notifications' ORDER BY ordinal_position
                """); ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                columns.add(rows.getString(1) + " " + rows.getString(2) + " " + rows.getString(3) + " "
                        + rows.getString(4));
            }
        }
        assertEquals(List.of(
                "application_id bigint NO null",
                "status text NO null",
                "send_count integer NO 0",
                "next_send_at timestamp with time zone YES null"), columns);
    }

    /** 状態の3つの値と、合う組み合わせが入ることを確かめる。 */
    @Test
    void acceptsValidValues() throws SQLException {
        insert(applicationId, "UNSENT", 0, OffsetDateTime.now());
        insert(newApplication(), "SENT", 1, null);
        insert(newApplication(), "FAILED", 7, null);
    }

    /** 合わない値を拒むことを確かめる。 */
    @Test
    void rejectsInvalidValues() throws SQLException {
        assertRejected("23514", applicationId, "OTHER", 0, null);
        assertRejected("23514", applicationId, "UNSENT", -1, OffsetDateTime.now());
        assertRejected("23514", applicationId, "UNSENT", 0, null);
        assertRejected("23514", applicationId, "SENT", 1, OffsetDateTime.now());
        assertRejected("23514", applicationId, "FAILED", 7, OffsetDateTime.now());
        assertRejected("23502", null, "UNSENT", 0, OffsetDateTime.now());
        assertRejected("23502", applicationId, null, 0, null);
        assertRejected("23502", applicationId, "UNSENT", null, OffsetDateTime.now());
        assertRejected("23503", -1L, "UNSENT", 0, OffsetDateTime.now());
        insert(applicationId, "UNSENT", 0, OffsetDateTime.now());
        assertRejected("23505", applicationId, "UNSENT", 0, OffsetDateTime.now());
    }
}
