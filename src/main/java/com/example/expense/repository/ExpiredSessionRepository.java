/*
 * 役割: 期限が切れたログインの状態を消すインターフェース。
 * 存在理由: アプリの中の時間ごとの片付けは止めているので、ジョブが消すため。
 */
package com.example.expense.repository;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** ログインの状態の片付け。 */
@Mapper
public interface ExpiredSessionRepository {

    /**
     * 期限の時刻が指定の時刻以前の状態を消す。中身の行は、表の結び付きの指定(ON DELETE CASCADE)で一緒に消える。
     *
     * @param nowMillis 今の時刻(1970年からのミリ秒。部品の列の持ち方)
     * @return 消した件数
     */
    @Delete("DELETE FROM SPRING_SESSION WHERE EXPIRY_TIME <= #{nowMillis}")
    int deleteExpired(@Param("nowMillis") long nowMillis);
}
