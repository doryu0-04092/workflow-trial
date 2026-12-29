/*
 * 役割: 送るメール1通の中身。
 * 存在理由: サービスが、送信のサービス(Resend)の部品の型を知らずに、中身を渡せるようにするため。
 */
package com.example.expense.mail;

/**
 * 文字だけの形式のメール。
 * 申請の内容と表示の名前を含むので、このまま記録に書かない。
 * 宛先は持たない(決めた1つの宛先を送る部品が持つので、呼ぶ側が宛先を渡し間違えることがない)。
 *
 * @param subject 件名
 * @param text 本文(文字だけ)
 */
public record Mail(String subject, String text) {
}
