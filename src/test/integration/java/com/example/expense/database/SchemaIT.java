/*
 * 役割: 結合のテスト(T-1b。本物の PostgreSQL を使う)の「表の作り」。アプリの部品を通さず、本物の PostgreSQL に直接書き込む。
 * 存在理由: users と、ログインの状態の2つの表の列と制約が、テーブル定義書のとおりであることを確かめるため。
 */
package com.example.expense.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 表の作り。 */
class SchemaIT {

    private static final String URL = System.getenv("E2E_DB_URL");

    private static final String USERNAME = System.getenv("E2E_DB_USERNAME");

    private static final String PASSWORD = System.getenv("E2E_DB_PASSWORD");

    private Connection connection;

    /** 表を作る道具を、アプリを起こさずに動かす。 */
    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(URL, USERNAME, PASSWORD).load().migrate();
    }

    /** テストごとに、データベースにつなぐ。 */
    @BeforeEach
    void connect() throws SQLException {
        connection = DriverManager.getConnection(URL, USERNAME, PASSWORD);
    }

    /** つないだ接続を閉じる。 */
    @AfterEach
    void close() throws SQLException {
        connection.close();
    }

    /** 値を順に差し込んで、SQL を1つ動かす。 */
    private void execute(String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            statement.executeUpdate();
        }
    }

    /** 失敗して、指定の SQLState になることを確かめる(制約が拒んだことの見分け)。 */
    private void assertRejected(String state, String sql, Object... values) {
        SQLException error = assertThrows(SQLException.class, () -> execute(sql, values));
        assertEquals(state, error.getSQLState(), error.getMessage());
    }

    // 引用符3つで囲む書き方は、改行を含む文をそのまま書ける
    private static final String INSERT_USER = """
            INSERT INTO users (login_name, display_name, email, password_hash, is_applicant, is_approver,
                               failed_login_count, locked_until)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;

    /** 合う値の並び。 */
    private static Object[] user() {
        return new Object[] {"s-" + UUID.randomUUID(), "d", "a@example.com", "h", true, false, 0, null};
    }

    /** 合う値のうち、指定の1か所だけを差し替える。 */
    private static Object[] user(int column, Object value) {
        Object[] values = user();
        values[column] = value;
        return values;
    }

    /** 表の列の名前、型、長さ、空を許すかを、順に読む。 */
    private List<String> columns(String table) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT column_name, data_type, character_maximum_length, is_nullable
                FROM information_schema.columns WHERE table_name = ? ORDER BY ordinal_position
                """)) {
            statement.setString(1, table);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    columns.add(rows.getString(1) + " " + rows.getString(2) + " " + rows.getString(3) + " "
                            + rows.getString(4));
                }
            }
        }
        return columns;
    }

    /** users の列が、テーブル定義書のとおりであることを確かめる。 */
    @Test
    void usersColumns() throws SQLException {
        assertEquals(List.of(
                "id bigint null NO",
                "login_name character varying 100 NO",
                "display_name text null NO",
                "email text null NO",
                "password_hash text null NO",
                "is_applicant boolean null NO",
                "is_approver boolean null NO",
                "failed_login_count integer null NO",
                "locked_until timestamp with time zone null YES"), columns("users"));
    }

    /** 合う値と、境界の値が入ることを確かめる。 */
    @Test
    void usersAcceptsValidValues() throws SQLException {
        execute(INSERT_USER, user());
        // 100文字(2つ分の大きさを使う文字)、両方の役割
        execute(INSERT_USER, user(0, UUID.randomUUID() + "\uD842\uDFB7".repeat(64)));
        execute(INSERT_USER, user(5, true));
        // メールアドレスの重なりは許す
        execute(INSERT_USER, user());

        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO users (login_name, display_name, email, password_hash, is_applicant, is_approver)
                    VALUES (gen_random_uuid()::text, 'd', 'a@example.com', 'h', false, true)
                    """);
        }
    }

    /** 長さ超過、空、必須、値の範囲、重なりを拒むことを確かめる。 */
    @Test
    void usersRejectsInvalidValues() throws SQLException {
        // 長さ超過
        assertRejected("22001", INSERT_USER, user(0, UUID.randomUUID() + "a".repeat(65)));
        // 空欄
        for (int column : new int[] {0, 1, 2, 3}) {
            assertRejected("23514", INSERT_USER, user(column, ""));
        }
        // 必須
        for (int column = 0; column <= 6; column++) {
            assertRejected("23502", INSERT_USER, user(column, null));
        }
        // 役割がどちらもない、回数が負
        assertRejected("23514", INSERT_USER, user(4, false));
        assertRejected("23514", INSERT_USER, user(6, -1));
        // ログインの名前の重なり
        Object[] first = user();
        execute(INSERT_USER, first);
        assertRejected("23505", INSERT_USER, first);
    }

    /** ログインの状態の2つの表の列を確かめる。 */
    @Test
    void sessionTablesColumns() throws SQLException {
        assertEquals(List.of(
                "primary_id character 36 NO",
                "session_id character 36 NO",
                "creation_time bigint null NO",
                "last_access_time bigint null NO",
                "max_inactive_interval integer null NO",
                "expiry_time bigint null NO",
                "principal_name character varying 100 YES"), columns("spring_session"));
        assertEquals(List.of(
                "session_primary_id character 36 NO",
                "attribute_name character varying 200 NO",
                "attribute_bytes bytea null NO"), columns("spring_session_attributes"));
    }

    /** ログインの状態の2つの表の制約と、行を消したときの動きを確かめる。 */
    @Test
    void sessionTableConstraints() throws SQLException {
        String insert = "INSERT INTO spring_session VALUES (?, ?, 1, 1, 1800, 1, ?)";
        String attribute = "INSERT INTO spring_session_attributes VALUES (?, ?, ?)";
        String id = UUID.randomUUID().toString();
        String sessionId = UUID.randomUUID().toString();
        execute(insert, id, sessionId, null);
        execute(attribute, id, "a", new byte[] {1});

        assertRejected("23505", insert, UUID.randomUUID().toString(), sessionId, null);
        assertRejected("23505", insert, id, UUID.randomUUID().toString(), null);
        assertRejected("23502", insert, UUID.randomUUID().toString(), null, null);
        assertRejected("22001", insert,
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "a".repeat(101));
        assertRejected("23505", attribute, id, "a", new byte[] {1});
        assertRejected("23502", attribute, id, "b", null);
        assertRejected("23503", attribute, UUID.randomUUID().toString(), "a", new byte[] {1});

        // 元の行を消すと、中身も消える
        execute("DELETE FROM spring_session WHERE primary_id = ?", id);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM spring_session_attributes WHERE session_primary_id = ?")) {
            statement.setString(1, id);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                assertEquals(0, rows.getInt(1));
            }
        }
    }
}
