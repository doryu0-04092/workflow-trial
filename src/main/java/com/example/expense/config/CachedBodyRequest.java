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
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.tomcat.util.http.Parameters;
import org.apache.tomcat.util.http.parser.MediaType;

/** 読んだ本文を持つ要求。 */
// HttpServletRequestWrapper は、元の要求に取り次ぎながら、一部の動きだけを差し替えるための土台
final class CachedBodyRequest extends HttpServletRequestWrapper {

    /** 本文の項目が、要求の値(パラメーター)になる形式。 */
    private static final String FORM_TYPE = "application/x-www-form-urlencoded";

    /** 値の数の上限。サーバーの部品の初めの値(server.tomcat.max-parameter-count)と同じにする。 */
    private static final int MAX_PARAMETERS = 1000;

    private final byte[] body;

    private ServletInputStream stream;

    private BufferedReader reader;

    /** フォームの本文から読んだ値(読む前は null)。 */
    private Map<String, String[]> formParameters;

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

    /** 名前の値を1つ返す(なければ null)。下の getParameterMap と同じ中身を使う。 */
    @Override
    public String getParameter(String name) {
        String[] values = getParameterMap().get(name);
        return values == null ? null : values[0];
    }

    /** 名前の値をすべて返す(なければ null)。 */
    @Override
    public String[] getParameterValues(String name) {
        return getParameterMap().get(name);
    }

    /** 値の名前の一覧を返す。 */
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
        if (!isFormPost()) {
            return super.getParameterMap();
        }
        if (formParameters == null) {
            formParameters = readFormParameters();
        }
        return formParameters;
    }

    /** 本文がフォームの形式の POST なら真。形式の見分けは、サーバーの部品と同じもの(大文字と小文字を区別しない)。 */
    private boolean isFormPost() {
        return "POST".equals(getMethod()) && FORM_TYPE.equals(MediaType.parseMediaTypeOnly(getContentType()));
    }

    /**
     * 値の読み分けは、サーバーの部品(Tomcat)の Parameters にさせる。読めない組や、数の上限を超えたときは、
     * 大きさの欄がある要求と同じく InvalidParameterException が出る。捕まえない。
     */
    private Map<String, String[]> readFormParameters() {
        Parameters parameters = new Parameters();
        parameters.setLimit(MAX_PARAMETERS);
        parameters.setCharset(parameterCharset());
        // URL の値を先に足す。数の上限は、本文の値と合わせて数える
        super.getParameterMap().forEach((name, values) -> {
            for (String value : values) {
                parameters.addParameter(name, value);
            }
        });
        // この部品は渡した並びを書き換えるので、写しを渡す
        parameters.processParameters(body.clone(), 0, body.length);
        Map<String, String[]> result = new LinkedHashMap<>();
        for (String name : Collections.list(parameters.getParameterNames())) {
            result.put(name, parameters.getParameterValues(name));
        }
        return Collections.unmodifiableMap(result);
    }

    /** 値を読むときの文字の扱い。知らない指定のときは、サーバーの部品と同じく ISO-8859-1 にする。 */
    private Charset parameterCharset() {
        try {
            return Charset.forName(encoding());
        } catch (IllegalArgumentException e) {
            return StandardCharsets.ISO_8859_1;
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
