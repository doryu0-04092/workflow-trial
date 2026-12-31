/*
 * 役割: applications の表の読み書きのインターフェース。SQL は注釈に書く。
 * 存在理由: データの読み書きを1か所にまとめ、値はプレースホルダー(#{})で渡すため。
 */
package com.example.expense.repository;

import com.example.expense.entity.Application;
import com.example.expense.entity.ApplicationRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 申請の読み書き。 */
@Mapper
public interface ApplicationRepository {

    /** 申請中の申請を1件入れる。振られた番号は、引数の id に書き込まれる。入れた件数を返す。 */
    @Insert("""
            INSERT INTO applications (applicant_id, amount, content, status, applied_at)
            VALUES (#{applicantId}, #{amount}, #{content}, 'PENDING', #{appliedAt})
            """)
    // useGeneratedKeys は、データベースが振った番号(id の列)を、引数に書き戻す指定
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(Application application);

    /** その申請者の申請を、番号の大きい順に読む。 */
    @Select("""
            SELECT a.id, u.display_name AS applicant_name, a.amount, a.content, a.status,
                   h.display_name AS handled_by_name, a.handled_at, a.applied_at
            FROM applications a
            JOIN users u ON u.id = a.applicant_id
            LEFT JOIN users h ON h.id = a.handled_by
            WHERE a.applicant_id = #{applicantId}
            ORDER BY a.id DESC
            """)
    List<ApplicationRow> findByApplicant(@Param("applicantId") long applicantId);

    /** 番号が合い、申請者も合う申請を読む。 */
    @Select("""
            SELECT a.id, u.display_name AS applicant_name, a.amount, a.content, a.status,
                   h.display_name AS handled_by_name, a.handled_at, a.applied_at
            FROM applications a
            JOIN users u ON u.id = a.applicant_id
            LEFT JOIN users h ON h.id = a.handled_by
            WHERE a.id = #{id} AND a.applicant_id = #{applicantId}
            """)
    Optional<ApplicationRow> findByIdAndApplicant(@Param("id") long id, @Param("applicantId") long applicantId);

    /** 申請中の申請のうち、指定の人の申請でないものを、番号の大きい順に読む。 */
    @Select("""
            SELECT a.id, u.display_name AS applicant_name, a.amount, a.content, a.status,
                   h.display_name AS handled_by_name, a.handled_at, a.applied_at
            FROM applications a
            JOIN users u ON u.id = a.applicant_id
            LEFT JOIN users h ON h.id = a.handled_by
            WHERE a.status = 'PENDING' AND a.applicant_id <> #{approverId}
            ORDER BY a.id DESC
            """)
    List<ApplicationRow> findPendingExceptApplicant(@Param("approverId") long approverId);

    /** 番号が合い、申請中で、指定の人の申請でないものを読む。 */
    @Select("""
            SELECT a.id, u.display_name AS applicant_name, a.amount, a.content, a.status,
                   h.display_name AS handled_by_name, a.handled_at, a.applied_at
            FROM applications a
            JOIN users u ON u.id = a.applicant_id
            LEFT JOIN users h ON h.id = a.handled_by
            WHERE a.id = #{id} AND a.status = 'PENDING' AND a.applicant_id <> #{approverId}
            """)
    Optional<ApplicationRow> findPendingByIdExceptApplicant(
            @Param("id") long id, @Param("approverId") long approverId);

    /**
     * 申請中で、申請者が扱う人でないときだけ、状態、扱った承認者、扱った日時を書き換える。
     * 条件と書き換えを1つの文にすることで、同時に扱っても書き換わるのは1回だけになる。
     *
     * @return 書き換えた件数(0 か 1)
     */
    @Update("""
            UPDATE applications
            SET status = #{status}, handled_by = #{approverId}, handled_at = #{handledAt}
            WHERE id = #{id} AND status = 'PENDING' AND applicant_id <> #{approverId}
            """)
    int handle(@Param("id") long id, @Param("approverId") long approverId,
            @Param("status") String status, @Param("handledAt") Instant handledAt);
}
