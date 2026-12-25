/*
 * 役割: E2E テストの「リポジトリ」(テスト計画書の T-3)。利用する人のリポジトリを本物の PostgreSQL につないで確かめる。
 * 存在理由: SQL が本物のデータベースで動き、想定どおりに書き込まれることを、直接読み出して確かめるため。
 */
package com.example.expense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 利用する人の読み書き。 */
@SpringBootTest
@ActiveProfiles("e2e")
class UserRepositoryIT {

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private UserAccount newUser() {
        return TestUsers.account(TestUsers.uniqueName(), TestUsers.newPassword(), true, true);
    }

    private Map<String, Object> row(String name) {
        return jdbc.queryForMap("SELECT * FROM users WHERE login_name = ?", name);
    }

    @Test
    void insertsAndReads() {
        UserAccount user = newUser();

        assertEquals(1, users.insertIfAbsent(user));

        Map<String, Object> row = row(user.loginName());
        assertEquals(user.displayName(), row.get("display_name"));
        assertEquals(user.passwordHash(), row.get("password_hash"));
        assertEquals(true, row.get("is_approver"));
        UserAccount read = users.findByLoginName(user.loginName()).orElseThrow();
        assertEquals(row.get("id"), read.id());
        assertEquals(user.email(), read.email());
        assertEquals(0, read.failedLoginCount());
        assertEquals(null, read.lockedUntil());
        assertTrue(users.findByLoginName(TestUsers.uniqueName()).isEmpty());
    }

    @Test
    void doesNotOverwriteExistingName() {
        UserAccount user = newUser();
        users.insertIfAbsent(user);
        UserAccount other = new UserAccount(null, user.loginName(), "別の名前", "b@example.com", "x",
                false, true, 0, null);

        assertEquals(0, users.insertIfAbsent(other));

        assertEquals(user.displayName(), row(user.loginName()).get("display_name"));
    }

    @Test
    void updatesFailureCountAndDeadline() {
        UserAccount user = newUser();
        users.insertIfAbsent(user);
        long id = users.findByLoginName(user.loginName()).orElseThrow().id();
        Instant until = Instant.parse("2030-01-01T00:15:00.123456Z");

        users.updateLoginFailure(id, 3, until);
        UserAccount locked = users.findByLoginName(user.loginName()).orElseThrow();
        assertEquals(3, locked.failedLoginCount());
        assertEquals(until, locked.lockedUntil());

        users.updateLoginFailure(id, 0, null);
        assertEquals(null, row(user.loginName()).get("locked_until"));
    }

    /** 行を押さえている間、ほかの処理の同じ行の読み出し(押さえる形)は待つ。 */
    @Test
    void lockedRowMakesOthersWait() throws Exception {
        UserAccount user = newUser();
        users.insertIfAbsent(user);
        TransactionTemplate transaction = new TransactionTemplate(transactions);

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Integer> other = transaction.execute(status -> {
                users.findByLoginNameForUpdate(user.loginName());
                Future<Integer> future = pool.submit(() -> transaction.execute(inner ->
                        users.findByLoginNameForUpdate(user.loginName()).orElseThrow().failedLoginCount()));
                assertThrows(TimeoutException.class, () -> future.get(500, TimeUnit.MILLISECONDS));
                users.updateLoginFailure(
                        users.findByLoginName(user.loginName()).orElseThrow().id(), 2, null);
                return future;
            });
            assertEquals(2, other.get(10, TimeUnit.SECONDS));
        }
    }
}
