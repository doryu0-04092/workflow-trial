/*
 * 役割: 先に読んだ本文を、後ろの処理にもう一度渡す要求。
 * 存在理由: 大きさの欄がない要求は、大きさを確かめるために本文を読んでしまうので、後ろの処理が今までどおり読めるようにするため。
 */
package com.example.expense.config;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 読んだ本文を持つ要求。 */
// HttpServletRequestWrapper は、元の要求に取り次ぎながら、一部の動きだけを差し替えるための土台
final class CachedBodyRequest extends HttpServletRequestWrapper {

    /** 本文の項目が、要求の値(パラメーター)になる形式。 */
    private static final String FORM_TYPE = "application/x-www-form-urlencoded";

    private final byte[] body;

    private ServletInputStream stream;

    private BufferedReader reader;

    /** 元の要求と、読み終えた本文を受け取る。 */
    CachedBodyRequest(HttpServletRequest request, byte[] body) {
        super(request);
        this.body = body;
    }

    /** 本文をバイトで読む口。元の要求と同じく、getReader のあとには使えない。 */
    @Override
    public ServletInputStream getInputStream() {
        if (reader != null) {
            throw new IllegalStateException("getReader のあとに getInputStream は使えません");
        }
        if (stream == null) {
            stream = newStream();
        }
        return stream;
    }

    /** 本文を文字で読む口。元の要求と同じく、getInputStream のあとには使えない。 */
    @Override
    public BufferedReader getReader() throws UnsupportedEncodingException {
        if (stream != null) {
            throw new IllegalStateException("getInputStream のあとに getReader は使えません");
        }
        if (reader == null) {
            reader = new BufferedReader(new InputStreamReader(newStream(), encoding()));
        }
        return reader;
    }

    @Override
    public String getParameter(String name) {
        String[] values = getParameterMap().get(name);
        return values == null ? null : values[0];
    }

    @Override
    public String[] getParameterValues(String name) {
        return getParameterMap().get(name);
    }

    @Override
    public Enumeration<String> getParameterNames() {
        return Collections.enumeration(getParameterMap().keySet());
    }

    /**
     * URL の値と、フォームの形式の POST の本文の値を合わせる。
     * 本文を先に読んだので、サーバーの部品は本文の値を作らない。ここで足して、今までと同じに見えるようにする。
     */
    @Override
    public Map<String, String[]> getParameterMap() {
        Map<String, String[]> fromUrl = super.getParameterMap();
        if (!isFormPost()) {
            return fromUrl;
        }
        Map<String, List<String>> merged = new LinkedHashMap<>();
        fromUrl.forEach((name, values) -> merged.put(name, new ArrayList<>(List.of(values))));
        for (String pair : new String(body, StandardCharsets.ISO_8859_1).split("&")) {
            addPair(merged, pair);
        }
        Map<String, String[]> result = new LinkedHashMap<>();
        merged.forEach((name, values) -> result.put(name, values.toArray(String[]::new)));
        return Collections.unmodifiableMap(result);
    }

    /** 本文がフォームの形式の POST なら真。 */
    private boolean isFormPost() {
        String type = getContentType();
        return "POST".equals(getMethod()) && type != null && FORM_TYPE.equals(type.split(";", 2)[0].trim());
    }

    /** 「名前=値」の1組を足す。名前がない組と、符号が正しくない組は、使わない。 */
    private void addPair(Map<String, List<String>> parameters, String pair) {
        int equals = pair.indexOf('=');
        String name = equals < 0 ? pair : pair.substring(0, equals);
        String value = equals < 0 ? "" : pair.substring(equals + 1);
        if (name.isEmpty()) {
            return;
        }
        try {
            // 名前と値の両方を読めてから足す(値だけ読めないときに、値のない名前を残さない)
            String decodedName = URLDecoder.decode(name, encoding());
            String decodedValue = URLDecoder.decode(value, encoding());
            parameters.computeIfAbsent(decodedName, key -> new ArrayList<>()).add(decodedValue);
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            // 読めない組は、サーバーの部品と同じく飛ばす
        }
    }

    /** 本文の文字の扱い。指定がなければ UTF-8。 */
    private String encoding() {
        String encoding = getCharacterEncoding();
        return encoding == null ? StandardCharsets.UTF_8.name() : encoding;
    }

    /** 読んだ本文を、初めから読む口を作る。 */
    private ServletInputStream newStream() {
        ByteArrayInputStream source = new ByteArrayInputStream(body);
        // { } を続けると、そのクラスのメソッドを置き換えた部品をその場で作れる(無名クラス)
        return new ServletInputStream() {
            @Override
            public int read() {
                return source.read();
            }

            @Override
            public int read(byte[] target, int offset, int length) {
                return source.read(target, offset, length);
            }

            @Override
            public int available() {
                return source.available();
            }

            @Override
            public boolean isFinished() {
                return source.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener listener) {
                // 待たずに読む使い方(非同期)は、このアプリにない
                throw new UnsupportedOperationException();
            }

            @Override
            public void close() throws IOException {
                source.close();
            }
        };
    }
}
