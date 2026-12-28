/*
 * 役割: 利用する人の一覧を、データベースに登録する。
 * 存在理由: 一覧の全員を1つのトランザクションで登録し、すでにいる人は書き換えないため。
 */
package com.example.expense.service;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 利用する人の登録。 */
@Service
public class UserRegistrationService {

    private final UserRepository users;

    private final UserListReader reader;

    /** 利用する人の読み書きの部品と、一覧を読む部品を受け取る。 */
    public UserRegistrationService(UserRepository users, UserListReader reader) {
        this.users = users;
        this.reader = reader;
    }

    /**
     * 一覧をすべて確かめてから、まだいない人だけを登録する。
     *
     * @param json 一覧(無いときは null)
     * @throws UserListException 一覧が読めないか、項目が崩れているとき
     */
    @Transactional
    public void register(String json) {
        List<UserAccount> accounts = reader.read(json);
        for (int i = 0; i < accounts.size(); i++) {
            try {
                users.insertIfAbsent(accounts.get(i));
            } catch (DataAccessException e) {
                // データベースの文には行の中身が含まれることがあるので、つながない
                throw new UserListException("利用する人の一覧の " + (i + 1) + " 番目を登録できません("
                        + e.getClass().getSimpleName() + ")");
            }
        }
    }
}
