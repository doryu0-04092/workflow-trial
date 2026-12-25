/*
 * 役割: 照合の部品の設定と、同時の数を限る部品の単体のテスト。
 * 存在理由: m、t、p などを明示した設定であることと、同時に動くのが4件までであることを確かめるため。
 */
package com.example.expense.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** 照合の部品。 */
class PasswordHashingTest {

    @Test
    void hashUsesDecidedSettings() {
        String[] parts = PasswordHashing.argon2().encode("pw").split("\\$");

        assertEquals("argon2id", parts[1]);
        assertEquals("v=19", parts[2]);
        assertEquals("m=19456,t=2,p=1", parts[3]);
        assertEquals(16, Base64.getDecoder().decode(parts[4]).length);
        assertEquals(32, Base64.getDecoder().decode(parts[5]).length);
    }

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

    @Test
    void passwordLengthLimit() {
        assertFalse(PasswordHashing.isTooLong("\uD842\uDFB7".repeat(128)));
        assertTrue(PasswordHashing.isTooLong("a".repeat(129)));
    }

    @Test
    void atMostFourRunAtOnce() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger max = new AtomicInteger();
        CountDownLatch fourStarted = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        // 照合の代わりに、合図があるまで止まる偽物
        PasswordEncoder slow = new PasswordEncoder() {
            @Override
            public String encode(CharSequence raw) {
                matches(raw, null);
                return "x";
            }

            @Override
            public boolean matches(CharSequence raw, String encoded) {
                max.accumulateAndGet(running.incrementAndGet(), Math::max);
                fourStarted.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                running.decrementAndGet();
                return true;
            }
        };
        LimitedPasswordEncoder encoder = new LimitedPasswordEncoder(slow, SecurityConfig.CONCURRENT_MATCHES);

        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                futures.add(pool.submit(() -> encoder.matches("a", "b")));
                futures.add(pool.submit(() -> encoder.encode("a")));
            }
            assertTrue(fourStarted.await(10, TimeUnit.SECONDS));
            // 5件目が入れるなら入る時間を与える
            Thread.sleep(200);
            assertEquals(4, running.get());
            release.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }
        assertEquals(4, max.get());
    }

    @Test
    void permitIsReturnedWhenMatchingThrows() {
        PasswordEncoder broken = new PasswordEncoder() {
            @Override
            public String encode(CharSequence raw) {
                throw new IllegalStateException();
            }

            @Override
            public boolean matches(CharSequence raw, String encoded) {
                throw new IllegalStateException();
            }
        };
        LimitedPasswordEncoder encoder = new LimitedPasswordEncoder(broken, 1);

        assertThrows(IllegalStateException.class, () -> encoder.matches("a", "b"));
        // 席が返っていなければ、ここで止まる
        assertThrows(IllegalStateException.class, () -> encoder.encode("a"));
    }
}
