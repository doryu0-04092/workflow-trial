/*
 * 役割: 申請の業務ルール(値の確かめ、申請者の決め方、見える申請の決め方、承認と却下)と、操作の記録。承認と却下では、知らせも作る。
 * 存在理由: 権限の判断と値の確かめを、受け口でなく業務の層にまとめるため(処理の設計書)。
 */
package com.example.expense.service;

import com.example.expense.domain.Decision;
import com.example.expense.domain.InputRules;
import com.example.expense.domain.LoginUser;
import com.example.expense.domain.Role;
import com.example.expense.dto.ApplicationCreatedResponse;
import com.example.expense.dto.ApplicationDetailResponse;
import com.example.expense.dto.ApplicationSummaryResponse;
import com.example.expense.dto.HandledApplicationResponse;
import com.example.expense.dto.PendingApplicationResponse;
import com.example.expense.entity.Application;
import com.example.expense.entity.ApplicationRow;
import com.example.expense.log.OperationLog;
import com.example.expense.repository.ApplicationRepository;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** 経費の申請。 */
@Service
public class ApplicationService {

    /** 申請中の状態。 */
    private static final String PENDING = "PENDING";

    private final ApplicationRepository applications;

    private final OperationLog operationLog;

    private final Clock clock;

    private final NotificationService notifications;

    private final TransactionOperations transaction;

    /** 申請の読み書き、操作の記録、今の時刻、知らせ、まとめて確定する単位の部品を受け取る。 */
    public ApplicationService(ApplicationRepository applications, OperationLog operationLog, Clock clock,
            NotificationService notifications, TransactionOperations transaction) {
        this.applications = applications;
        this.operationLog = operationLog;
        this.clock = clock;
        this.notifications = notifications;
        this.transaction = transaction;
    }

    /** 見える申請。own は、ログインしている人自身の申請かどうか。 */
    private record Visible(ApplicationRow row, boolean own) {
    }

    /**
     * 申請する。申請した人は、ログインしている人とする。申請した日時は、入力からは受け取らず、時計の今の時刻とする。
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
        Application application = new Application(user.id(), amount.intValueExact(), content, clock.instant());
        applications.insert(application);
        operationLog.applied(user.id(), application.getId());
        return new ApplicationCreatedResponse(
                application.getId(), application.getAmount(), application.getContent(), PENDING);
    }

    /** 自分の申請の一覧。自分の申請だけを、番号の大きい順に読む。 */
    public List<ApplicationSummaryResponse> mine(LoginUser user) {
        return applications.findByApplicant(user.id()).stream()
                .map(row -> new ApplicationSummaryResponse(row.id(), row.amount(), row.content(), row.status(),
                        row.handledByName(), row.handledAt(), row.appliedAt()))
                .toList();
    }

    /** 申請中の申請の一覧。自分の申請でないものだけを、番号の大きい順に読む。 */
    public List<PendingApplicationResponse> pending(LoginUser user) {
        return applications.findPendingExceptApplicant(user.id()).stream()
                .map(row -> new PendingApplicationResponse(
                        row.id(), row.applicantName(), row.amount(), row.content(), row.appliedAt()))
                .toList();
    }

    /**
     * 申請の詳細。
     *
     * @param id 申請の番号(URL が数として読めなかったときは null)
     * @return 見える申請。ないか、見る権限がないときは空(どちらかは区別しない)
     */
    public Optional<ApplicationDetailResponse> detail(LoginUser user, Long id) {
        Optional<Visible> found = visible(user, id);
        if (found.isEmpty()) {
            operationLog.applicationNotVisible(user.id(), id);
        }
        return found.map(Visible::row)
                .map(row -> new ApplicationDetailResponse(row.id(), row.applicantName(), row.amount(),
                        row.content(), row.status(), row.handledByName(), row.handledAt(), row.appliedAt()));
    }

    /**
     * 承認する。
     *
     * @param id 申請の番号(URL が数として読めなかったときは null)
     * @throws HandlingRefusedException 承認できないとき
     */
    public HandledApplicationResponse approve(LoginUser user, Long id) {
        return handle(user, id, Decision.APPROVE);
    }

    /**
     * 却下する。
     *
     * @param id 申請の番号(URL が数として読めなかったときは null)
     * @throws HandlingRefusedException 却下できないとき
     */
    public HandledApplicationResponse reject(LoginUser user, Long id) {
        return handle(user, id, Decision.REJECT);
    }

    /**
     * 承認と却下の流れ。見えるか(E-4)、申請中か(E-5)、自分の申請でないか(E-6)の順に確かめてから書き換える。
     * 申請の書き換えと知らせの記録は、まとめて確定する(片方が失敗したら両方が戻る)。
     * 知らせは、確定したあとで(トランザクションの外で)送る。送れなくても、承認と却下は成立する。
     */
    private HandledApplicationResponse handle(LoginUser user, Long id, Decision decision) {
        Optional<Visible> found = visible(user, id);
        if (found.isEmpty()) {
            throw notFound(user, id, decision);
        }
        if (!PENDING.equals(found.get().row().status())) {
            throw new HandlingRefusedException(HandlingRefusedException.Reason.NOT_PENDING);
        }
        if (found.get().own()) {
            operationLog.ownApplicationRefused(user.id(), decision, id);
            throw new HandlingRefusedException(HandlingRefusedException.Reason.OWN_APPLICATION);
        }
        // 0件は、読んだあとで、ほかの承認者が先に扱ったとき。もう見えない申請なので、E-4 にする
        Instant handledAt = clock.instant();
        // execute に渡した処理が1つのトランザクションになる。例外が出たら、中の書き込みはすべて戻る
        boolean updated = transaction.execute(status -> {
            if (applications.handle(id, user.id(), decision.status(), handledAt) == 0) {
                return false;
            }
            notifications.record(id, handledAt);
            return true;
        });
        if (!updated) {
            throw notFound(user, id, decision);
        }
        operationLog.handled(user.id(), decision, id);
        notifications.sendAfterDecision(user.id(), id);
        return new HandledApplicationResponse(id, decision.status());
    }

    /** 「ない」として拒んだことを記録して、そのための例外を作る。 */
    private HandlingRefusedException notFound(LoginUser user, Long id, Decision decision) {
        operationLog.handlingNotVisible(user.id(), decision, id);
        return new HandlingRefusedException(HandlingRefusedException.Reason.NOT_FOUND);
    }

    /**
     * 見える申請を読む。見えるのは、申請者の役割を持つ人の自分の申請と、
     * 承認者の役割を持つ人の、申請中の他人の申請である。
     */
    private Optional<Visible> visible(LoginUser user, Long id) {
        if (id == null) {
            return Optional.empty();
        }
        if (user.roles().contains(Role.APPLICANT)) {
            Optional<ApplicationRow> own = applications.findByIdAndApplicant(id, user.id());
            if (own.isPresent()) {
                return own.map(row -> new Visible(row, true));
            }
        }
        if (user.roles().contains(Role.APPROVER)) {
            return applications.findPendingByIdExceptApplicant(id, user.id()).map(row -> new Visible(row, false));
        }
        return Optional.empty();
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
