/*
 * 役割: 利用する人の一覧の確かめを、境目の入力で壊れる前提で試す(壊す役のテスト)。
 * 存在理由: 確かめを通ったのにログインで扱えない値や、空白・改行の見分けの抜けがないかを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.expense.repository.UserRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 一覧の確かめの境目。 */
class UserListBreakerTest {

    private static final String HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHQ$aGFzaGhhc2g";

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private final UserRepository users = mock(UserRepository.class);

    private final UserRegistrationService service =
            new UserRegistrationService(users, JsonMapper.shared(), VALIDATOR);

    /** 形の正しい1人分を作り、指定の項目だけを差し替える。 */
    private static Map<String, Object> item(String field, Object value) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("loginName", "taro");
        item.put("displayName", "表示の名前");
        item.put("roles", List.of("APPLICANT"));
        item.put("email", "taro@example.com");
        item.put("passwordHash", HASH);
        item.put(field, value);
        return item;
    }

    /** その1人だけの一覧が例外で止まり、登録されないことを確かめる。 */
    private void assertStops(String field, Object value) {
        String json = JsonMapper.shared().writeValueAsString(List.of(item(field, value)));
        assertThrows(UserListException.class, () -> service.register(json), field + "=" + value);
        verify(users, never()).insertIfAbsent(any());
    }

    /**
     * 観点2(処理の設計書「一覧と登録」: ハッシュが決めた方式の形、「最初のパスワード」: ソルト16バイト・出力32バイト)。
     * 形の確かめを通るが、ソルトと出力が1バイトのハッシュは、登録の前に止まる。
     * (通ってしまうと、その人のログインの照合で部品が例外を出す)
     */
    @Test
    void hashWithTooShortSaltAndOutputStops() {
        assertStops("passwordHash", "$argon2id$v=19$m=19456,t=2,p=1$AA$AA");
    }

    /**
     * 観点2(処理の設計書「一覧と登録」: ハッシュが決めた方式の形)。
     * Base64 として読めない長さ(1文字)のソルトと出力は、登録の前に止まる。
     */
    @Test
    void hashWithUndecodablePartsStops() {
        assertStops("passwordHash", "$argon2id$v=19$m=19456,t=2,p=1$a$b");
    }

    /**
     * 観点2(処理の設計書「一覧と登録」: 改行などの制御文字がないこと)。
     * 行の区切り(U+2028、U+2029)を含むメールアドレスは止まる。
     */
    @Test
    void emailWithLineSeparatorStops() {
        assertStops("email", "taro\u2028@example.com");
        assertStops("email", "taro@example.com\u2029");
    }

    /**
     * 観点2(処理の設計書「一覧と登録」: 空白に全角の空白を含める、メールアドレスの形)。
     * 前後に全角の空白があるメールアドレスは止まる。
     */
    @Test
    void emailWithSurroundingFullWidthSpaceStops() {
        assertStops("email", "　taro@example.com");
        assertStops("email", "taro@example.com　");
    }

    /**
     * 観点2(処理の設計書「一覧と登録」: ログインの名前の前後に空白がない)。
     * 前後に、改行できない空白(U+00A0)がある名前は止まる。
     */
    @Test
    void loginNameWithSurroundingNoBreakSpaceStops() {
        assertStops("loginName", "\u00A0taro");
        assertStops("loginName", "taro\u00A0");
    }
}
