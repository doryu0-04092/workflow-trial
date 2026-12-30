/*
 * 役割: ログインの状態の値の変え方の単体のテスト。
 * 存在理由: 2種類の決まった形だけを書き、それだけを読むことと、書き換えられた値から何も組み立てないことを確かめるため。
 */
package com.example.expense.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.expense.domain.LoginUser;
import com.example.expense.domain.Role;
import com.example.expense.log.OperationLog;
import com.example.expense.support.SerializedProbe;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import tools.jackson.databind.json.JsonMapper;

/** ログインの状態の値の変え方。 */
class SessionValueConverterTest {

    private static final String TOKEN = "0f8fad5b-d9cb-469f-a165-70867728950e";

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    private final OperationLog log = mock(OperationLog.class);

    private final SessionValueConverter converter = new SessionValueConverter(log);

    /** 部品(Spring Session)と同じ呼び方で、バイトの並びにする。 */
    private byte[] write(Object value) {
        return (byte[]) converter.convert(
                value, TypeDescriptor.valueOf(Object.class), TypeDescriptor.valueOf(byte[].class));
    }

    /** 部品(Spring Session)と同じ呼び方で、バイトの並びから組み立てる。 */
    private Object read(byte[] bytes) {
        return converter.convert(bytes, TypeDescriptor.valueOf(byte[].class), TypeDescriptor.valueOf(Object.class));
    }

    private Object read(String json) {
        return read(json.getBytes(StandardCharsets.UTF_8));
    }

    /** ログインのとき(AuthController.startSession)と同じ形の認証の情報。 */
    private static SecurityContext context(LoginUser user) {
        return new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(
                user, null, user.roles().stream()
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role.name()))
                        .toList()));
    }

    private static LoginUser user() {
        return new LoginUser(7, "taro", "山田 太郎", List.of(Role.APPLICANT, Role.APPROVER));
    }

    /** 項目を差し替えられる、ログインした人の JSON。引数は、JSON の値をそのまま書いた文字。 */
    private static String loginJson(String id, String loginName, String displayName, String roles) {
        return "{\"kind\":\"loginUser\",\"id\":" + id + ",\"loginName\":" + loginName
                + ",\"displayName\":" + displayName + ",\"roles\":" + roles + "}";
    }

    private static final String LOGIN = loginJson("1", "\"a\"", "\"b\"", "[\"APPLICANT\"]");

    private static final String CSRF = "{\"kind\":\"csrfToken\",\"token\":\"" + TOKEN + "\"}";

    /** 値を、項目の名前と値の組にして比べる。項目の順番には頼らない。 */
    private static Map<?, ?> map(byte[] bytes) {
        return JsonMapper.shared().readValue(bytes, Map.class);
    }

    /** ログインした人が、決まった項目の JSON になり、同じ認証の情報に戻ることを確かめる。 */
    @Test
    void loginUserRoundTrip() {
        byte[] bytes = write(context(user()));

        assertEquals(Map.of("kind", "loginUser", "id", 7, "loginName", "taro", "displayName", "山田 太郎",
                "roles", List.of("APPLICANT", "APPROVER")), map(bytes));
        SecurityContext restored = assertInstanceOf(SecurityContext.class, read(bytes));
        assertEquals(context(user()), restored);
        Authentication authentication = restored.getAuthentication();
        assertTrue(authentication.isAuthenticated());
        assertNull(authentication.getCredentials());
        assertEquals(user(), authentication.getPrincipal());
        verifyNoInteractions(log);
    }

    /** CSRF トークンが、値だけの JSON になり、部品の初めの名前を持つ CSRF トークンに戻ることを確かめる。 */
    @Test
    void csrfTokenRoundTrip() {
        CsrfToken generated = new HttpSessionCsrfTokenRepository().generateToken(new MockHttpServletRequest());

        byte[] bytes = write(generated);

        assertEquals(Map.of("kind", "csrfToken", "token", generated.getToken()), map(bytes));
        DefaultCsrfToken restored = assertInstanceOf(DefaultCsrfToken.class, read(bytes));
        assertEquals(generated.getToken(), restored.getToken());
        assertEquals(generated.getHeaderName(), restored.getHeaderName());
        assertEquals(generated.getParameterName(), restored.getParameterName());
        // 値が記録に出ないことは、この部品が文字にしても値を出さないことに頼る
        assertFalse(restored.toString().contains(generated.getToken()));
        verifyNoInteractions(log);
    }

    /** 境目の値と、長い表示の名前は、断らないことを確かめる。 */
    @Test
    void acceptsBoundaryValues() {
        for (String json : new String[] {
            LOGIN, CSRF, LOGIN + " \n",
            loginJson("9223372036854775807", "\"a\"", "\"b\"", "[\"APPROVER\"]"),
            loginJson("1", "\"" + WIDE.repeat(100) + "\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\"", "\"" + "長".repeat(100_000) + "\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\"", "\" \"", "[\"APPLICANT\"]")}) {
            assertTrue(read(json) != null, json.substring(0, Math.min(80, json.length())));
        }
        verifyNoInteractions(log);
    }

    /** 決まった形でない値からは何も組み立てず、例外も出さず、読めなかったことを1回ずつ記録することを確かめる。 */
    @Test
    void rejectsEverythingButTheDecidedShapes() throws IOException {
        String[] rejected = {
            // クラスの名前を書き足した形、クラスの名前を種類にした形
            "{\"@class\":\"com.example.expense.domain.LoginUser\"," + LOGIN.substring(1),
            "[\"java.util.ArrayList\",[]]",
            LOGIN.replace("\"loginUser\"", "\"com.example.expense.domain.LoginUser\""),
            // 種類の印が知らないもの、ない、文字でない
            LOGIN.replace("\"loginUser\"", "\"admin\""),
            LOGIN.replace("\"loginUser\"", "\"LOGINUSER\""),
            LOGIN.replace("\"loginUser\"", "1"),
            LOGIN.replace("\"loginUser\"", "null"),
            LOGIN.replace("\"kind\":\"loginUser\",", ""),
            // 種類と中身の食い違い
            LOGIN.replace("\"loginUser\"", "\"csrfToken\""),
            CSRF.replace("\"csrfToken\"", "\"loginUser\""),
            // 足りない項目
            LOGIN.replace("\"id\":1,", ""),
            LOGIN.replace("\"loginName\":\"a\",", ""),
            LOGIN.replace("\"displayName\":\"b\",", ""),
            LOGIN.replace(",\"roles\":[\"APPLICANT\"]", ""),
            "{\"kind\":\"csrfToken\"}",
            // 余分な項目
            LOGIN.replace("}", ",\"password\":\"x\"}"),
            CSRF.replace("}", ",\"headerName\":\"X-OTHER\"}"),
            // 同じ項目の重なり
            LOGIN.replace("\"id\":1,", "\"id\":1,\"id\":2,"),
            LOGIN.replace("{", "{\"kind\":\"loginUser\","),
            CSRF.replace("}", ",\"token\":\"" + TOKEN + "\"}"),
            // JSON のあとの余分な文字
            LOGIN + "x", LOGIN + "{}", LOGIN + " null", CSRF + "]",
            // 番号: 型が違う、小数、範囲の外
            loginJson("\"1\"", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1.0", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1e0", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("true", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("null", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("0", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("-1", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("9223372036854775808", "\"a\"", "\"b\"", "[\"APPLICANT\"]"),
            // 名前: 型が違う、空、100文字を超える、壊れた文字
            loginJson("1", "1", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "null", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"" + "a".repeat(101) + "\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"" + WIDE.repeat(101) + "\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\\ud800\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\"", "1", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\"", "null", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\"", "\"\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\"", "\"\\udc00\"", "[\"APPLICANT\"]"),
            // 名前: U+0000(PostgreSQL の文字の列に入れられない文字)を含む
            loginJson("1", "\"a\\u0000\"", "\"b\"", "[\"APPLICANT\"]"),
            loginJson("1", "\"a\"", "\"b\\u0000\"", "[\"APPLICANT\"]"),
            // 役割: 並びでない、空、知らない名前、数、重なり
            loginJson("1", "\"a\"", "\"b\"", "\"APPLICANT\""),
            loginJson("1", "\"a\"", "\"b\"", "null"),
            loginJson("1", "\"a\"", "\"b\"", "{}"),
            loginJson("1", "\"a\"", "\"b\"", "[]"),
            loginJson("1", "\"a\"", "\"b\"", "[\"ADMIN\"]"),
            loginJson("1", "\"a\"", "\"b\"", "[\"applicant\"]"),
            loginJson("1", "\"a\"", "\"b\"", "[\" APPLICANT \"]"),
            loginJson("1", "\"a\"", "\"b\"", "[0]"),
            loginJson("1", "\"a\"", "\"b\"", "[\"0\"]"),
            loginJson("1", "\"a\"", "\"b\"", "[null]"),
            loginJson("1", "\"a\"", "\"b\"", "[\"APPLICANT\",\"APPLICANT\"]"),
            // CSRF トークン: 型と形が違う
            CSRF.replace("\"" + TOKEN + "\"", "1"),
            CSRF.replace("\"" + TOKEN + "\"", "null"),
            CSRF.replace(TOKEN, ""),
            CSRF.replace(TOKEN, "abc"),
            CSRF.replace(TOKEN, TOKEN.toUpperCase()),
            CSRF.replace(TOKEN, TOKEN.substring(1)),
            CSRF.replace(TOKEN, TOKEN + "0"),
            CSRF.replace(TOKEN, TOKEN + "\\n"),
            // 空の値、壊れた文字、項目の組でないもの
            "", " ", "null", "{}", "[]", "1", "\"loginUser\"", "{", "{\"kind\":", "\u0000"};

        for (String json : rejected) {
            assertNull(read(json), json);
        }
        // 文字として壊れた並び、ほかの文字の形、前の形(Java の直列化)の値
        ByteArrayOutputStream previous = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(previous)) {
            out.writeObject(new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", TOKEN));
        }
        byte[] brokenName = LOGIN.getBytes(StandardCharsets.UTF_8);
        brokenName[LOGIN.indexOf("\"a\"") + 1] = (byte) 0xff;
        byte[] probe = SerializedProbe.resetAndSerialize();
        List<byte[]> rejectedBytes = List.of(
                new byte[] {(byte) 0xff, (byte) 0xfe}, brokenName, LOGIN.getBytes(StandardCharsets.UTF_16),
                previous.toByteArray(), probe);
        for (byte[] bytes : rejectedBytes) {
            assertNull(read(bytes));
        }

        assertFalse(SerializedProbe.built());
        verify(log, times(rejected.length + rejectedBytes.size())).sessionUnreadable();
    }

    /** 2種類のほかのものは、保存せずに例外にし、例外の文に値を入れないことを確かめる。 */
    @Test
    void refusesToWriteOtherValues() {
        String secret = "secret-value";
        LoginUser user = new LoginUser(1, secret, secret, List.of(Role.APPLICANT));
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_APPLICANT"));
        var withCredentials = UsernamePasswordAuthenticationToken.authenticated(user, secret, authorities);
        var withDetails = UsernamePasswordAuthenticationToken.authenticated(user, null, authorities);
        withDetails.setDetails(secret);
        Object[] others = {
            secret, 1, new byte[] {1}, Map.of("token", secret), user,
            new SecurityContextImpl(),
            new SecurityContextImpl(new TestingAuthenticationToken(user, null, "ROLE_APPLICANT")),
            new SecurityContextImpl(UsernamePasswordAuthenticationToken.unauthenticated(user, null)),
            new SecurityContextImpl(withCredentials),
            new SecurityContextImpl(withDetails),
            new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(secret, null, authorities)),
            // 役割と権限が食い違う形
            new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(
                    user, null, List.of(new SimpleGrantedAuthority("ROLE_APPROVER")))),
            new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of())),
            // 部品の初めの形でない CSRF トークン
            new DefaultCsrfToken("X-OTHER", "_csrf", TOKEN),
            new DefaultCsrfToken("X-CSRF-TOKEN", "other", TOKEN),
            new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", secret),
            mock(CsrfToken.class)};

        for (Object value : others) {
            IllegalArgumentException refused =
                    assertThrows(IllegalArgumentException.class, () -> write(value), value.getClass().getName());
            assertFalse(refused.getMessage().contains(secret), refused.getMessage());
            assertFalse(refused.getMessage().contains(TOKEN), refused.getMessage());
        }
        verifyNoInteractions(log);
    }

    /** null はそのまま null で、決めていない向きの変え方はしないことを確かめる。 */
    @Test
    void convertsOnlyBetweenObjectAndBytes() {
        assertNull(write(null));
        assertNull(read((byte[]) null));
        assertTrue(converter.canConvert(Object.class, byte[].class));
        assertTrue(converter.canConvert(byte[].class, Object.class));
        assertFalse(converter.canConvert(String.class, Integer.class));
        assertThrows(IllegalArgumentException.class, () -> converter.convert("1", Integer.class));
        assertEquals(TOKEN, ((CsrfToken) converter.convert(CSRF.getBytes(StandardCharsets.UTF_8), Object.class))
                .getToken());
        assertTrue(converter.convert(new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", UUID.randomUUID().toString()),
                byte[].class).length > 0);
    }
}
