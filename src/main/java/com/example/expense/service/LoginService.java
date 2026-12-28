/*
 * 役割: ログインの照合の進め方(処理の設計書の「照合の進め方」)。
 * 存在理由: 名前がない、パスワードが違う、しばらくログインできない、のどれでも照合を1回行い、
 * 呼んだ側に理由を区別させないため。
 */
package com.example.expense.service;

import com.example.expense.domain.LoginUser;
import com.example.expense.domain.Role;
import com.example.expense.entity.UserAccount;
import com.example.expense.log.OperationLog;
import com.example.expense.repository.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** ログインの照合。 */
@Service
public class LoginService {

    private final UserRepository users;

    private final LoginAttemptService attempts;

    private final OperationLog operationLog;

    /** 部品の照合の仕組み。名前がないときは、偽のハッシュと照合する。 */
    private final DaoAuthenticationProvider provider;

    /** 使う部品を受け取り、部品の照合の仕組みを組み立てる。 */
    public LoginService(
            UserRepository users,
            LoginAttemptService attempts,
            OperationLog operationLog,
            PasswordEncoder passwordEncoder) {
        this.users = users;
        this.attempts = attempts;
        this.operationLog = operationLog;
        // this::loadUser は、下の loadUser を「部品が呼ぶ読み出し」として渡す書き方
        this.provider = new DaoAuthenticationProvider(this::loadUser);
        this.provider.setPasswordEncoder(passwordEncoder);
    }

    /**
     * ログインの名前とパスワードを確かめる。
     *
     * @return ログインできるときは利用する人、できないときは空(理由は返さない)
     */
    public Optional<LoginUser> login(String loginName, String password) {
        boolean matched = matches(loginName, password);
        LoginAttemptService.Attempt attempt = attempts.record(loginName, matched);
        UserAccount user = attempt.user();
        if (attempt.outcome() == LoginAttemptService.Outcome.SUCCESS) {
            operationLog.loginSucceeded(user.id());
            return Optional.of(toLoginUser(user));
        }
        operationLog.loginFailed(user == null ? null : user.id());
        if (attempt.outcome() == LoginAttemptService.Outcome.NOW_LOCKED) {
            operationLog.locked(user.id());
        }
        return Optional.empty();
    }

    /** 名前とパスワードが合うかを、部品の照合の仕組みで確かめる。データベースの失敗は「違う」とせず、例外のまま上げる。 */
    private boolean matches(String loginName, String password) {
        try {
            provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(loginName, password));
            return true;
        } catch (BadCredentialsException e) {
            // 名前がないときと、パスワードが違うときの両方がここに来る
            return false;
        }
    }

    /** 照合の仕組みが呼ぶ読み出し。名前がないときは例外にする(仕組みは偽のハッシュと照合する)。 */
    private UserDetails loadUser(String loginName) {
        Optional<UserAccount> found = loginName.indexOf('\0') >= 0
                ? Optional.empty()
                : users.findByLoginName(loginName);
        return found
                .map(user -> User.withUsername(user.loginName())
                        .password(user.passwordHash())
                        .authorities(List.of())
                        .build())
                .orElseThrow(() -> new UsernameNotFoundException("利用する人がいない"));
    }

    /** 表の1行から、ログインの状態に覚える形を作る。パスワードのハッシュは移さない。 */
    private static LoginUser toLoginUser(UserAccount user) {
        List<Role> roles = new ArrayList<>();
        if (user.isApplicant()) {
            roles.add(Role.APPLICANT);
        }
        if (user.isApprover()) {
            roles.add(Role.APPROVER);
        }
        return new LoginUser(user.id(), user.loginName(), user.displayName(), List.copyOf(roles));
    }
}
