/*
 * 役割: 予期しないエラーの記録の単体のテスト。
 * 存在理由: 種類と起きた場所は残し、例外の文は書かないことを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** エラーの記録。 */
@ExtendWith(OutputCaptureExtension.class)
class ErrorRecorderTest {

    private final ErrorRecorder recorder = new ErrorRecorder();

    /** 種類と場所と SQL の番号を書き、例外の文は書かないことを確かめる。 */
    @Test
    void writesTypeAndPlaceButNotMessage(CapturedOutput output) {
        Exception error = new IllegalStateException("outer-secret",
                new SQLException("inner-secret", "23505", 7));

        String id = recorder.record(error);

        String text = output.getOut();
        assertTrue(text.contains("問い合わせ番号=" + id));
        assertTrue(text.contains("種類=java.lang.IllegalStateException"));
        assertTrue(text.contains("種類=java.sql.SQLException SQLState=23505 番号=7"));
        assertTrue(text.contains("at com.example.expense.service.ErrorRecorderTest"));
        assertFalse(text.contains("secret"));
    }

    /** 原因が輪になっていても、記録が終わることを確かめる。 */
    @Test
    void stopsWhenCausesMakeLoop(CapturedOutput output) {
        Exception first = new Exception("a");
        Exception second = new Exception("b", first);
        first.initCause(second);

        recorder.record(first);

        assertTrue(output.getOut().contains("種類=java.lang.Exception"));
    }

    /** 例外がなくても番号を返し、毎回違うことを確かめる。 */
    @Test
    void acceptsNoException() {
        assertNotEquals(recorder.record(null), recorder.record(null));
    }
}
