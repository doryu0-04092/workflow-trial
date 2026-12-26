/*
 * 役割: 申請の業務ルール(値の確かめ、申請者の決め方、見える申請の決め方)と、操作の記録。
 * 存在理由: 権限の判断と値の確かめを、受け口でなく業務の層にまとめるため(処理の設計書)。
 */
package com.example.expense.service;

import com.example.expense.dto.ApplicationCreatedResponse;
import com.example.expense.dto.ApplicationDetailResponse;
import com.example.expense.dto.ApplicationSummaryResponse;
import com.example.expense.dto.InputRules;
import com.example.expense.dto.LoginUser;
import com.example.expense.dto.Role;
import com.example.expense.entity.Application;
import com.example.expense.entity.ApplicationRow;
import com.example.expense.repository.ApplicationRepository;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** 経費の申請。 */
@Service
public class ApplicationService {

    /** 作ったばかりの申請の状態(申請中)。 */
    private static final String PENDING = "PENDING";

    private final ApplicationRepository applications;

    private final OperationLog operationLog;

    /** 申請の読み書きと、操作の記録の部品を受け取る。 */
    public ApplicationService(ApplicationRepository applications, OperationLog operationLog) {
        this.applications = applications;
        this.operationLog = operationLog;
    }

    /**
     * 申請する。申請した人は、ログインしている人とする。
     * 書き込みは1つの文なので、失敗したときは何も残らない。
     *
     * @param amount 金額(整数でなかったときは null)
     * @param content 内容(文字でなかったときは null)
     * @throws InvalidApplicationException 値が正しくないとき
     */
    public ApplicationCreatedResponse apply(LoginUser user, BigInteger amount, String content) {
        List<String> invalid = new ArrayList<>();
        if (!isValidAmount(amount)) {
            invalid.add("amount");
        }
        if (!isValidContent(content)) {
            invalid.add("content");
        }
        if (!invalid.isEmpty()) {
            throw new InvalidApplicationException(invalid);
        }
        Application application = new Application(user.id(), amount.intValueExact(), content);
        applications.insert(application);
        operationLog.applied(user.id(), application.getId());
        return new ApplicationCreatedResponse(
                application.getId(), application.getAmount(), application.getContent(), PENDING);
    }

    /** 自分の申請の一覧。自分の申請だけを、番号の大きい順に読む。 */
    public List<ApplicationSummaryResponse> mine(LoginUser user) {
        return applications.findByApplicant(user.id()).stream()
                .map(row -> new ApplicationSummaryResponse(row.id(), row.amount(), row.content(), row.status(),
                        row.handledByName(), row.handledAt()))
                .toList();
    }

    /**
     * 申請の詳細。見えるのは、申請者の役割を持つ人の、自分の申請だけである。
     *
     * @param id 申請の番号(URL が数として読めなかったときは null)
     * @return 見える申請。ないか、見る権限がないときは空(どちらかは区別しない)
     */
    public Optional<ApplicationDetailResponse> detail(LoginUser user, Long id) {
        Optional<ApplicationRow> found = id != null && user.roles().contains(Role.APPLICANT)
                ? applications.findByIdAndApplicant(id, user.id())
                : Optional.empty();
        if (found.isEmpty()) {
            operationLog.applicationNotVisible(user.id(), id);
        }
        return found.map(row -> new ApplicationDetailResponse(row.id(), row.applicantName(), row.amount(),
                row.content(), row.status(), row.handledByName(), row.handledAt()));
    }

    /** 金額が、1円以上、上限以下の整数なら真。 */
    private static boolean isValidAmount(BigInteger amount) {
        return amount != null
                && amount.compareTo(BigInteger.ONE) >= 0
                && amount.compareTo(BigInteger.valueOf(InputRules.AMOUNT_MAX)) <= 0;
    }

    /** 内容が、空欄でなく、上限以下で、文字として保存できる値なら真。前後の空白は削らない。 */
    private static boolean isValidContent(String content) {
        return !InputRules.isBlank(content)
                && !InputRules.exceeds(content, InputRules.CONTENT_MAX)
                && !InputRules.hasUnpairedSurrogate(content)
                // NUL は、PostgreSQL の文字の列に入れられない
                && content.indexOf('\0') < 0;
    }
}
