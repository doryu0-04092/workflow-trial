/*
 * 役割: applications の表の読み書きの約束。SQL は注釈に書く。
 * 存在理由: データの読み書きを1か所にまとめ、値は差し込みの印(#{})で渡すため。
 */
package com.example.expense.repository;

import com.example.expense.entity.Application;
import com.example.expense.entity.ApplicationRow;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 申請の読み書き。 */
@Mapper
public interface ApplicationRepository {

    /** 申請中の申請を1件入れる。振られた番号は、引数の id に書き込まれる。入れた件数を返す。 */
    @Insert("""
            INSERT INTO applications (applicant_id, amount, content, status)
            VALUES (#{applicantId}, #{amount}, #{content}, 'PENDING')
            """)
    // useGeneratedKeys は、データベースが振った番号(id の列)を、引数に書き戻す指定
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(Application application);

    /** その申請者の申請を、番号の大きい順に読む。 */
    @Select("""
            SELECT a.id, u.display_name AS applicant_name, a.amount, a.content, a.status,
                   h.display_name AS handled_by_name, a.handled_at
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
                   h.display_name AS handled_by_name, a.handled_at
            FROM applications a
            JOIN users u ON u.id = a.applicant_id
            LEFT JOIN users h ON h.id = a.handled_by
            WHERE a.id = #{id} AND a.applicant_id = #{applicantId}
            """)
    Optional<ApplicationRow> findByIdAndApplicant(@Param("id") long id, @Param("applicantId") long applicantId);
}
