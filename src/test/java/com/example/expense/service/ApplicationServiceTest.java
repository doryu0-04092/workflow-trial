/*
 * 役割: 申請のサービスの単体のテスト。
 * 存在理由: 値の境界、申請者の決め方、見える申請の決め方、呼んだ先が失敗したときの動きを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.expense.dto.ApplicationCreatedResponse;
import com.example.expense.dto.ApplicationDetailResponse;
import com.example.expense.dto.ApplicationSummaryResponse;
import com.example.expense.dto.LoginUser;
import com.example.expense.dto.Role;
import com.example.expense.entity.Application;
import com.example.expense.entity.ApplicationRow;
import com.example.expense.repository.ApplicationRepository;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 申請のサービス。 */
class ApplicationServiceTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    private final ApplicationRepository repository = mock(ApplicationRepository.class);

    private final OperationLog log = mock(OperationLog.class);

    private final ApplicationService service = new ApplicationService(repository, log);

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
}
