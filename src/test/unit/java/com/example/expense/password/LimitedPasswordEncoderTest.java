/*
 * 役割: 同時の数を限る照合の部品の単体のテスト。
 * 存在理由: 同時に動くのが4件までであることと、照合が失敗しても席が返ることを確かめるため。
 */
package com.example.expense.password;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

/** 同時の数を限る部品。 */
class LimitedPasswordEncoderTest {

    /** 照合と、ハッシュを作る処理を合わせて、同時に動くのが4件までであることを確かめる。 */
    @Test
    void atMostFourRunAtOnce() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger max = new AtomicInteger();
        CountDownLatch fourStarted = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        // 照合の代わりに、合図があるまで止まる偽物
        PasswordEncoder slow = new PasswordEncoder() {
            /** 照合と同じように止まるため、下の matches を呼ぶ。 */
            @Override
            public String encode(CharSequence raw) {
                matches(raw, null);
                return "x";
            }

            /** 同時に動いている数を数え、合図があるまで止まる。 */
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
        LimitedPasswordEncoder encoder = new LimitedPasswordEncoder(slow, PasswordHashing.CONCURRENT_MATCHES);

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

    /** 照合が例外を出しても、席が返ることを確かめる。 */
    @Test
    void permitIsReturnedWhenMatchingThrows() {
        PasswordEncoder broken = new PasswordEncoder() {
            /** 失敗する部品の代わりに、例外を出す。 */
            @Override
            public String encode(CharSequence raw) {
                throw new IllegalStateException();
            }

            /** 失敗する部品の代わりに、例外を出す。 */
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
