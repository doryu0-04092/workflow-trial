/*
 * 役割: 利用する人の一覧の確かめを、空白の範囲と壊れた文字の境目で、壊れる前提で試す(壊す役の3回目のテスト)。
 * 存在理由: 空白の範囲を広げた直し(1ef1b0e)が、一覧のすべての項目に同じように効いているかを確かめるため。
 * 受け入れたのは、壊れた文字を含むログインの名前の1件。扱いは、処理の設計書「一覧と登録」の使ってよい文字に書いた。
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
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 一覧の確かめの境目(3回目)。 */
class UserListBreaker3Test {

    /** ソルト16バイト、出力32バイトの、形の正しいハッシュ(照合はしないので、中身は意味のない値)。 */
    private static final String HASH = "$argon2id$v=19$m=19456,t=2,p=1$"
            + Base64.getEncoder().withoutPadding().encodeToString(new byte[16]) + "$"
            + Base64.getEncoder().withoutPadding().encodeToString(new byte[32]);

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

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
    private static void assertStops(String field, String value) {
        UserRepository users = mock(UserRepository.class);
        UserRegistrationService service = new UserRegistrationService(users, JsonMapper.shared(), VALIDATOR);
        String json = JsonMapper.shared().writeValueAsString(List.of(item(field, value)));
        assertThrows(UserListException.class, () -> service.register(json),
                field + "=U+" + Integer.toHexString(value.isEmpty() ? 0 : value.codePointAt(0)) + " len=" + value.length());
        verify(users, never()).insertIfAbsent(any());
    }

    /**
     * 観点2(API の仕様書 API-1「入力の扱い」: 対になっていないサロゲートは文字として正しくない値で、ログインでは E-7。
     * 処理の設計書「一覧と登録」: 形が崩れているときは、起動を止める)。
     * 対になっていないサロゲートを含むログインの名前は、ログインで必ず E-7 になり、その人は一度もログインできない。
     * 一覧の確かめで止まることを期待する(仕様は一覧での扱いを書いていないので、この読み方は相談役の判断に回す)。
     */
    @Test
    void loginNameWithUnpairedSurrogateStops() {
        assertStops("loginName", "taro\uD800");
        assertStops("loginName", "\uDC00taro");
    }
}
