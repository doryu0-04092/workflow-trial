/*
 * 役割: 有効にする設定が true でも、アプリを起動するテストでは偽の部品が使われることと、鍵の値が記録に出ないことを確かめる(T-1b)。
 * 存在理由: 手元の環境で有効にする設定をしていても、テストで本物のメールが出ないようにするため。
 * あわせて、本物の部品が組み立てられる状態で、起動から知らせを送るまでの記録に鍵が漏れないことを確かめるため。
 */
package com.example.expense.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.expense.mail.MailSender;
import com.example.expense.mail.ResendMailSender;
import com.example.expense.mail.SendResult;
import com.example.expense.repository.UserRepository;
import com.example.expense.support.ApiClient;
import com.example.expense.support.FakeMailSender;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 有効にした設定でのテスト。鍵は、仮の値に固定する(環境の値より優先される)。 */
@UseFakeMail
@SpringBootTest(properties = {"app.mail.enabled=true", "app.mail.api-key=" + MailSwitchIntegrationTest.DUMMY_KEY})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
// 起動の記録も捕まえるため、使い回しのアプリを使わず、記録を捕まえ始めたあとに起動し直す
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class MailSwitchIntegrationTest {

    /** 仮の鍵。本物の鍵の形にしない。 */
    static final String DUMMY_KEY = "dummy-key-for-test";

    @Autowired
    private MailSender mailSender;

    /** 本番の設定が組み立てた部品(偽の部品に隠れるので、名前で取り出す)。 */
    @Autowired
    @Qualifier("mailSender")
    private MailSender configured;

    @Autowired
    private FakeMailSender fake;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    /** サービスに渡る部品が、偽の部品であることを確かめる。 */
    @Test
    void fakeIsUsedEvenWhenEnabled() {
        assertInstanceOf(FakeMailSender.class, mailSender);
    }

    /** 本物の部品が組み立てられた状態で、起動から承認と却下の知らせを送るまでの記録に、鍵の値が出ないことを確かめる。 */
    @Test
    void keyValueIsNotLogged(CapturedOutput output) throws Exception {
        assertInstanceOf(ResendMailSender.class, configured);
        ApiClient applicant = loggedIn(true, false);
        ApiClient approver = loggedIn(false, true);
        fake.reset();

        long approved = apply(applicant);
        assertEquals(200, handle(approver, approved, "approve"));
        long rejected = apply(applicant);
        fake.respondWith(mail -> SendResult.failure(403, "validation_error"));
        assertEquals(200, handle(approver, rejected, "reject"));

        String log = output.getAll();
        // 起動の記録と、送った結果の記録を捕まえていること(空の記録を調べて通らないようにする)
        assertTrue(log.contains("Started MailSwitchIntegrationTest"));
        assertTrue(log.contains("操作=知らせを送れた "));
        assertTrue(log.contains("操作=知らせを送れなかった "));
        assertFalse(log.contains(DUMMY_KEY));
    }

    private ApiClient loggedIn(boolean applicant, boolean approver) throws Exception {
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.account(name, password, applicant, approver));
        ApiClient client = new ApiClient(mockMvc);
        client.login(name, password);
        client.fetchToken();
        return client;
    }

    private static long apply(ApiClient client) throws Exception {
        MvcResult result = client.send(client.postWithToken("/api/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":100,\"content\":\"a\"}"));
        assertEquals(201, result.getResponse().getStatus());
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static int handle(ApiClient client, long id, String action) throws Exception {
        return client.send(client.postWithToken("/api/applications/" + id + "/" + action))
                .getResponse().getStatus();
    }
}
