/*
 * 役割: 「組み立てられたら印が残る」試験用の部品。Java の直列化の形にして、データベースの値に書き込むために使う。
 * 存在理由: データベースの値を書き換えられたとき、アプリが決めていない部品を組み立てないことを、
 * テストで見分けられるようにするため。
 */
package com.example.expense.support;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.concurrent.atomic.AtomicBoolean;

/** 組み立てられたら印を立てる部品。 */
public final class SerializedProbe implements Serializable {

    // Java の直列化で使う、形の版の番号
    private static final long serialVersionUID = 1L;

    /** 組み立てられたら真。サーバーの別のスレッドからも見える形にする。 */
    private static final AtomicBoolean BUILT = new AtomicBoolean();

    /** 印を消してから、この部品を直列化した値を返す。 */
    public static byte[] resetAndSerialize() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(new SerializedProbe());
        }
        BUILT.set(false);
        return bytes.toByteArray();
    }

    /** 組み立てられたことがあれば真。 */
    public static boolean built() {
        return BUILT.get();
    }

    /** Java の初めの読み方で読む。テストが危険を見つけられることを確かめるためだけに使う。 */
    public static void readWithJavaDefault(byte[] bytes) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            in.readObject();
        }
    }

    /** Java の直列化が、この部品を組み立てるときに呼ぶ決まった形のメソッド。 */
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        BUILT.set(true);
    }
}
