/*
 * 役割: ジョブの起動の入口の単体のテスト。
 * 存在理由: 1回だけ処理を呼び、失敗はそのまま上げる(終了の番号が 0 でなくなる)ことを確かめるため。
 */
package com.example.expense.startup;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.expense.service.JobService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

/** ジョブの入口。 */
class NotificationJobRunnerTest {

    private final JobService job = mock(JobService.class);

    /** 処理を呼ぶことと、失敗が上がることを確かめる。 */
    @Test
    void callsJobAndPropagatesFailure() {
        NotificationJobRunner runner = new NotificationJobRunner(job);

        runner.run(new DefaultApplicationArguments());
        verify(job).run();

        doThrow(new IllegalStateException()).when(job).run();
        assertThrows(IllegalStateException.class, () -> runner.run(new DefaultApplicationArguments()));
    }
}
