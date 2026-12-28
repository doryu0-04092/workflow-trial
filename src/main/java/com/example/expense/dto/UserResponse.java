/*
 * 役割: ログイン(API-1)と自分の確認(API-3)の応答の形。
 * 存在理由: ログインの名前などを応答に出さないように、出すものだけの形を分ける。
 */
package com.example.expense.dto;

import com.example.expense.domain.Role;
import java.util.List;

/**
 * 表示の名前と役割。
 *
 * @param displayName 表示の名前
 * @param roles 役割の一覧
 */
public record UserResponse(String displayName, List<Role> roles) {
}
