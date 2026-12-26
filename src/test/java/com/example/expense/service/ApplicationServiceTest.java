/*
 * 役割: 申請のサービスの単体のテスト。
 * 存在理由: 値の境界、申請者の決め方、見える申請の決め方、承認と却下の順と書き換え、呼んだ先が失敗したときの動きを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.dto.ApplicationCreatedResponse;
import com.example.expense.dto.ApplicationDetailResponse;
import com.example.expense.dto.ApplicationSummaryResponse;
import com.example.expense.dto.HandledApplicationResponse;
import com.example.expense.dto.LoginUser;
import com.example.expense.dto.PendingApplicationResponse;
import com.example.expense.dto.Role;
import com.example.expense.entity.Application;
import com.example.expense.entity.ApplicationRow;
import com.example.expense.repository.ApplicationRepository;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionOperations;

/** 申請のサービス。 */
class ApplicationServiceTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    private final ApplicationRepository repository = mock(ApplicationRepository.class);

    private final OperationLog log = mock(OperationLog.class);

    /** 扱った日時に使う、止めた時計の時刻。 */
    private static final Instant NOW = Instant.parse("2030-05-06T07:08:09Z");

    private final NotificationService notifications = mock(NotificationService.class);

    private final ApplicationService service =
            new ApplicationService(repository, log, Clock.fixed(NOW, ZoneOffset.UTC),
                    notifications, TransactionOperations.withoutTransaction());

    private final LoginUser both = new LoginUser(7, "o", "表示", List.of(Role.APPLICANT, Role.APPROVER));

    private final LoginUser applicant = new LoginUser(5, "n", "表示", List.of(Role.APPLICANT));

    private final LoginUser approver = new LoginUser(6, "m", "表示", List.of(Role.APPROVER));

    /** 入れる呼び出しで、番号 10 を書き込む(本物は MyBatis が書き込む)。 */
    private void assignId() {
        when(repository.insert(any())).thenAnswer(call -> {
            Field field = Application.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(call.getArgument(0), 10L);
            return 1;
        });
    }

    /** 申請者はログインしている人になり、内容は削らずに渡り、番号付きで記録することを確かめる。 */
    @Test
    void appliesAsLoggedInUser() {
        assignId();

        ApplicationCreatedResponse response = service.apply(applicant, BigInteger.valueOf(300), " 　交通費 ");

        assertEquals(new ApplicationCreatedResponse(10, 300, " 　交通費 ", "PENDING"), response);
        ArgumentCaptor<Application> captor = ArgumentCaptor.forClass(Application.class);
        verify(repository).insert(captor.capture());
        assertEquals(5, captor.getValue().getApplicantId());
        assertEquals(300, captor.getValue().getAmount());
        assertEquals(" 　交通費 ", captor.getValue().getContent());
        verify(log).applied(5, 10);
    }

    /** 金額と長さの境界の内側を受け付けることを確かめる。長さはコードポイントで数える。 */
    @Test
    void acceptsBoundaries() {
        assignId();

        service.apply(applicant, BigInteger.ONE, "a");
        service.apply(applicant, BigInteger.valueOf(1_000_000), WIDE.repeat(200));

        verify(repository, org.mockito.Mockito.times(2)).insert(any());
    }

    /** 正しくない値は欄の名前を返して拒み、何も書き込まず、記録しないことを確かめる。 */
    @Test
    void rejectsInvalidValues() {
        List<BigInteger> amounts = new ArrayList<>(List.of(BigInteger.ZERO, BigInteger.valueOf(-1),
                BigInteger.valueOf(1_000_001), new BigInteger("99999999999999999999")));
        amounts.add(null);
        for (BigInteger amount : amounts) {
            assertEquals(List.of("amount"), fields(amount, "a"), String.valueOf(amount));
        }
        for (String content : new String[] {null, "", " ", "　", " \t\n　\u00A0", "a".repeat(201), WIDE.repeat(201),
            "a\uD800", "a\0b"}) {
            assertEquals(List.of("content"), fields(BigInteger.ONE, content));
        }
        assertEquals(List.of("amount", "content"), fields(null, null));
        verifyNoInteractions(repository, log);
    }

    /** 申請して、拒まれた欄の名前を返す。 */
    private List<String> fields(BigInteger amount, String content) {
        return assertThrows(InvalidApplicationException.class,
                () -> service.apply(applicant, amount, content)).fields();
    }

    /** 書き込みが失敗したら、例外のまま上げて、成功の記録を残さないことを確かめる。 */
    @Test
    void insertFailurePropagatesWithoutLog() {
        when(repository.insert(any())).thenThrow(new IllegalStateException());

        assertThrows(IllegalStateException.class, () -> service.apply(applicant, BigInteger.ONE, "a"));
        verifyNoInteractions(log);
    }

    /** 一覧は、ログインしている人の番号で絞って読み、応答の形にすることを確かめる。 */
    @Test
    void listsOwnApplications() {
        Instant at = Instant.parse("2030-01-02T03:04:05Z");
        when(repository.findByApplicant(5)).thenReturn(List.of(
                new ApplicationRow(2, "表示", 20, "b", "APPROVED", "承認者", at),
                new ApplicationRow(1, "表示", 10, "a", "PENDING", null, null)));

        assertEquals(List.of(
                new ApplicationSummaryResponse(2, 20, "b", "APPROVED", "承認者", at),
                new ApplicationSummaryResponse(1, 10, "a", "PENDING", null, null)), service.mine(applicant));
        assertTrue(service.mine(approver).isEmpty());
    }

    /** 詳細は、番号と申請者の両方で絞って読むことを確かめる。 */
    @Test
    void showsOwnDetail() {
        when(repository.findByIdAndApplicant(1, 5))
                .thenReturn(Optional.of(new ApplicationRow(1, "表示", 10, "a", "PENDING", null, null)));

        assertEquals(Optional.of(new ApplicationDetailResponse(1, "表示", 10, "a", "PENDING", null, null)),
                service.detail(applicant, 1L));
        verifyNoInteractions(log);
    }

    /** ない番号、読めない番号、申請者でない人は、空になり、E-4 を記録することを確かめる。 */
    @Test
    void hiddenDetailIsEmptyAndRecorded() {
        when(repository.findByIdAndApplicant(9, 5)).thenReturn(Optional.empty());

        assertTrue(service.detail(applicant, 9L).isEmpty());
        assertTrue(service.detail(applicant, null).isEmpty());
        assertTrue(service.detail(approver, 9L).isEmpty());

        verify(log).applicationNotVisible(5, 9L);
        verify(log).applicationNotVisible(5, null);
        verify(log).applicationNotVisible(6, 9L);
        verify(repository, org.mockito.Mockito.times(1)).findByIdAndApplicant(9, 5);
    }

    /** 読み出した申請の行を作る。 */
    private static ApplicationRow row(long id, String status) {
        return new ApplicationRow(id, "申請者", 10, "a", status, null, null);
    }

    /** 承認者の一覧は、ログインしている人を除く条件で読み、決めた項目だけの形にすることを確かめる。 */
    @Test
    void listsPendingExceptOwn() {
        when(repository.findPendingExceptApplicant(6)).thenReturn(List.of(row(2, "PENDING"), row(1, "PENDING")));

        assertEquals(List.of(new PendingApplicationResponse(2, "申請者", 10, "a"),
                new PendingApplicationResponse(1, "申請者", 10, "a")), service.pending(approver));
        assertTrue(service.pending(both).isEmpty());
    }

    /** 承認者は申請中の他人の申請を見られ、両方の役割の人は、自分の申請を先に読むことを確かめる。 */
    @Test
    void approverSeesPendingApplicationOfOthers() {
        when(repository.findPendingByIdExceptApplicant(1, 6)).thenReturn(Optional.of(row(1, "PENDING")));
        when(repository.findPendingByIdExceptApplicant(2, 7)).thenReturn(Optional.of(row(2, "PENDING")));
        when(repository.findByIdAndApplicant(3, 7)).thenReturn(Optional.of(row(3, "APPROVED")));

        assertEquals(1, service.detail(approver, 1L).orElseThrow().id());
        assertEquals(2, service.detail(both, 2L).orElseThrow().id());
        assertEquals(3, service.detail(both, 3L).orElseThrow().id());

        verify(repository, never()).findPendingByIdExceptApplicant(3, 7);
        verify(repository, never()).findByIdAndApplicant(anyLong(), org.mockito.ArgumentMatchers.eq(6L));
        verifyNoInteractions(log);
    }

    /** 承認と却下が、ログインしている人と今の時刻で書き換え、記録することを確かめる。 */
    @Test
    void approvesAndRejectsAsLoggedInUser() {
        when(repository.findPendingByIdExceptApplicant(anyLong(), anyLong()))
                .thenReturn(Optional.of(row(1, "PENDING")));
        when(repository.handle(anyLong(), anyLong(), anyString(), any())).thenReturn(1);

        assertEquals(new HandledApplicationResponse(1, "APPROVED"), service.approve(approver, 1L));
        assertEquals(new HandledApplicationResponse(2, "REJECTED"), service.reject(both, 2L));

        verify(repository).handle(1, 6, "APPROVED", NOW);
        verify(repository).handle(2, 7, "REJECTED", NOW);
        verify(log).handled(6, Decision.APPROVE, 1);
        verify(log).handled(7, Decision.REJECT, 2);
    }

    /** 扱って、拒まれた理由を返す。 */
    private HandlingRefusedException.Reason refused(LoginUser user, Long id) {
        return assertThrows(HandlingRefusedException.class, () -> service.approve(user, id)).reason();
    }

    /** 見えない申請は E-4、見えるが申請中でないものは E-5、自分の申請中の申請は E-6 で、書き換えないことを確かめる。 */
    @Test
    void refusesInDecidedOrder() {
        when(repository.findByIdAndApplicant(1, 7)).thenReturn(Optional.of(row(1, "APPROVED")));
        when(repository.findByIdAndApplicant(2, 7)).thenReturn(Optional.of(row(2, "REJECTED")));
        when(repository.findByIdAndApplicant(3, 7)).thenReturn(Optional.of(row(3, "PENDING")));

        assertEquals(HandlingRefusedException.Reason.NOT_PENDING, refused(both, 1L));
        assertEquals(HandlingRefusedException.Reason.NOT_PENDING, refused(both, 2L));
        // E-5 は記録の一覧にないので、記録しない
        verifyNoInteractions(log);
        assertEquals(HandlingRefusedException.Reason.OWN_APPLICATION, refused(both, 3L));
        assertEquals(HandlingRefusedException.Reason.NOT_FOUND, refused(both, 4L));
        assertEquals(HandlingRefusedException.Reason.NOT_FOUND, refused(approver, 3L));
        assertEquals(HandlingRefusedException.Reason.NOT_FOUND, refused(approver, null));
        assertEquals(HandlingRefusedException.Reason.NOT_FOUND, refused(applicant, 4L));

        verify(log).ownApplicationRefused(7, Decision.APPROVE, 3);
        verify(log).handlingNotVisible(7, Decision.APPROVE, 4L);
        verify(log).handlingNotVisible(6, Decision.APPROVE, 3L);
        verify(log).handlingNotVisible(6, Decision.APPROVE, null);
        verify(repository, never()).handle(anyLong(), anyLong(), anyString(), any());
    }

    /** 読んだあとで先に扱われて0件になったら E-4 で、成功の記録を残さないことを確かめる。 */
    @Test
    void zeroUpdatedRowsIsNotFound() {
        when(repository.findPendingByIdExceptApplicant(1, 6)).thenReturn(Optional.of(row(1, "PENDING")));

        assertEquals(HandlingRefusedException.Reason.NOT_FOUND, refused(approver, 1L));

        verify(log).handlingNotVisible(6, Decision.APPROVE, 1L);
        verify(log, never()).handled(anyLong(), any(), anyLong());
    }

    /** 読み出しや書き換えが失敗したら、例外のまま上げて、記録を残さないことを確かめる。 */
    @Test
    void handlingFailurePropagatesWithoutLog() {
        when(repository.findPendingByIdExceptApplicant(1, 6)).thenReturn(Optional.of(row(1, "PENDING")));
        when(repository.handle(anyLong(), anyLong(), anyString(), any())).thenThrow(new IllegalStateException());
        when(repository.findPendingByIdExceptApplicant(2, 6)).thenThrow(new IllegalStateException());

        assertThrows(IllegalStateException.class, () -> service.approve(approver, 1L));
        assertThrows(IllegalStateException.class, () -> service.reject(approver, 2L));
        verifyNoInteractions(log);
    }

    /** 書き換え、知らせの記録、成功の記録、送信の順に呼ぶことを確かめる。 */
    @Test
    void recordsNotificationThenSendsAfterDecision() {
        when(repository.findPendingByIdExceptApplicant(1, 6)).thenReturn(Optional.of(row(1, "PENDING")));
        when(repository.handle(1, 6, "APPROVED", NOW)).thenReturn(1);

        service.approve(approver, 1L);

        InOrder order = inOrder(repository, notifications, log);
        order.verify(repository).handle(1, 6, "APPROVED", NOW);
        order.verify(notifications).record(1, NOW);
        order.verify(log).handled(6, Decision.APPROVE, 1);
        order.verify(notifications).sendAfterDecision(6, 1);
    }

    /** 書き換えた件数が0なら、知らせを記録せず、送らないことを確かめる。 */
    @Test
    void zeroUpdatedRowsMakesNoNotification() {
        when(repository.findPendingByIdExceptApplicant(1, 6)).thenReturn(Optional.of(row(1, "PENDING")));

        refused(approver, 1L);

        verifyNoInteractions(notifications);
    }

    /** 知らせの記録が失敗したら、例外のまま上げて(書き換えも戻る)、送らないことを確かめる。 */
    @Test
    void notificationRecordFailureStopsBeforeSending() {
        when(repository.findPendingByIdExceptApplicant(1, 6)).thenReturn(Optional.of(row(1, "PENDING")));
        when(repository.handle(1, 6, "APPROVED", NOW)).thenReturn(1);
        doThrow(new IllegalStateException()).when(notifications).record(1, NOW);

        assertThrows(IllegalStateException.class, () -> service.approve(approver, 1L));

        verify(notifications, never()).sendAfterDecision(anyLong(), anyLong());
        verifyNoInteractions(log);
    }
}
