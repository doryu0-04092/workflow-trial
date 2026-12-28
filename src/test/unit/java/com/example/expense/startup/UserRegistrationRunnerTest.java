/*
 * 役割: 起動のときの登録の呼び出しの単体のテスト。
 * 存在理由: 設定がないときに登録に渡る値を、アプリを起こさずに確かめるため。
 */
package com.example.expense.startup;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.expense.service.UserRegistrationService;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;

/** 登録の呼び出し。 */
class UserRegistrationRunnerTest {

    /** 設定がないときは、null を登録に渡すことを確かめる。 */
    @Test
    void runnerPassesNullWhenNotSet() {
        UserRegistrationService registration = mock(UserRegistrationService.class);

        new UserRegistrationRunner(new StandardEnvironment(), registration).run(null);

        verify(registration).register(null);
    }
}
