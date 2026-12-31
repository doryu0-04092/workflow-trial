/*
 * 役割: notifications の表の読み書きのインターフェース。SQL は注釈に書く。
 * 存在理由: データの読み書きを1か所にまとめ、値はプレースホルダー(#{})で渡すため。
 */
package com.example.expense.repository;

import com.example.expense.entity.NotificationRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 知らせの読み書き。 */
@Mapper
public interface NotificationRepository {

    /** 未送信、送った回数0の知らせを1件入れる。 */
    @Insert("""
            INSERT INTO notifications (application_id, status, send_count, next_send_at)
            VALUES (#{applicationId}, 'UNSENT', 0, #{nextSendAt})
            """)
    void insert(@Param("applicationId") long applicationId, @Param("nextSendAt") Instant nextSendAt);

    /** 番号の合う未送信の知らせを読む。 */
    @Select("""
            SELECT n.application_id, a.amount, a.content, a.status AS result, a.applicant_id,
                   u.display_name AS applicant_name, a.handled_by AS approver_id,
                   h.display_name AS approver_name, a.handled_at
            FROM notifications n
            JOIN applications a ON a.id = n.application_id
            JOIN users u ON u.id = a.applicant_id
            JOIN users h ON h.id = a.handled_by
            WHERE n.application_id = #{applicationId} AND n.status = 'UNSENT'
            """)
    Optional<NotificationRow> findUnsent(@Param("applicationId") long applicationId);

    /**
     * 次に送る時刻が指定の時刻以前の未送信の知らせを、古いもの(扱った日時が早い順。同じなら申請の番号の小さい順)
     * から、指定の件数まで読む。指定の申請の知らせは除く。
     */
    @Select("""
            SELECT n.application_id, a.amount, a.content, a.status AS result, a.applicant_id,
                   u.display_name AS applicant_name, a.handled_by AS approver_id,
                   h.display_name AS approver_name, a.handled_at
            FROM notifications n
            JOIN applications a ON a.id = n.application_id
            JOIN users u ON u.id = a.applicant_id
            JOIN users h ON h.id = a.handled_by
            WHERE n.status = 'UNSENT' AND n.next_send_at <= #{now} AND n.application_id <> #{excludedId}
            ORDER BY a.handled_at, n.application_id
            LIMIT #{limit}
            """)
    List<NotificationRow> findDueExcept(
            @Param("now") Instant now, @Param("excludedId") long excludedId, @Param("limit") int limit);

    /** 次に送る時刻が指定の時刻以前の未送信の知らせを、古いものから順に、すべて読む。 */
    @Select("""
            SELECT n.application_id, a.amount, a.content, a.status AS result, a.applicant_id,
                   u.display_name AS applicant_name, a.handled_by AS approver_id,
                   h.display_name AS approver_name, a.handled_at
            FROM notifications n
            JOIN applications a ON a.id = n.application_id
            JOIN users u ON u.id = a.applicant_id
            JOIN users h ON h.id = a.handled_by
            WHERE n.status = 'UNSENT' AND n.next_send_at <= #{now}
            ORDER BY a.handled_at, n.application_id
            """)
    List<NotificationRow> findAllDue(@Param("now") Instant now);

    /**
     * 送れた結果を書く。未送信の知らせだけを書き換える。
     *
     * @return 書き換えた件数(0 か 1)
     */
    @Update("""
            UPDATE notifications
            SET status = 'SENT', send_count = send_count + 1, next_send_at = NULL
            WHERE application_id = #{applicationId} AND status = 'UNSENT'
            """)
    int markSent(@Param("applicationId") long applicationId);

    /**
     * 送れなかった結果を書く。未送信の知らせだけを書き換える。回数は書き換えの中で1増やし、
     * 上限に達したら「送れない」にする。上限より少なければ、次に送る時刻を決め直す。
     *
     * @return 書き換えた件数(0 か 1)
     */
    // CAST は、空か時刻かの分かれ道で、差し込む値の型をデータベースに分からせるため
    @Update("""
            UPDATE notifications
            SET send_count = send_count + 1,
                status = CASE WHEN send_count + 1 >= #{maxSendCount} THEN 'FAILED' ELSE 'UNSENT' END,
                next_send_at = CASE WHEN send_count + 1 >= #{maxSendCount} THEN NULL
                    ELSE CAST(#{nextSendAt} AS TIMESTAMP WITH TIME ZONE) END
            WHERE application_id = #{applicationId} AND status = 'UNSENT'
            """)
    int markNotSent(@Param("applicationId") long applicationId, @Param("nextSendAt") Instant nextSendAt,
            @Param("maxSendCount") int maxSendCount);

    /** 知らせの状態を読む。 */
    @Select("SELECT status FROM notifications WHERE application_id = #{applicationId}")
    String findStatus(@Param("applicationId") long applicationId);
}
