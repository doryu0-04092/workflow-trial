/*
 * 役割: ログインの入口を、受け口から H2 のデータベースまでつないで、壊れる前提で試す(壊す役のテスト。T-1b)。
 * 存在理由: 崩れた文字と、空白の見分けを確かめるため。
 */
package com.example.expense.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** ログインの入口の境目。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoginBreakerIntegrationTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    @MockitoBean
    private Clock clock;

    private final String password = TestUsers.newPassword();

    private String name;

    /** テストごとに新しい利用する人を1人登録し、時計を止める。 */
    @BeforeEach
    void registerUser() {
        name = TestUsers.uniqueName();
        users.insertIfAbsent(TestUsers.applicant(name, password));
        when(clock.instant()).thenReturn(START);
    }

    /** 応答の本文を文字として取り出す。 */
    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /**
     * 観点1(例外: 呼んだ先の失敗)。仕様に決まりがないので、一般的な期待(想定していない例外で処理を止めず、
     * 予期しないエラーの 500 にしない。入力の誤り E-7 か、失敗 E-8 にする)を置く。
     * 対になっていないサロゲート(JSON の \ud800)のパスワードを送る。
     */
    @Test
    void unpairedSurrogatePasswordIsNotAnUnexpectedError() throws Exception {
        for (String loginName : new String[] {name, TestUsers.uniqueName()}) {
            MvcResult result = new ApiClient(mockMvc)
                    .loginRaw("{\"loginName\":\"" + loginName + "\",\"password\":\"\\ud800\"}");

            int status = result.getResponse().getStatus();
            assertEquals(true, status == 400 || status == 401, "status=" + status + " body=" + body(result));
        }
    }

    /**
     * 観点2(API の仕様書「入力の扱い」: ログインの名前は、空白だけなら空欄とみなして E-7)。
     * 改行できない空白(U+00A0)と、細い空白(U+2009)と、全角の空白を混ぜただけの名前は E-7 になる。
     */
    @Test
    void loginNameOfOtherSpacesOnlyIsBlank() throws Exception {
        for (String blank : new String[] {"\u00A0", "\u00A0\u3000", "\u2009"}) {
            MvcResult result = new ApiClient(mockMvc).login(blank, password);

            assertEquals(400, result.getResponse().getStatus(), "U+" + Integer.toHexString(blank.charAt(0)));
            assertEquals("E-7", JsonPath.read(body(result), "$.code"));
        }
    }
}
