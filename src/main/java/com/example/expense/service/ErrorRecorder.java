/*
 * 役割: 予期しないエラーを、問い合わせ番号を付けて記録する部品。
 * 存在理由: データベースなどが返すエラーの文には値が含まれることがあるので、文は書かず、
 * エラーの種類と起きた場所だけを残すため。
 */
package com.example.expense.service;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 予期しないエラーの記録。 */
@Component
public class ErrorRecorder {

    private static final Logger LOG = LoggerFactory.getLogger(ErrorRecorder.class);

    /**
     * エラーを記録して、問い合わせ番号を返す。
     *
     * @param error 起きた例外(例外がないエラーのときは null)
     * @return 問い合わせ番号
     */
    public String record(Throwable error) {
        String inquiryId = UUID.randomUUID().toString();
        LOG.error("予期しないエラー 問い合わせ番号={}{}", inquiryId, describe(error));
        return inquiryId;
    }

    /** 原因をたどって、種類と呼び出しの経路を並べる。例外の文(message)は入れない。 */
    private static String describe(Throwable error) {
        StringBuilder text = new StringBuilder();
        // 原因が輪になっていても終わるように、同じもの(==)を2度たどらない
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = error; current != null && seen.add(current); current = current.getCause()) {
            text.append("\n種類=").append(current.getClass().getName());
            // instanceof の後ろの名前は、型が合ったときにその型として使える変数
            if (current instanceof SQLException sql) {
                text.append(" SQLState=").append(sql.getSQLState()).append(" 番号=").append(sql.getErrorCode());
            }
            for (StackTraceElement frame : current.getStackTrace()) {
                text.append("\n\tat ").append(frame);
            }
        }
        return text.toString();
    }
}
