/*
 * 役割: 送るメール1通の中身。
 * 存在理由: サービスが、送信のサービス(Resend)の部品の型を知らずに、中身を渡せるようにするため。
 */
package com.example.expense.mail;

/**
 * 文字だけの形式のメール。
 * 宛先と申請の内容を含むので、このまま記録に書かない。
 *
 * @param to 宛先のメールアドレス(1件)
 * @param subject 件名
 * @param text 本文(文字だけ)
 */
public record Mail(String to, String subject, String text) {
}
