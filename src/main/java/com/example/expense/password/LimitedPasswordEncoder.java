/*
 * 役割: 照合の部品を、同時に動く数を限って使う。
 * 存在理由: Argon2id は1回で 19 MiB を使うので、重なったときのメモリーを抑えるため。
 */
package com.example.expense.password;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.springframework.security.crypto.password.PasswordEncoder;

/** 同時の数を限る照合の部品。超えた分は、前の計算が終わるのを待つ。 */
public class LimitedPasswordEncoder implements PasswordEncoder {

    private final PasswordEncoder delegate;

    /** 使える「席」の数を数える仕組み。 */
    private final Semaphore permits;

    /** 中で使う照合の部品と、同時に動かす数の上限を受け取る。 */
    public LimitedPasswordEncoder(PasswordEncoder delegate, int limit) {
        this.delegate = delegate;
        // true は、待った順に通す指定
        this.permits = new Semaphore(limit, true);
    }

    /** ハッシュを作る。照合と同じだけメモリーを使うので、同じ数の制限を掛ける。 */
    @Override
    public String encode(CharSequence rawPassword) {
        return limited(() -> delegate.encode(rawPassword));
    }

    /** 偽のハッシュとの照合も、ここを通るので、同じ数に入る。 */
    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        return limited(() -> delegate.matches(rawPassword, encodedPassword));
    }

    // <T> は、戻り値の型を呼ぶ側に合わせる書き方。Supplier は「呼ぶと値を返す処理」
    private <T> T limited(Supplier<T> work) {
        permits.acquireUninterruptibly();
        try {
            return work.get();
        } finally {
            permits.release();
        }
    }
}
