/*
 * 役割: ログインの状態の値と、データベースに置くバイトの並びを、行き来させる部品。
 * 存在理由: 部品(Spring Session)の初めの変え方(Java の直列化)をやめ、「ログインした人」と「CSRF トークン」の
 * 2種類の決まった形の JSON だけを書き、その2種類だけを読むため。データベースの値を書き換えられても、
 * アプリが決めていない部品は組み立てない。値の中の種類の印は、決めた2つの言葉のどちらかで、
 * 組み立てる部品の名前は値に書かず、値から読むこともしない。
 */
package com.example.expense.security;

import com.example.expense.log.OperationLog;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * ログインの状態の値の変え方。部品は {@code Object} と {@code byte[]} の間の2つの向きだけを呼ぶ。
 * 汎用の変え方の部品({@code GenericConversionService})は使わない。失敗の例外の文に、値が入るためである。
 */
public class SessionValueConverter implements ConversionService {

    /** 保存用の JSON の部品。API の入力と応答に使うものとは別に持ち、その設定を変えない。 */
    private final JsonMapper json = JsonMapper.builder()
            // 同じ項目が重なっていたら断る
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            // JSON のあとに余分な文字があれば断る
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final OperationLog operationLog;

    /** 読めなかったことを残す、操作の記録の部品を受け取る。 */
    public SessionValueConverter(OperationLog operationLog) {
        this.operationLog = operationLog;
    }

    /** バイトの並びにする向きと、バイトの並びから組み立てる向きだけを、変えられると答える。 */
    @Override
    public boolean canConvert(Class<?> sourceType, Class<?> targetType) {
        return targetType == byte[].class || (sourceType == byte[].class && targetType == Object.class);
    }

    /** 型の説明(TypeDescriptor)で聞かれたときも、型だけを見て同じ答えにする。 */
    @Override
    public boolean canConvert(TypeDescriptor sourceType, TypeDescriptor targetType) {
        return canConvert(sourceType.getType(), targetType.getType());
    }

    /** 受け取る型だけを指定して値を変える。部品が呼ぶ形(下の convert)と同じ決まりで変える。 */
    // <T> は、呼ぶ側が指定した型で返す書き方
    @Override
    @SuppressWarnings("unchecked")
    public <T> T convert(Object source, Class<T> targetType) {
        return (T) change(source, targetType);
    }

    /** 部品が呼ぶのは、この形。 */
    @Override
    public Object convert(Object source, TypeDescriptor sourceType, TypeDescriptor targetType) {
        return change(source, targetType.getType());
    }

    /** 変える向きを、受け取る型で決める。 */
    private Object change(Object source, Class<?> targetType) {
        if (source == null) {
            return null;
        }
        if (targetType == byte[].class) {
            return write(source);
        }
        // instanceof の後ろの名前は、型が合ったときにその型として使える変数
        if (targetType == Object.class && source instanceof byte[] bytes) {
            return read(bytes);
        }
        throw new IllegalArgumentException("ログインの状態の値の、決めていない向きの変え方です");
    }

    /**
     * 値を、決まった形の JSON にする。2種類のほかのものは、例外にして保存させない
     * (作り間違いのときにだけ起きる)。例外の文に値を入れない。
     */
    private byte[] write(Object value) {
        ObjectNode node = json.createObjectNode();
        Optional<ObjectNode> written = Optional.empty();
        if (value instanceof SecurityContext context) {
            written = StoredLoginUser.from(context).map(stored -> stored.write(node));
        } else if (value instanceof DefaultCsrfToken token) {
            written = StoredCsrfToken.from(token).map(stored -> stored.write(node));
        }
        return json.writeValueAsBytes(written.orElseThrow(
                () -> new IllegalArgumentException("ログインの状態に保存できない種類か形の値です")));
    }

    /**
     * バイトの並びから、値を組み立てる。決まった形でなければ、何も組み立てずに null を返し、記録を残す。
     * 部品は、null を「その値はない」と扱う。例外は外に出さず、例外の文も値も記録しない。
     */
    private Object read(byte[] bytes) {
        Optional<Object> value;
        try {
            // 初めの指定の読み取り役は、文字として壊れた並びを読み替えずに、例外にする
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            value = build(json.readTree(text));
        } catch (CharacterCodingException | RuntimeException e) {
            value = Optional.empty();
        }
        if (value.isEmpty()) {
            operationLog.sessionUnreadable();
            return null;
        }
        return value.get();
    }

    /** 種類の印を見て、2つの形のどちらかで読み、アプリのコードで部品を組み立てる。 */
    private static Optional<Object> build(JsonNode node) {
        JsonNode kind = node.path(StoredValues.KIND);
        if (!kind.isString()) {
            return Optional.empty();
        }
        // switch の -> は、当たった行の値をそのまま結果にする書き方
        return switch (kind.stringValue()) {
            case StoredLoginUser.KIND_VALUE -> StoredLoginUser.read(node).map(StoredLoginUser::toSecurityContext);
            case StoredCsrfToken.KIND_VALUE -> StoredCsrfToken.read(node).map(StoredCsrfToken::toCsrfToken);
            default -> Optional.empty();
        };
    }
}
