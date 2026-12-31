/*
 * 役割: users の表の読み書きのインターフェース。SQL は注釈に書く。
 * 存在理由: データの読み書きを1か所にまとめ、値はプレースホルダー(#{})で渡すため。
 */
package com.example.expense.repository;

import com.example.expense.entity.UserAccount;
import java.time.Instant;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 利用する人の読み書き。 */
// @Mapper を付けたインターフェースの中身は、MyBatis が起動のときに作る
// 引用符3つで囲む書き方は、改行を含む文をそのまま書ける
@Mapper
public interface UserRepository {

    /** ログインの名前で1人を読む。 */
    @Select("""
            SELECT id, login_name, display_name, email, password_hash, is_applicant, is_approver,
                   failed_login_count, locked_until
            FROM users
            WHERE login_name = #{loginName}
            """)
    Optional<UserAccount> findByLoginName(@Param("loginName") String loginName);

    /** ログインの名前で1人を読み、トランザクションが終わるまで、ほかの処理が変えられないように行を押さえる。 */
    @Select("""
            SELECT id, login_name, display_name, email, password_hash, is_applicant, is_approver,
                   failed_login_count, locked_until
            FROM users
            WHERE login_name = #{loginName}
            FOR UPDATE
            """)
    Optional<UserAccount> findByLoginNameForUpdate(@Param("loginName") String loginName);

    /** 失敗の回数と、ログインできない期限を書き換える。 */
    @Update("""
            UPDATE users
            SET failed_login_count = #{failedLoginCount},
                locked_until = #{lockedUntil,jdbcType=TIMESTAMP}
            WHERE id = #{id}
            """)
    void updateLoginFailure(
            @Param("id") long id,
            @Param("failedLoginCount") int failedLoginCount,
            @Param("lockedUntil") Instant lockedUntil);

    /** 同じログインの名前がなければ入れる。あれば何もしない(書き換えない)。入れた件数を返す。 */
    @Insert("""
            INSERT INTO users (login_name, display_name, email, password_hash, is_applicant, is_approver,
                               failed_login_count, locked_until)
            VALUES (#{loginName}, #{displayName}, #{email}, #{passwordHash}, #{isApplicant}, #{isApprover},
                    #{failedLoginCount}, #{lockedUntil,jdbcType=TIMESTAMP})
            ON CONFLICT DO NOTHING
            """)
    int insertIfAbsent(UserAccount user);
}
