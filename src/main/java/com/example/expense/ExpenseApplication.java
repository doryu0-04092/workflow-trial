/*
 * 役割: アプリの起動の入口。
 * 存在理由: Spring Boot は、起動のクラスがあるパッケージより下を部品として探すので、
 * パッケージの根(com.example.expense)に置く。
 */
package com.example.expense;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 経費の申請と承認のアプリを起動するクラス。 */
// @SpringBootApplication は、設定の自動の組み立てと部品の探索をまとめて有効にする印
@SpringBootApplication
public class ExpenseApplication {

    /**
     * アプリを起動する。
     *
     * @param args 起動のときに渡された引数(設定の上書きに使える)
     */
    public static void main(String[] args) {
        SpringApplication.run(ExpenseApplication.class, args);
    }
}
