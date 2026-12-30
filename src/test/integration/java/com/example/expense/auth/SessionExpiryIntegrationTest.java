/*
 * 役割: しばらく操作しないときの30分の境目と、部品の片付けが止まっていることを確かめる(T-1b)。
 * 存在理由: Spring Session は時計の部品を受け取らないので、Instant.now を一時的に差し替えて境目を確かめるため。
 */
package com.example.expense.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.example.expense.repository.UserRepository;
import com.example.expense.support.ApiClient;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/** ログインの状態の期限。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionExpiryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JdbcIndexedSessionRepository sessions;

    private final String password = TestUsers.newPassword();

    /** 新しい人を入れて、ログインした状態の呼び出し役を返す。 */
    private ApiClient loggedIn() throws Exception {
        String name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.applicant(name, password));
        ApiClient client = new ApiClient(mockMvc);
        client.login(name, password);
        return client;
    }

    /** ログインの状態を最後に使った時刻から、指定の秒だけたった時刻にして、要求を送る。 */
    private int statusAfter(ApiClient client, long seconds) throws Exception {
        String sessionId = new String(java.util.Base64.getDecoder().decode(client.session.getValue()));
        long lastAccess = jdbc.queryForObject(
                "SELECT LAST_ACCESS_TIME FROM SPRING_SESSION WHERE SESSION_ID = ?", Long.class, sessionId);
        Instant now = Instant.ofEpochMilli(lastAccess).plusSeconds(seconds);
        // このスレッドの Instant.now だけを差し替える。try を抜けると元に戻る
        try (MockedStatic<Instant> instant = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            instant.when(Instant::now).thenReturn(now);
            return client.send(get("/api/me")).getResponse().getStatus();
        }
    }

    /** 29分59秒では、状態が残ることを確かめる。 */
    @Test
    void remainsAt29Minutes59Seconds() throws Exception {
        assertEquals(200, statusAfter(loggedIn(), 29 * 60 + 59));
    }

    /** 30分で、状態が切れることを確かめる。 */
    @Test
    void expiresAt30Minutes() throws Exception {
        assertEquals(401, statusAfter(loggedIn(), 30 * 60));
    }

    /** 使い続けていれば、作ってからの長さでは切れないことを確かめる。 */
    @Test
    void noMaximumLifetimeWhileUsed() throws Exception {
        ApiClient client = loggedIn();
        jdbc.update("UPDATE SPRING_SESSION SET CREATION_TIME = CREATION_TIME - ?", 100L * 24 * 60 * 60 * 1000);

        assertEquals(200, statusAfter(client, 60));
    }

    /** ログインの前の状態は CSRF トークンだけを持ち、同じ期限であることを確かめる。 */
    @Test
    void stateBeforeLoginAlsoExpiresAndHoldsOnlyToken() throws Exception {
        ApiClient client = new ApiClient(mockMvc);
        client.fetchToken();
        String sessionId = new String(java.util.Base64.getDecoder().decode(client.session.getValue()));

        // 引用符3つで囲む書き方は、改行を含む文をそのまま書ける
        assertEquals(java.util.List.of("org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository.CSRF_TOKEN"),
                jdbc.queryForList("""
                        SELECT ATTRIBUTE_NAME FROM SPRING_SESSION_ATTRIBUTES
                        WHERE SESSION_PRIMARY_ID = (SELECT PRIMARY_ID FROM SPRING_SESSION WHERE SESSION_ID = ?)
                        """, String.class, sessionId));
        assertEquals(1800, jdbc.queryForObject(
                "SELECT MAX_INACTIVE_INTERVAL FROM SPRING_SESSION WHERE SESSION_ID = ?", Integer.class, sessionId));
    }

    /** 期限切れの片付けの定期の実行が、止まっていることを確かめる。 */
    @Test
    void periodicCleanUpIsStopped() {
        assertEquals("-", ReflectionTestUtils.getField(sessions, "cleanupCron"));
        assertEquals(null, ReflectionTestUtils.getField(sessions, "taskScheduler"));
    }
}
