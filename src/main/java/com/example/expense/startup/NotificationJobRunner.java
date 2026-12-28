/*
 * 役割: ジョブの起動の入口。
 * 存在理由: サービスと同じアプリのまとまりを、起動の指定(プロファイル job)を変えてジョブとして使うため。
 */
package com.example.expense.startup;

import com.example.expense.service.JobService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 起動の最後に1回だけ処理する。要求を受けるサーバーは立てないので、処理が終わるとプログラムも終わる。
 * 例外が出ると起動の失敗になり、終了の番号は 0 でなくなる。
 */
@Component
@Profile("job")
public class NotificationJobRunner implements ApplicationRunner {

    private final JobService job;

    /** ジョブの処理を受け取る。 */
    public NotificationJobRunner(JobService job) {
        this.job = job;
    }

    /** ジョブの処理を呼ぶ。 */
    @Override
    public void run(ApplicationArguments args) {
        job.run();
    }
}
