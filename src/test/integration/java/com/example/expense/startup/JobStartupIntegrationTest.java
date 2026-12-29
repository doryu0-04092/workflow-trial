/*
 * 役割: ジョブの起動を、本番と同じ指定(プロファイル job)で、同じプロセスの中で確かめる(T-1b)。
 * テストの枠組み(@SpringBootTest)は起動の型を上書きするので、本番の指定がサーバーを止めることそのものは確かめられない。
 * 本番と同じ、サーバーのない型で、守りの設定などが起動を妨げないことを確かめる。
 * 存在理由: 要求を受けるサーバーを立てずに、知らせを送り、期限が切れた状態を消し、利用する人を登録しないことを確かめるため。
 * 利用する人の一覧を渡した形で起動する。
 * あわせて、本物の送信を有効にしたのに宛先の形が違うと、ジョブも起動しないことを確かめる。
 */
package com.example.expense.startup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.ExpenseApplication;
import com.example.expense.support.FakeMailSender;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** ジョブの起動。 */
@ExtendWith(OutputCaptureExtension.class)
@UseFakeMail
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, args = "--spring.profiles.active=test,job")
class JobStartupIntegrationTest {

    /** ほかのテストと分けた、このテストだけのデータベース。 */
    private static final String URL = "jdbc:h2:mem:jobstart;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
            + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";

    private static final String LISTED_NAME = "listed-" + UUID.randomUUID();

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> URL);
        registry.add("app.users-json", () -> JsonMapper.shared().writeValueAsString(List.of(Map.of(
                "loginName", LISTED_NAME,
                "displayName", "名前",
                "roles", List.of("APPLICANT"),
                "email", "listed@example.com",
                "passwordHash", TestUsers.applicant("x", TestUsers.newPassword()).passwordHash()))));
    }

    /** 起動の前に、未送信の知らせ6件と、期限が切れた状態と切れていない状態を入れる。 */
    @BeforeAll
    static void seed() throws SQLException {
        Flyway.configure().dataSource(URL, "sa", "").load().migrate();
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
                Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO users (login_name, display_name, email, password_hash, is_applicant,"
                    + " is_approver) VALUES ('seed', 'd', 'a@example.com', 'h', true, true)");
            for (int i = 0; i < 6; i++) {
                statement.execute("INSERT INTO applications (applicant_id, amount, content, status, handled_by,"
                        + " handled_at) SELECT id, 1, 'a', 'APPROVED', id, CURRENT_TIMESTAMP FROM users");
            }
            statement.execute("INSERT INTO notifications (application_id, status, next_send_at)"
                    + " SELECT id, 'UNSENT', DATEADD('MINUTE', -1, CURRENT_TIMESTAMP) FROM applications");
            long now = System.currentTimeMillis();
            for (String[] session : new String[][] {{"expired", String.valueOf(now - 1000)},
                {"alive", String.valueOf(now + 3_600_000)}}) {
                statement.execute("INSERT INTO SPRING_SESSION (PRIMARY_ID, SESSION_ID, CREATION_TIME,"
                        + " LAST_ACCESS_TIME, MAX_INACTIVE_INTERVAL, EXPIRY_TIME) VALUES ('" + session[0] + "', '"
                        + session[0] + "', 0, 0, 1800, " + session[1] + ")");
                statement.execute("INSERT INTO SPRING_SESSION_ATTRIBUTES VALUES ('" + session[0]
                        + "', 'a', X'00')");
            }
        }
    }

    @Autowired
    private ApplicationContext context;

    @Autowired
    private FakeMailSender mail;

    @Autowired
    private JdbcTemplate jdbc;

    /** 本番と同じ指定のジョブでも、宛先が空か形が違うと起動せず、記録に値が出ないことを確かめる。 */
    @Test
    void jobDoesNotStartWithoutSingleDestination(CapturedOutput output) {
        for (String to : new String[] {"", "marker-job-destination.example.com"}) {
            // ほかのテストと分けた空のデータベースを使う(起動してしまっても、送る知らせはない)
            Exception error = assertThrows(Exception.class,
                    () -> new SpringApplicationBuilder(ExpenseApplication.class)
                            .run("--spring.profiles.active=job",
                                    "--spring.datasource.url=jdbc:h2:mem:jobdest;MODE=PostgreSQL;"
                                            + "DATABASE_TO_LOWER=TRUE",
                                    "--app.mail.enabled=true", "--app.mail.api-key=dummy-key-for-test",
                                    "--app.mail.to=" + to));
            // ほかの理由で起動に失敗しても通らないように、宛先の確かめで止まったことを確かめる
            assertTrue(error.getMessage().contains("APP_MAIL_TO"), error.getMessage());
        }

        assertFalse(output.getAll().contains("marker-job-destination"));
    }

    /** サーバーを立てない指定が読まれ、知らせをすべて送り、期限が切れた状態だけを中身ごと消し、登録をしないことを確かめる。 */
    @Test
    void runsOnceWithoutServer() {
        // テストの枠組みは起動の型を自分で決めるので、本番の指定と同じ型(NONE)で起こし、本番の指定が読まれたことも確かめる
        assertFalse(context instanceof WebApplicationContext);
        assertEquals("none", context.getEnvironment().getProperty("spring.main.web-application-type"));
        assertEquals(1, context.getBeansOfType(NotificationJobRunner.class).size());
        assertTrue(context.getBeansOfType(UserRegistrationRunner.class).isEmpty());
        assertEquals(6, mail.sent().size());
        assertEquals(6, jdbc.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE status = 'SENT'", Integer.class));
        assertEquals(List.of("alive"), jdbc.queryForList("SELECT PRIMARY_ID FROM SPRING_SESSION", String.class)
                .stream().map(String::trim).toList());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES", Integer.class));
        assertEquals(List.of("seed"), jdbc.queryForList("SELECT login_name FROM users", String.class));
    }
}
