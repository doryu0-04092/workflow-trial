/*
 * 役割: 時計を差し替えて、ログインできない15分の境目を確かめる。書き換えに失敗したときの扱いも確かめる(T-1b)。
 * 存在理由: 本当に待たずに、境目の前後を確かめるため(テスト計画書の W-1)。
 */
package com.example.expense.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import com.example.expense.support.ApiClient;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** ログインできない期限の境目と、書き換えの失敗。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class LoginTimeIntegrationTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private Clock clock;

    // 本物のリポジトリを包んで、1つの呼び出しだけ失敗させられるようにする
    @MockitoSpyBean
    private UserRepository users;

    private final String password = TestUsers.newPassword();

    private String name;

    /** テストごとに新しい人を入れ、時計を始めの時刻にする。 */
    @BeforeEach
    void registerUser() {
        name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.applicant(name, password));
        when(clock.instant()).thenReturn(START);
    }

    /** 指定のパスワードでログインし、状態コードを返す。 */
    private int login(String entered) throws Exception {
        return new ApiClient(mockMvc).login(name, entered).getResponse().getStatus();
    }

    /** テストの人を、データベースから読み直す。 */
    private UserAccount account() {
        return users.findByLoginName(name).orElseThrow();
    }

    /** 5回の失敗のあと、15分の境目の前後の動きを確かめる。 */
    @Test
    void locksForFifteenMinutesAfterFiveFailures() throws Exception {
        for (int i = 1; i <= 4; i++) {
            login("wrong");
            assertEquals(i, account().failedLoginCount());
        }
        login("wrong");
        assertEquals(0, account().failedLoginCount());
        assertEquals(START.plusSeconds(900), account().lockedUntil());

        when(clock.instant()).thenReturn(START.plusSeconds(899));
        assertEquals(401, login(password));
        assertEquals(401, login("wrong"));
        assertEquals(0, account().failedLoginCount());
        assertEquals(START.plusSeconds(900), account().lockedUntil());

        when(clock.instant()).thenReturn(START.plusSeconds(900));
        assertEquals(200, login(password));
        assertEquals(null, account().lockedUntil());
    }

    /** 成功で失敗の回数が0に戻ることを確かめる。 */
    @Test
    void successResetsFailureCount() throws Exception {
        for (int i = 0; i < 4; i++) {
            login("wrong");
        }
        assertEquals(200, login(password));
        assertEquals(0, account().failedLoginCount());
        for (int i = 0; i < 4; i++) {
            login("wrong");
        }
        assertEquals(200, login(password));
    }

    /** 回数の書き換えに失敗したら 500 になり、ログインの状態を作らないことを確かめる。 */
    @Test
    void failureToUpdateCountIsUnexpectedErrorAndMakesNoSession(CapturedOutput output) throws Exception {
        doThrow(new DataAccessResourceFailureException("row holds someone@example.com"))
                .when(users).updateLoginFailure(anyLong(), anyInt(), any());

        for (String entered : new String[] {password, "wrong"}) {
            ApiClient client = new ApiClient(mockMvc);
            MvcResult result = client.login(name, entered);
            String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

            assertEquals(500, result.getResponse().getStatus());
            assertEquals(java.util.Set.of("inquiryId"),
                    JsonPath.<java.util.Map<String, Object>>read(body, "$").keySet());
            String inquiryId = JsonPath.read(body, "$.inquiryId");
            assertNotNull(inquiryId);
            assertTrue(output.getAll().contains("問い合わせ番号=" + inquiryId));
        }
        assertTrue(output.getAll().contains("種類=org.springframework.dao.DataAccessResourceFailureException"));
        assertFalse(output.getAll().contains("someone@example.com"));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?", Integer.class, name));
    }
}
