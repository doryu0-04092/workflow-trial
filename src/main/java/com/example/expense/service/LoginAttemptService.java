/*
 * 役割: 照合のあとに、失敗の回数とログインできない期限を確かめて書き換える。
 * 存在理由: 行を押さえて1つずつ確かめることを、1つのトランザクションにするため。
 * 照合(時間がかかる)は、このトランザクションの外で行う。
 */
package com.example.expense.service;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 失敗の回数と期限の扱い。 */
@Service
public class LoginAttemptService {

    /** 続けてこの回数だけ失敗したら、ログインできなくする(根拠なし。試運転の値)。 */
    static final int MAX_FAILURES = 5;

    /** ログインできない時間(根拠なし。試運転の値)。 */
    static final Duration LOCK_TIME = Duration.ofMinutes(15);

    private final UserRepository users;

    private final Clock clock;

    /** 利用する人の読み書きと、今の時刻を知る部品を受け取る。 */
    public LoginAttemptService(UserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    /** 扱った結果。 */
    public enum Outcome {
        /** ログインできる。 */
        SUCCESS,
        /** その名前の人がいない。 */
        UNKNOWN,
        /** 期限内なので失敗(回数も期限も変えない)。 */
        LOCKED,
        /** パスワードが違う。 */
        WRONG_PASSWORD,
        /** パスワードが違い、この失敗でログインできなくした。 */
        NOW_LOCKED
    }

    /**
     * 扱った結果と、その名前の人。
     *
     * @param outcome 結果
     * @param user その名前の人(いないときは null)
     */
    public record Attempt(Outcome outcome, UserAccount user) {
    }

    /** 照合の結果を受けて、回数と期限を書き換える。 */
    @Transactional
    public Attempt record(String loginName, boolean passwordMatched) {
        // NUL の文字を含む名前は、PostgreSQL が受け付けない(登録もできない)ので、読まずに「いない」とする
        UserAccount user = loginName.indexOf('\0') >= 0
                ? null
                : users.findByLoginNameForUpdate(loginName).orElse(null);
        if (user == null) {
            return new Attempt(Outcome.UNKNOWN, null);
        }
        // データベースの時刻の細かさ(マイクロ秒)に揃える
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (user.lockedUntil() != null && now.isBefore(user.lockedUntil())) {
            return new Attempt(Outcome.LOCKED, user);
        }
        if (passwordMatched) {
            users.updateLoginFailure(user.id(), 0, null);
            return new Attempt(Outcome.SUCCESS, user);
        }
        int failures = user.failedLoginCount() + 1;
        if (failures >= MAX_FAILURES) {
            users.updateLoginFailure(user.id(), 0, now.plus(LOCK_TIME));
            return new Attempt(Outcome.NOW_LOCKED, user);
        }
        users.updateLoginFailure(user.id(), failures, null);
        return new Attempt(Outcome.WRONG_PASSWORD, user);
    }
}
