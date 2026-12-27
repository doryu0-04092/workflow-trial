/*
 * 役割: 起動のときの利用する人の登録を、アプリを起こして確かめる(T-1b)。
 * 存在理由: 崩れた一覧で起動が止まり、記録に一覧の中身が出ないことを確かめるため。
 */
package com.example.expense.startup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.ExpenseApplication;
import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import com.example.expense.support.FakeMailConfig;
import com.example.expense.support.TestUsers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** 起動と登録。 */
@ExtendWith(OutputCaptureExtension.class)
class StartupIntegrationTest {

    /** 指定の一覧を渡して、アプリを起こす。 */
    private static ConfigurableApplicationContext start(String json) {
        // 起動の失敗と2回の起動を確かめるため、@SpringBootTest を使わずに起こす。偽の部品は、ここで渡す
        return new SpringApplicationBuilder(ExpenseApplication.class, FakeMailConfig.class)
                .profiles("test")
                .run("--server.port=0", "--app.users-json=" + json);
    }

    /** 1人だけの一覧を、表示の名前を指定して JSON にする。 */
    private static String list(UserAccount user, String displayName) {
        return JsonMapper.shared().writeValueAsString(List.of(Map.of(
                "loginName", user.loginName(),
                "displayName", displayName,
                "roles", List.of("APPLICANT"),
                "email", user.email(),
                "passwordHash", user.passwordHash())));
    }

    /** 起動で登録し、次の起動では書き換えないことを確かめる。 */
    @Test
    void registersAndDoesNotOverwrite() {
        UserAccount user = TestUsers.applicant(TestUsers.uniqueName(), TestUsers.newPassword());

        // 値の中の「ドル記号と波かっこ」は、置き換えずにそのまま入る
        try (ConfigurableApplicationContext first = start(list(user, "名前 ${no.such.key}"));
                ConfigurableApplicationContext second = start(list(user, "別の名前"))) {
            assertEquals("名前 ${no.such.key}", second.getBean(UserRepository.class)
                    .findByLoginName(user.loginName()).orElseThrow().displayName());
        }
    }

    /** 崩れた項目で起動が止まり、記録に中身が出ないことを確かめる。 */
    @Test
    void brokenItemStopsStartupWithoutLoggingContent(CapturedOutput output) {
        UserAccount user = TestUsers.applicant(TestUsers.uniqueName(), TestUsers.newPassword());
        String broken = list(user, "秘密の表示の名前").replace("$argon2id$", "{noop}");

        assertThrows(IllegalStateException.class, () -> start(broken));

        assertTrue(output.getAll().contains("1 番目の passwordHash が正しくありません"));
        for (String content : List.of(user.loginName(), user.email(), "秘密の表示の名前", "{noop}")) {
            assertFalse(output.getAll().contains(content), content);
        }
    }

    /** 読めない一覧で起動が止まり、記録に中身が出ないことを確かめる。 */
    @Test
    void unreadableListStopsStartupWithoutLoggingContent(CapturedOutput output) {
        String marker = TestUsers.newPassword();

        assertThrows(IllegalStateException.class, () -> start("[{\"loginName\": " + marker));

        assertTrue(output.getAll().contains("JSON として読めません"));
        assertFalse(output.getAll().contains(marker));
    }
}
