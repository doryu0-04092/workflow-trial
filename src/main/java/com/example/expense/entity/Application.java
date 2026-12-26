/*
 * 役割: applications の表に入れる1行の形。
 * 存在理由: 自動で振られた番号を、入れたあとに受け取れるようにするため(record は値を書き戻せないので class にする)。
 */
package com.example.expense.entity;

/** 入れる申請。状態は「申請中」で始まるので、持たない。 */
public class Application {

    /** 申請の番号。入れる前は null で、入れたあとに MyBatis が書き込む。 */
    private Long id;

    private final long applicantId;

    private final int amount;

    private final String content;

    /** 申請者の番号、金額、内容を受け取る。 */
    public Application(long applicantId, int amount, String content) {
        this.applicantId = applicantId;
        this.amount = amount;
        this.content = content;
    }

    /** 申請の番号。 */
    public Long getId() {
        return id;
    }

    /** 申請者の番号。 */
    public long getApplicantId() {
        return applicantId;
    }

    /** 金額(円)。 */
    public int getAmount() {
        return amount;
    }

    /** 内容。 */
    public String getContent() {
        return content;
    }
}
