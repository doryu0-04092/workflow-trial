/*
 * 役割: ログイン(API-1)、ログアウト(API-2)、自分の確認(API-3)、CSRF トークンの受け取り(API-10)の受け口。
 * 存在理由: HTTP の受け渡し(入力の形の確認、サービスの呼び出し、応答の形、ログインの状態の作り直し)をまとめる。
 */
package com.example.expense.controller;

import com.example.expense.domain.LoginUser;
import com.example.expense.dto.CsrfTokenResponse;
import com.example.expense.dto.ErrorResponse;
import com.example.expense.dto.LoginRequest;
import com.example.expense.dto.UserResponse;
import com.example.expense.log.OperationLog;
import com.example.expense.service.LoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** ログインに関わる API。 */
// @RestController は、戻り値を応答の本文(JSON)にする受け口の印
@RestController
public class AuthController {

    private final LoginService loginService;

    private final OperationLog operationLog;

    private final CsrfTokenRepository csrfTokens;

    /** ログインの情報を、ログインの状態に保存する部品。 */
    private final SecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    /** ログインのサービス、操作の記録、CSRF トークンの保存先を受け取る。 */
    public AuthController(LoginService loginService, OperationLog operationLog, CsrfTokenRepository csrfTokens) {
        this.loginService = loginService;
        this.operationLog = operationLog;
        this.csrfTokens = csrfTokens;
    }

    /** ログインする。失敗したときは、今のログインの状態に触れない。 */
    @PostMapping("/api/login")
    public ResponseEntity<Object> login(
            @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        List<String> invalid = body.invalidFields();
        if (!invalid.isEmpty()) {
            return ResponseEntity.badRequest().body(ErrorResponse.invalidInput(invalid));
        }
        Optional<LoginUser> user = loginService.login(body.loginNameText(), body.passwordText());
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ErrorResponse.LOGIN_FAILED);
        }
        startSession(user.get(), request, response);
        return ResponseEntity.ok(toResponse(user.get()));
    }

    /**
     * ログインの本文が JSON として読めないか、null のときは、E-7(欄は両方)を返す。
     * 読めなかった中身は返さず、記録もしない。
     */
    // 受け口のクラスの中の @ExceptionHandler は、このクラスの例外にだけ、全体の扱いより先に使われる
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableLoginBody() {
        return ResponseEntity.badRequest().body(ErrorResponse.invalidInput(List.of("loginName", "password")));
    }

    /** ログアウトする。ログインの状態を消す(CSRF トークンも一緒に消える)。 */
    @PostMapping("/api/logout")
    public ResponseEntity<Void> logout(
            @AuthenticationPrincipal LoginUser user,
            Authentication authentication,
            HttpServletRequest request,
            HttpServletResponse response) {
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        operationLog.loggedOut(user.id());
        return ResponseEntity.noContent().build();
    }

    /** 自分の表示の名前と役割を返す。 */
    @GetMapping("/api/me")
    public UserResponse me(@AuthenticationPrincipal LoginUser user) {
        return toResponse(user);
    }

    /** CSRF トークンを返す。ログインの前なら、ログインの前の状態が作られる。 */
    @GetMapping("/api/csrf-token")
    public CsrfTokenResponse csrfToken(CsrfToken token) {
        return new CsrfTokenResponse(token.getToken(), token.getHeaderName());
    }

    /** 前の状態を引き継がずに、新しいログインの状態と CSRF トークンを作る。 */
    private void startSession(LoginUser user, HttpServletRequest request, HttpServletResponse response) {
        HttpSession previous = request.getSession(false);
        if (previous != null) {
            previous.invalidate();
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        // map と toList で、役割の名前を権限の形に変えて並べる
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user,
                null,
                user.roles().stream()
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role.name()))
                        .toList()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        csrfTokens.saveToken(csrfTokens.generateToken(request), request, response);
    }

    /** ログインしている人から、応答に出してよい表示の名前と役割だけを取り出す。 */
    private static UserResponse toResponse(LoginUser user) {
        return new UserResponse(user.displayName(), user.roles());
    }
}
