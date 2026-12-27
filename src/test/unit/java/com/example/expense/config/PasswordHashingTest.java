/*
 * 役割: 照合の部品の設定の単体のテスト。
 * 存在理由: m、t、p などを明示した設定であることと、パスワードの長さの上限を確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** 照合の部品。 */
class PasswordHashingTest {

    /** 作るハッシュが、決めた方式、設定の値、長さであることを確かめる。 */
    @Test
    void hashUsesDecidedSettings() {
        String[] parts = PasswordHashing.argon2().encode("pw").split("\\$");

        assertEquals("argon2id", parts[1]);
        assertEquals("v=19", parts[2]);
        assertEquals("m=19456,t=2,p=1", parts[3]);
        assertEquals(16, Base64.getDecoder().decode(parts[4]).length);
        assertEquals(32, Base64.getDecoder().decode(parts[5]).length);
    }

    /** アプリの照合の部品が、数を限った Argon2id だけであることを確かめる。 */
    @Test
    void applicationEncoderIsLimitedArgon2Only() {
        PasswordEncoder encoder = new SecurityConfig().passwordEncoder();

        assertInstanceOf(LimitedPasswordEncoder.class, encoder);
        assertInstanceOf(org.springframework.security.crypto.argon2.Argon2PasswordEncoder.class,
                ReflectionTestUtils.getField(encoder, "delegate"));
        assertTrue(encoder.matches("pw", encoder.encode("pw")));
        // 方式を見分ける仕組みではないので、{noop} の値は通らない
        assertFalse(encoder.matches("pw", "{noop}pw"));
    }

    /** パスワードの長さの上限の境目を確かめる。 */
    @Test
    void passwordLengthLimit() {
        assertFalse(PasswordHashing.isTooLong("\uD842\uDFB7".repeat(128)));
        assertTrue(PasswordHashing.isTooLong("a".repeat(129)));
    }
}
