/*
 * 役割: 起動のときの登録の呼び出しの単体のテスト。
 * 存在理由: 設定の値がそのまま登録に渡ることを、アプリを起こさずに確かめるため。
 */
package com.example.expense.config;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.expense.service.UserRegistrationService;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** 登録の呼び出し。 */
class UserRegistrationRunnerTest {

    /** 設定の値を、中の置き換えをせずに登録に渡すことを確かめる。 */
    @Test
    void runnerPassesRawValue() {
        UserRegistrationService registration = mock(UserRegistrationService.class);
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(
                new MapPropertySource("test", Map.of("app.users-json", "[\"${unknown}\"]")));

        new UserRegistrationRunner(environment, registration).run(null);

        verify(registration).register("[\"${unknown}\"]");
    }

    /** 設定がないときは、null を登録に渡すことを確かめる。 */
    @Test
    void runnerPassesNullWhenNotSet() {
        UserRegistrationService registration = mock(UserRegistrationService.class);

        new UserRegistrationRunner(new StandardEnvironment(), registration).run(null);

        verify(registration).register(null);
    }
}
