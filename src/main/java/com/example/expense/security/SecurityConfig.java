/*
 * 役割: Spring Security の設定と、認証に使う部品の用意。
 * 存在理由: ログインの要る入口と要らない入口、CSRF の防止、セキュリティヘッダーを1か所で決めるため。
 */
package com.example.expense.security;

import com.example.expense.domain.Role;
import com.example.expense.log.OperationLog;
import com.example.expense.password.LimitedPasswordEncoder;
import com.example.expense.password.PasswordHashing;
import com.example.expense.web.SecurityHeaders;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.ConversionService;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.session.IndexResolver;
import org.springframework.session.Session;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.session.web.http.HttpSessionIdResolver;

/** 守りの設定。 */
// @Configuration は部品の用意を書くクラスの印。@Bean の付いたメソッドの戻り値が部品になる
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** 照合の部品。Argon2id だけを使い、同時の数を限る。 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new LimitedPasswordEncoder(PasswordHashing.argon2(), PasswordHashing.CONCURRENT_MATCHES);
    }

    /** CSRF トークンは、ログインの状態に覚える(決定の記録 0001)。CSRF トークンでない値は「ない」とする。 */
    @Bean
    public CsrfTokenRepository csrfTokenRepository(OperationLog operationLog) {
        return new CheckedCsrfTokenRepository(operationLog);
    }

    /**
     * ログインの状態の値の変え方。部品(Spring Session)は、この名前(メソッドの名前)の部品があれば使う。
     * defaultCandidate = false は、名前を指定しないところには、この部品を渡さない指定である。
     */
    @Bean(defaultCandidate = false)
    public ConversionService springSessionConversionService(OperationLog operationLog) {
        return new SessionValueConverter(operationLog);
    }

    /** ログインの状態を保存するときの、ログインの名前の取り出し方。 */
    @Bean
    public IndexResolver<Session> sessionIndexResolver() {
        return new LoginNameIndexResolver();
    }

    /**
     * ログインの状態を示す Cookie の指定。
     * Secure は、通信の見分けによらず、常に付ける。
     */
    @Bean
    public CookieSerializer cookieSerializer() {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setUseHttpOnlyCookie(true);
        serializer.setUseSecureCookie(true);
        serializer.setSameSite("Lax");
        return serializer;
    }

    /**
     * ログインの状態の番号を Cookie から取り出す部品。画面のファイルを配るだけの要求では、番号を「ない」とする。
     * この部品を用意すると、上の Cookie の指定は自動では使われないので、ここで渡す。
     */
    @Bean
    public HttpSessionIdResolver sessionIdResolver(CookieSerializer cookieSerializer) {
        return new ScreenFileSessionIdResolver(cookieSerializer);
    }

    /** 入口の許可と守りの作り。CORS(ほかのサイトからの読み取り)の許可は書かない。 */
    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http, CsrfTokenRepository csrfTokens, SecurityErrorHandlers errors) {
        // x -> ... は、設定の係を受け取って指定する短い書き方
        http.csrf(csrf -> csrf.csrfTokenRepository(csrfTokens))
                .authorizeHttpRequests(requests -> requests
                        // 内部で回したエラーの処理だけを通す。外からの /error は、下の denyAll で拒む
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, ScreenFiles.SCREEN_FILES).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/csrf-token").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/logout").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/me").authenticated()
                        // 先に書いた指定が勝つので、pending が {番号} の許可に当たらないように、前に書く
                        .requestMatchers(RestrictedEndpoints.APPROVER_ONLY).hasRole(Role.APPROVER.name())
                        .requestMatchers(RestrictedEndpoints.APPLICANT_ONLY).hasRole(Role.APPLICANT.name())
                        .requestMatchers(RestrictedEndpoints.DETAIL)
                        .hasAnyRole(Role.APPLICANT.name(), Role.APPROVER.name())
                        .anyRequest().denyAll())
                // 部品が用意する既定の入口は使わない
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .headers(headers -> headers.contentSecurityPolicy(
                        policy -> policy.policyDirectives(SecurityHeaders.CONTENT_SECURITY_POLICY)))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors));
        return http.build();
    }
}
