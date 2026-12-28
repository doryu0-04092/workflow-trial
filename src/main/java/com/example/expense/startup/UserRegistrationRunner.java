/*
 * 役割: 起動のときに、利用する人の登録を呼び出す。
 * 存在理由: 一覧は秘密なので設定のファイルに書かず、環境変数(APP_USERS_JSON)から受け取るため。
 */
package com.example.expense.startup;

import com.example.expense.service.UserRegistrationService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.stereotype.Component;

/** 起動のときの登録。例外が出ると、アプリの起動は止まる。 */
// ApplicationRunner を実装した部品は、アプリの起動の最後に run が呼ばれる
@Component
// ジョブの起動(プロファイル job)では、登録をしない。ジョブには一覧を渡さないため
@Profile("!job")
public class UserRegistrationRunner implements ApplicationRunner {

    /** 一覧を渡す設定の名前。環境変数では APP_USERS_JSON になる。 */
    static final String PROPERTY = "app.users-json";

    private final ConfigurableEnvironment environment;

    private final UserRegistrationService registration;

    /** 設定を読む元と、登録のサービスを受け取る。 */
    public UserRegistrationRunner(ConfigurableEnvironment environment, UserRegistrationService registration) {
        this.environment = environment;
        this.registration = registration;
    }

    /** 起動の最後に、設定の一覧を登録のサービスに渡す。 */
    @Override
    public void run(ApplicationArguments args) {
        registration.register(rawValue());
    }

    /**
     * 設定の値を、そのまま読む。
     * 通常の読み方は値の中の「ドル記号と波かっこ」を置き換え、失敗すると値を記録に出すので使わない。
     */
    private String rawValue() {
        // <?> は「どんな型の値を持つものでも」という指定
        for (PropertySource<?> source : environment.getPropertySources()) {
            Object value = source.getProperty(PROPERTY);
            if (value != null) {
                return value.toString();
            }
        }
        return null;
    }
}
