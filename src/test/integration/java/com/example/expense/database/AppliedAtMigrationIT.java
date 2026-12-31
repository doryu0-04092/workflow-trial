/*
 * 役割: 結合のテスト(T-1b。本物の PostgreSQL を使う)の「表の作り」のうち、データが入ったまま表を変える分。
 * V4 までの表に行を入れてから、そのあとのマイグレーション(V5 の「申請した日時」の列)を適用する。
 * 存在理由: 表の変え方の決まり(テーブル定義書)のとおり、前からある行が変わらず、前の版の入れ方も使えることを確かめるため。
 * ほかのテストの表を使わないように、このテストだけのスキーマ(データベースの中の、表をまとめる入れ物)を作る。
 */
package com.example.expense.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** データが入った表への、申請した日時の列の追加。 */
class AppliedAtMigrationIT {

    private static final String URL = System.getenv("E2E_DB_URL");

    private static final String USERNAME = System.getenv("E2E_DB_USERNAME");

    private static final String PASSWORD = System.getenv("E2E_DB_PASSWORD");

    /** このテストだけのスキーマの名前。英小文字と数字だけなので、SQL にそのまま書ける。 */
    private final String schema = "migration_" + UUID.randomUUID().toString().replace("-", "");

    /** テストで作ったスキーマを、中の表ごと片付ける。 */
    @AfterEach
    void dropSchema() throws SQLException {
        try (Connection connection = DriverManager.getConnection(URL, USERNAME, PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    /** このテストのスキーマに表を作る道具。 */
    private FluentConfiguration flyway() {
        return Flyway.configure().dataSource(URL, USERNAME, PASSWORD).schemas(schema);
    }

    /** 表の全部の行を、列の名前と値の組にして、番号の順に読む。 */
    private static List<Map<String, Object>> read(Statement statement, String sql) throws SQLException {
        List<Map<String, Object>> found = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery(sql)) {
            ResultSetMetaData columns = rows.getMetaData();
            while (rows.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= columns.getColumnCount(); i++) {
                    row.put(columns.getColumnName(i), rows.getObject(i));
                }
                found.add(row);
            }
        }
        return found;
    }

    /**
     * V4 までの表に、利用する人、申請(申請中、承認済み、却下)、知らせを入れてから、残りを適用して、
     * 前からある行の値が変わらず、申請した日時が空であることを確かめる。そのあと、前の版の入れ方でも入ることを確かめる。
     */
    @Test
    void existingRowsAreUnchangedAndAppliedAtIsEmpty() throws SQLException {
        flyway().target("4").load().migrate();
        try (Connection connection = DriverManager.getConnection(URL, USERNAME, PASSWORD);
                Statement statement = connection.createStatement()) {
            connection.setSchema(schema);
            statement.execute("INSERT INTO users (login_name, display_name, email, password_hash, is_applicant,"
                    + " is_approver) VALUES ('applicant', '申請者', 'a@example.com', 'h', true, false),"
                    + " ('approver', '承認者', 'b@example.com', 'h', false, true)");
            String applicant = "(SELECT id FROM users WHERE login_name = 'applicant')";
            String approver = "(SELECT id FROM users WHERE login_name = 'approver')";
            statement.execute("INSERT INTO applications (applicant_id, amount, content, status) VALUES ("
                    + applicant + ", 100, '申請中の分', 'PENDING')");
            statement.execute("INSERT INTO applications (applicant_id, amount, content, status, handled_by,"
                    + " handled_at) VALUES (" + applicant + ", 200, '承認した分', 'APPROVED', " + approver
                    + ", TIMESTAMP WITH TIME ZONE '2030-01-02 03:04:05+00'), (" + applicant
                    + ", 300, '却下した分', 'REJECTED', " + approver
                    + ", TIMESTAMP WITH TIME ZONE '2030-01-03 03:04:05+00')");
            statement.execute("INSERT INTO notifications (application_id, status, send_count, next_send_at)"
                    + " SELECT id, CASE status WHEN 'APPROVED' THEN 'UNSENT' ELSE 'SENT' END, 1,"
                    + " CASE status WHEN 'APPROVED' THEN TIMESTAMP WITH TIME ZONE '2030-01-02 03:10:00+00' END"
                    + " FROM applications WHERE status <> 'PENDING'");
            String users = "SELECT * FROM users ORDER BY id";
            String applications = "SELECT * FROM applications ORDER BY id";
            String notifications = "SELECT * FROM notifications ORDER BY application_id";
            List<Map<String, Object>> usersBefore = read(statement, users);
            List<Map<String, Object>> applicationsBefore = read(statement, applications);
            List<Map<String, Object>> notificationsBefore = read(statement, notifications);
            assertEquals(3, applicationsBefore.size());
            assertEquals(2, notificationsBefore.size());
            // V4 の時点では、列がまだない
            assertFalse(applicationsBefore.get(0).containsKey("applied_at"));

            flyway().load().migrate();

            assertEquals(usersBefore, read(statement, users));
            assertEquals(notificationsBefore, read(statement, notifications));
            List<Map<String, Object>> expected = applicationsBefore.stream().map(row -> {
                Map<String, Object> added = new LinkedHashMap<>(row);
                added.put("applied_at", null);
                return added;
            }).toList();
            assertEquals(expected, read(statement, applications));

            // 前の版のアプリは、列を足したあとも、applied_at を指定せずに入れる
            statement.execute("INSERT INTO applications (applicant_id, amount, content, status) VALUES ("
                    + applicant + ", 400, '前の版の分', 'PENDING')");
            assertNull(read(statement, applications).get(3).get("applied_at"));
        }
    }
}
