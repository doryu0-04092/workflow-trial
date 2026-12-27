/*
 * 役割: 経費の申請の API を、受け口、守りの設定、サービス、H2 のデータベースまでつないで確かめる(T-1b)。
 * 存在理由: 入力の確かめ、役割ごとの入口、他人の申請の扱い、承認と却下、エラーの順と形、操作の記録を確かめるため。
 * H2 は文字の長さを UTF-16 の数で数えるため、サロゲートペアを含む200文字の保存は、本物の PostgreSQL を使う結合のテスト(ApplicationSchemaIT)で確かめる。
 */
package com.example.expense.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.example.expense.repository.UserRepository;
import com.example.expense.support.ApiClient;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 申請の流れ。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ApplicationFlowIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    /** ログインした1人分。 */
    private record Person(String name, long id, ApiClient client) {
    }

    /** 役割を指定した人を入れて、ログインし、合言葉を受け取る。 */
    private Person person(boolean applicant, boolean approver) throws Exception {
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.account(name, password, applicant, approver));
        ApiClient client = new ApiClient(mockMvc);
        client.login(name, password);
        client.fetchToken();
        return new Person(name, users.findByLoginName(name).orElseThrow().id(), client);
    }

    /** 応答の状態コード。 */
    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    /** 応答の本文を UTF-8 の文字にする。 */
    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** 本文をそのまま送って申請する。 */
    private static MvcResult apply(ApiClient client, String json) throws Exception {
        return client.send(client.postWithToken("/api/applications")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** 申請して、申請の番号を返す。 */
    private static long applied(ApiClient client, int amount, String content) throws Exception {
        MvcResult result = apply(client, "{\"amount\":" + amount + ",\"content\":\"" + content + "\"}");
        assertEquals(201, status(result), body(result));
        return ((Number) JsonPath.read(body(result), "$.id")).longValue();
    }

    /** その申請者の申請の行の数。 */
    private int count(long applicantId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM applications WHERE applicant_id = ?", Integer.class, applicantId);
    }

    /** 申請すると、ログインしている人の申請中の行ができ、指定した申請者や状態は使われないことを確かめる。 */
    @Test
    void appliesAsLoggedInUserAndIgnoresOtherItems() throws Exception {
        Person other = person(true, false);
        Person me = person(true, false);

        MvcResult result = apply(me.client(), "{\"amount\":1200,\"content\":\" 　交通費 \",\"applicantId\":"
                + other.id() + ",\"status\":\"APPROVED\",\"id\":999999,\"handledBy\":" + other.id() + "}");

        assertEquals(201, status(result));
        Map<String, Object> response = JsonPath.read(body(result), "$");
        assertEquals(Set.of("id", "amount", "content", "status"), response.keySet());
        assertEquals("PENDING", response.get("status"));
        assertEquals(" 　交通費 ", response.get("content"));
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM applications WHERE applicant_id = ?", me.id());
        assertEquals(((Number) response.get("id")).longValue(), row.get("id"));
        assertEquals(1200, row.get("amount"));
        assertEquals(" 　交通費 ", row.get("content"));
        assertEquals("PENDING", row.get("status"));
        assertNull(row.get("handled_by"));
        assertNull(row.get("handled_at"));
        assertEquals(0, count(other.id()));
    }

    /** 金額と内容の境界の内側を受け付けることを確かめる。 */
    @Test
    void acceptsBoundaries() throws Exception {
        Person me = person(true, false);

        applied(me.client(), 1, "a");
        applied(me.client(), 1_000_000, "あ".repeat(200));
        // 2つ分の大きさを使う文字。H2 の長さ(UTF-16 で200)に収まる数にする
        applied(me.client(), 2, "\uD842\uDFB7".repeat(100));

        assertEquals(3, count(me.id()));
    }

    /** 正しくない入力は、欄の名前だけを返して拒み、行を作らないことを確かめる。 */
    @Test
    void rejectsInvalidInput() throws Exception {
        Person me = person(true, false);

        for (String amount : new String[] {"0", "-1", "1000001", "99999999999999999999", "5000000000", "1.0",
            "1e3", "\"1\"", "true", "{}", "[1]", "null"}) {
            assertFields(apply(me.client(), "{\"amount\":" + amount + ",\"content\":\"typed\"}"), "amount");
        }
        assertFields(apply(me.client(), "{\"content\":\"typed\"}"), "amount");
        for (String content : new String[] {"\"\"", "\"   \"", "\"　　\"", "\" \\t\\n　\"", "null", "1", "true",
            "[]", "{}", "\"" + "a".repeat(201) + "\"", "\"" + "\uD842\uDFB7".repeat(201) + "\"",
            "\"typed\\ud800\"", "\"typed\\u0000\""}) {
            assertFields(apply(me.client(), "{\"amount\":1,\"content\":" + content + "}"), "content");
        }
        assertFields(apply(me.client(), "{\"amount\":1}"), "content");
        assertFields(apply(me.client(), "{}"), "amount", "content");
        for (String json : new String[] {"{broken", "", "null", "[]", "1", "\"text\""}) {
            assertFields(apply(me.client(), json), "amount", "content");
        }

        assertEquals(0, count(me.id()));
    }

    /** 応答が E-7 で、指定の欄の名前だけを持つことを確かめる(打ち込まれた値を返さない)。 */
    private static void assertFields(MvcResult result, String... fields) throws Exception {
        assertEquals(400, status(result), body(result));
        assertEquals("E-7", JsonPath.read(body(result), "$.code"));
        assertEquals(List.of(fields), JsonPath.read(body(result), "$.fields"));
        assertEquals(Set.of("code", "message", "fields"),
                JsonPath.<Map<String, Object>>read(body(result), "$").keySet());
        assertFalse(body(result).contains("typed"));
    }

    /** JSON 以外の形式は、本文のない 415 になることを確かめる。 */
    @Test
    void otherContentTypeIsUnsupported() throws Exception {
        Person me = person(true, false);

        MvcResult result = me.client().send(me.client().postWithToken("/api/applications")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("amount=1&content=a"));

        assertEquals(415, status(result));
        assertEquals("", body(result));
        assertEquals(0, count(me.id()));
    }

    /**
     * 書き込みが失敗したら、問い合わせ番号だけを返し、行が残らないことを確かめる。
     * ログインしたあとに利用する人の行を消して、表の結び付きの制約で本当に失敗させる。
     */
    @Test
    void writeFailureReturnsOnlyInquiryNumber(CapturedOutput output) throws Exception {
        Person me = person(true, false);
        jdbc.update("DELETE FROM users WHERE id = ?", me.id());

        MvcResult result = apply(me.client(), "{\"amount\":1,\"content\":\"typed-content\"}");

        assertEquals(500, status(result));
        assertEquals(Set.of("inquiryId"), JsonPath.<Map<String, Object>>read(body(result), "$").keySet());
        assertFalse(body(result).contains("INSERT"));
        assertFalse(body(result).contains("Exception"));
        assertEquals(0, count(me.id()));
        assertFalse(output.getAll().contains("typed-content"));
        assertFalse(output.getOut().contains("操作=申請 利用する人=" + me.id()));
    }

    /** 一覧には自分の申請だけが番号の大きい順で出て、扱った承認者と日時が返ることを確かめる。 */
    @Test
    void listsOnlyOwnApplications() throws Exception {
        Person me = person(true, false);
        Person other = person(true, false);
        Person approver = person(false, true);
        assertEquals("[]", body(me.client().send(get("/api/applications/mine"))));
        long pending = applied(me.client(), 100, "一");
        applied(other.client(), 200, "他人");
        long approved = applied(me.client(), 300, "二");
        long rejected = applied(me.client(), 400, "三");
        decide(approved, "APPROVED", approver.id());
        decide(rejected, "REJECTED", approver.id());

        MvcResult result = me.client().send(get("/api/applications/mine"));

        assertEquals(200, status(result));
        List<Map<String, Object>> list = JsonPath.read(body(result), "$");
        assertEquals(List.of(rejected, approved, pending),
                list.stream().map(item -> ((Number) item.get("id")).longValue()).toList());
        for (Map<String, Object> item : list) {
            assertEquals(Set.of("id", "amount", "content", "status", "handledByName", "handledAt"), item.keySet());
        }
        assertEquals("REJECTED", list.get(0).get("status"));
        assertEquals("表示の名前 " + approver.name(), list.get(1).get("handledByName"));
        assertEquals("2030-01-02T03:04:05Z", list.get(1).get("handledAt"));
        assertNull(list.get(2).get("handledByName"));
        assertNull(list.get(2).get("handledAt"));

        MvcResult detail = me.client().send(get("/api/applications/" + approved));
        assertEquals(200, status(detail));
        Map<String, Object> item = JsonPath.read(body(detail), "$");
        assertEquals(Set.of("id", "applicantName", "amount", "content", "status", "handledByName", "handledAt"),
                item.keySet());
        assertEquals("表示の名前 " + me.name(), item.get("applicantName"));
        assertEquals(300, item.get("amount"));
        assertEquals("2030-01-02T03:04:05Z", item.get("handledAt"));
        Map<String, Object> open = JsonPath.read(body(me.client().send(get("/api/applications/" + pending))), "$");
        assertTrue(open.containsKey("handledByName") && open.containsKey("handledAt"));
        assertNull(open.get("handledByName"));
        assertNull(open.get("handledAt"));
    }

    /** 承認か却下をした形の行にする(扱った日時を決まった値にするため、直接書き換える)。 */
    private void decide(long id, String status, long approverId) {
        jdbc.update("UPDATE applications SET status = ?, handled_by = ?, handled_at = ? WHERE id = ?",
                status, approverId, OffsetDateTime.of(2030, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC), id);
    }

    /** 他人の申請、ない番号、読めない番号が、同じ状態コードと本文になることを確かめる。 */
    @Test
    void hiddenAndMissingApplicationsLookTheSame() throws Exception {
        Person me = person(true, false);
        Person both = person(true, true);
        Person approver = person(false, true);
        long others = applied(both.client(), 1, "他人");
        long decided = applied(me.client(), 2, "決まった申請");
        decide(decided, "APPROVED", approver.id());
        String missing = body(me.client().send(get("/api/applications/999999999")));

        for (String id : new String[] {String.valueOf(others), "999999999", "abc", "0", "-1",
            "99999999999999999999", "pend", "1.5"}) {
            MvcResult result = me.client().send(get("/api/applications/" + id));
            assertEquals(404, status(result), id);
            assertEquals(missing, body(result), id);
        }
        assertEquals("{\"code\":\"E-4\",\"message\":\"指定した申請がありません。\"}", missing);
        // 両方の役割を持つ人でも、承認済みの他人の申請は「ない」
        assertEquals(missing, body(both.client().send(get("/api/applications/" + decided))));
        // 承認者だけの人は、E-3 でなく E-4
        for (String id : new String[] {String.valueOf(decided), "999999999"}) {
            MvcResult result = approver.client().send(get("/api/applications/" + id));
            assertEquals(404, status(result));
            assertEquals(missing, body(result));
        }
    }

    /** 役割が足りない人は E-3 になり、両方の役割を持つ人は申請者の入口を使えることを確かめる。 */
    @Test
    void roleDecidesWhichEntriesCanBeUsed() throws Exception {
        Person approver = person(false, true);
        Person both = person(true, true);

        MvcResult apply = apply(approver.client(), "{\"amount\":1,\"content\":\"a\"}");
        MvcResult mine = approver.client().send(get("/api/applications/mine"));
        // 役割の確かめは、入力の確かめより先
        MvcResult broken = apply(approver.client(), "{broken");

        for (MvcResult result : List.of(apply, mine, broken)) {
            assertEquals(403, status(result));
            assertEquals("{\"code\":\"E-3\",\"message\":\"その操作はできません。\"}", body(result));
        }
        assertEquals(0, count(approver.id()));
        applied(both.client(), 1, "a");
        assertEquals(200, status(both.client().send(get("/api/applications/mine"))));
    }

    /** 偽の送信、ログインしていない、役割が足りない、の順に確かめ、何も変えないことを確かめる。 */
    @Test
    void forgedThenLoginThenRole() throws Exception {
        Person approver = person(false, true);
        Person me = person(true, false);
        String json = "{\"amount\":1,\"content\":\"a\"}";
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class);
        ApiClient anonymous = new ApiClient(mockMvc);
        anonymous.fetchToken();

        MvcResult noToken = me.client().send(post("/api/applications")
                .contentType(MediaType.APPLICATION_JSON).content(json));
        MvcResult wrongToken = approver.client().send(post("/api/applications").header("X-CSRF-TOKEN", "bad")
                .contentType(MediaType.APPLICATION_JSON).content(json));
        MvcResult anonymousNoToken = new ApiClient(mockMvc).send(post("/api/applications")
                .contentType(MediaType.APPLICATION_JSON).content(json));
        MvcResult anonymousWithToken = apply(anonymous, json);

        for (MvcResult result : List.of(noToken, wrongToken, anonymousNoToken)) {
            assertEquals(403, status(result));
            assertEquals("E-1", JsonPath.read(body(result), "$.code"));
        }
        assertEquals(401, status(anonymousWithToken));
        assertEquals("E-2", JsonPath.read(body(anonymousWithToken), "$.code"));
        for (String path : new String[] {"/api/applications/mine", "/api/applications/1"}) {
            assertEquals(401, status(anonymous.send(get(path))), path);
        }
        assertEquals(before, jdbc.queryForObject("SELECT COUNT(*) FROM applications", Integer.class));
    }

    /** 取り消しと直しのメソッドと、挙げていない形の入口が拒まれることを確かめる。 */
    @Test
    void changeMethodsAreDenied() throws Exception {
        Person both = person(true, true);
        long id = applied(both.client(), 1, "a");
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", id);
        ApiClient client = both.client();
        String path = "/api/applications/" + id;

        for (MvcResult result : List.of(
                client.send(client.postWithToken(path)),
                client.send(client.postWithToken("/api/applications/pending")),
                client.send(get(path + "/approve")),
                client.send(put(path).header("X-CSRF-TOKEN", client.token)),
                client.send(patch(path).header("X-CSRF-TOKEN", client.token)),
                client.send(delete(path).header("X-CSRF-TOKEN", client.token)),
                client.send(put(path + "/approve").header("X-CSRF-TOKEN", client.token)),
                client.send(delete(path + "/reject").header("X-CSRF-TOKEN", client.token)))) {
            assertEquals(403, status(result));
            assertEquals("", body(result));
        }
        assertEquals(before, row(id));
    }

    /** 申請の行。 */
    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", id);
    }

    /** 合言葉を付けて、承認(approve)か却下(reject)を送る。id は URL に入れる文字。 */
    private static MvcResult handle(Person person, Object id, String action) throws Exception {
        return person.client().send(person.client().postWithToken("/api/applications/" + id + "/" + action));
    }

    /** 承認者の一覧には、申請中の他人の申請だけが番号の大きい順で出ることを確かめる。 */
    @Test
    void listsPendingApplicationsOfOthers() throws Exception {
        // 前のテストが残した申請中の申請を片付けて、一覧の全体を比べられるようにする
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM applications");
        Person both = person(true, true);
        Person other = person(true, false);
        Person approver = person(false, true);
        assertEquals("[]", body(approver.client().send(get("/api/applications/pending"))));
        long own = applied(both.client(), 1, "自分");
        long first = applied(other.client(), 2, "一");
        long approved = applied(other.client(), 3, "承認済み");
        long rejected = applied(other.client(), 4, "却下");
        long second = applied(other.client(), 5, "二");
        decide(approved, "APPROVED", both.id());
        decide(rejected, "REJECTED", approver.id());

        MvcResult result = both.client().send(get("/api/applications/pending"));

        assertEquals(200, status(result));
        List<Map<String, Object>> list = JsonPath.read(body(result), "$");
        assertEquals(List.of(second, first),
                list.stream().map(item -> ((Number) item.get("id")).longValue()).toList());
        assertEquals(Set.of("id", "applicantName", "amount", "content"), list.get(0).keySet());
        assertEquals("表示の名前 " + other.name(), list.get(0).get("applicantName"));
        assertEquals(5, list.get(0).get("amount"));
        assertEquals("二", list.get(0).get("content"));
        assertEquals(List.of(second, first, own), JsonPath.<List<Number>>read(
                body(approver.client().send(get("/api/applications/pending"))), "$[*].id").stream()
                .map(Number::longValue).toList());
    }

    /** 承認者は、申請中の他人の申請の詳細を見られ、扱ったあとは本人でも見られないことを確かめる。 */
    @Test
    void approverSeesDetailOnlyWhilePending() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        Person both = person(true, true);
        long id = applied(me.client(), 1, "a");

        for (Person viewer : List.of(approver, both)) {
            MvcResult detail = viewer.client().send(get("/api/applications/" + id));
            assertEquals(200, status(detail));
            assertEquals("表示の名前 " + me.name(), JsonPath.read(body(detail), "$.applicantName"));
        }
        assertEquals(200, status(handle(approver, id, "approve")));
        for (Person viewer : List.of(approver, both)) {
            MvcResult detail = viewer.client().send(get("/api/applications/" + id));
            assertEquals(404, status(detail));
            assertEquals("E-4", JsonPath.read(body(detail), "$.code"));
        }
    }

    /** 承認と却下の応答と表の行が合い、申請者が結果を見られることを確かめる。本文は使わない。 */
    @Test
    void approvesAndRejects() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        Person both = person(true, true);

        for (String[] action : new String[][] {{"approve", "APPROVED"}, {"reject", "REJECTED"}}) {
            for (Person handler : List.of(approver, both)) {
                long id = applied(me.client(), 1, "a");
                Instant before = Instant.now().truncatedTo(ChronoUnit.SECONDS);
                MvcResult result = handler.client().send(handler.client()
                        .postWithToken("/api/applications/" + id + "/" + action[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PENDING\",\"handledBy\":" + me.id() + "}"));
                Instant after = Instant.now().plusSeconds(1);

                assertEquals(200, status(result), body(result));
                Map<String, Object> response = JsonPath.read(body(result), "$");
                assertEquals(Set.of("id", "status"), response.keySet());
                assertEquals(id, ((Number) response.get("id")).longValue());
                assertEquals(action[1], response.get("status"));
                assertEquals(action[1], row(id).get("status"));
                assertEquals(handler.id(), row(id).get("handled_by"));
                Instant at = jdbc.queryForObject(
                        "SELECT handled_at FROM applications WHERE id = ?", OffsetDateTime.class, id).toInstant();
                assertFalse(at.isBefore(before) || at.isAfter(after), at.toString());

                String detail = body(me.client().send(get("/api/applications/" + id)));
                assertEquals(action[1], JsonPath.read(detail, "$.status"));
                assertEquals("表示の名前 " + handler.name(), JsonPath.read(detail, "$.handledByName"));
                assertEquals(at, Instant.parse(JsonPath.read(detail, "$.handledAt")));
                String mine = body(me.client().send(get("/api/applications/mine")));
                assertEquals(action[1], JsonPath.read(mine, "$[0].status"));
                assertEquals("表示の名前 " + handler.name(), JsonPath.read(mine, "$[0].handledByName"));
                assertEquals(at, Instant.parse(JsonPath.read(mine, "$[0].handledAt")));
            }
        }
    }

    /** 扱えない場合が、仕様の状態コードと本文になり、行が変わらないことを確かめる。 */
    @Test
    void refusalsChangeNothing() throws Exception {
        Person me = person(true, false);
        Person both = person(true, true);
        Person approver = person(false, true);
        // 役割をあとから外した形を作るため、承認者だけの人の申請を直接入れる
        long approversOwn = jdbc.queryForObject("SELECT id FROM FINAL TABLE (INSERT INTO applications "
                + "(applicant_id, amount, content, status) VALUES (?, 1, 'a', 'PENDING'))", Long.class,
                approver.id());
        long othersApproved = applied(me.client(), 1, "a");
        long othersRejected = applied(me.client(), 1, "a");
        long ownApproved = applied(both.client(), 1, "a");
        long ownRejected = applied(both.client(), 1, "a");
        long ownPending = applied(both.client(), 1, "a");
        decide(othersApproved, "APPROVED", both.id());
        decide(othersRejected, "REJECTED", approver.id());
        decide(ownApproved, "APPROVED", approver.id());
        decide(ownRejected, "REJECTED", approver.id());
        List<Map<String, Object>> before = jdbc.queryForList("SELECT * FROM applications ORDER BY id");

        for (String action : new String[] {"approve", "reject"}) {
            for (Object id : new Object[] {othersApproved, othersRejected, 999999999, "abc", "0", "-1",
                "99999999999999999999"}) {
                for (Person handler : List.of(approver, both)) {
                    assertRefused(handle(handler, id, action), 404,
                            "{\"code\":\"E-4\",\"message\":\"指定した申請がありません。\"}");
                }
            }
            assertRefused(handle(approver, approversOwn, action), 404,
                    "{\"code\":\"E-4\",\"message\":\"指定した申請がありません。\"}");
            for (long id : new long[] {ownApproved, ownRejected}) {
                assertRefused(handle(both, id, action), 409,
                        "{\"code\":\"E-5\",\"message\":\"この申請は申請中ではありません。\"}");
            }
            assertRefused(handle(both, ownPending, action), 403,
                    "{\"code\":\"E-6\",\"message\":\"自分の申請は承認も却下もできません。\"}");
        }

        assertEquals(before, jdbc.queryForList("SELECT * FROM applications ORDER BY id"));
    }

    /** 応答の状態コードと本文を確かめる。 */
    private static void assertRefused(MvcResult result, int status, String body) throws Exception {
        assertEquals(status, status(result), body(result));
        assertEquals(body, body(result));
    }

    /** 偽の送信、ログインしていない、役割が足りない、の順に拒み、行が変わらないことを確かめる。 */
    @Test
    void approverEntriesCheckForgedThenLoginThenRole() throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        long id = applied(me.client(), 1, "a");
        Map<String, Object> before = row(id);
        ApiClient anonymous = new ApiClient(mockMvc);
        anonymous.fetchToken();

        for (String action : new String[] {"approve", "reject"}) {
            for (Object target : new Object[] {id, 999999999}) {
                String path = "/api/applications/" + target + "/" + action;
                for (MvcResult result : List.of(
                        new ApiClient(mockMvc).send(post(path)),
                        approver.client().send(post(path)),
                        approver.client().send(post(path).header("X-CSRF-TOKEN", "bad")),
                        me.client().send(post(path)))) {
                    assertEquals(403, status(result));
                    assertEquals("E-1", JsonPath.read(body(result), "$.code"));
                }
                MvcResult notLoggedIn = anonymous.send(anonymous.postWithToken(path));
                assertEquals(401, status(notLoggedIn));
                assertEquals("E-2", JsonPath.read(body(notLoggedIn), "$.code"));
                assertRefused(handle(me, target, action), 403,
                        "{\"code\":\"E-3\",\"message\":\"その操作はできません。\"}");
            }
        }
        assertRefused(me.client().send(get("/api/applications/pending")), 403,
                "{\"code\":\"E-3\",\"message\":\"その操作はできません。\"}");
        assertRefused(me.client().send(get(URI.create("/api/applications/%70ending"))), 403,
                "{\"code\":\"E-3\",\"message\":\"その操作はできません。\"}");
        assertEquals(401, status(anonymous.send(get("/api/applications/pending"))));
        assertEquals(before, row(id));
    }

    /**
     * 書き換えが失敗したら、問い合わせ番号だけを返し、行が変わらないことを確かめる。
     * ログインしたあとに承認者の行を消して、表の結び付きの制約で本当に失敗させる。
     */
    @Test
    void handleFailureReturnsOnlyInquiryNumber(CapturedOutput output) throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        long id = applied(me.client(), 1, "typed-content");
        Map<String, Object> before = row(id);
        jdbc.update("DELETE FROM users WHERE id = ?", approver.id());

        for (String action : new String[] {"approve", "reject"}) {
            MvcResult result = handle(approver, id, action);
            assertEquals(500, status(result));
            assertEquals(Set.of("inquiryId"), JsonPath.<Map<String, Object>>read(body(result), "$").keySet());
        }
        assertEquals(before, row(id));
        assertFalse(output.getAll().contains("typed-content"));
        assertFalse(output.getOut().contains("操作=承認 利用する人=" + approver.id()));
        assertFalse(output.getOut().contains("操作=却下 利用する人=" + approver.id()));
    }

    /** 承認、却下と、権限がなく拒んだ操作が記録に残り、内容と打ち込まれた文字が出ないことを確かめる。 */
    @Test
    void decisionOperationsAreRecorded(CapturedOutput output) throws Exception {
        Person me = person(true, false);
        Person both = person(true, true);
        Person approver = person(false, true);
        ApiClient anonymous = new ApiClient(mockMvc);
        anonymous.fetchToken();
        long approved = applied(me.client(), 4321, "secret-content");
        long rejected = applied(me.client(), 4321, "secret-content");
        long own = applied(both.client(), 4321, "secret-content");

        handle(approver, approved, "approve");
        handle(approver, rejected, "reject");
        handle(both, own, "approve");
        handle(approver, approved, "reject");
        handle(me, own, "approve");
        for (String typed : new String[] {"typed%3Cword%3E", "typed%0Aword", "typed%20word"}) {
            URI uri = URI.create("/api/applications/" + typed + "/approve");
            approver.client().send(post(uri));
            anonymous.send(post(uri).header("X-CSRF-TOKEN", anonymous.token));
            me.client().send(post(uri).header("X-CSRF-TOKEN", me.client().token));
            approver.client().send(post(uri).header("X-CSRF-TOKEN", approver.client().token));
        }

        String log = output.getOut();
        String approveEntry = "入口=POST /api/applications/{番号}/approve 利用する人=";
        assertTrue(log.contains("操作=承認 利用する人=" + approver.id() + " 申請=" + approved));
        assertTrue(log.contains("操作=却下 利用する人=" + approver.id() + " 申請=" + rejected));
        assertTrue(log.contains("(E-6) " + approveEntry + both.id() + " 申請=" + own));
        assertTrue(log.contains("(E-4) 入口=POST /api/applications/{番号}/reject 利用する人=" + approver.id()
                + " 申請=" + approved));
        assertTrue(log.contains("(E-3) " + approveEntry + me.id() + " 申請=" + own));
        for (String code : new String[] {"(E-1) ", "(E-2) ", "(E-3) ", "(E-4) "}) {
            assertTrue(log.contains(code + approveEntry), code);
        }
        for (String secret : List.of("secret-content", "typed", "4321 ")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
    }

    /** 申請と拒んだ操作が記録に残り、内容と打ち込まれた文字が出ないことを確かめる。 */
    @Test
    void operationsAreRecordedWithoutContentOrTypedText(CapturedOutput output) throws Exception {
        Person me = person(true, false);
        Person approver = person(false, true);
        ApiClient anonymous = new ApiClient(mockMvc);
        anonymous.fetchToken();

        long id = applied(me.client(), 4321, "secret-content");
        me.client().send(get("/api/applications/999999999"));
        approver.client().send(get("/api/applications/mine"));
        // 承認者にとって、ない番号の詳細
        approver.client().send(get("/api/applications/999999998"));
        // 読めない番号(記号と改行を符号にした形)
        for (String typed : new String[] {"typed%3Cword%3E", "typed%0Aword", "typed%20word"}) {
            URI uri = URI.create("/api/applications/" + typed);
            me.client().send(get(uri));
            anonymous.send(get(uri));
            me.client().send(put(uri));
            approver.client().send(put(uri).header("X-CSRF-TOKEN", approver.client().token));
        }

        String log = output.getOut();
        assertTrue(log.contains("操作=申請 利用する人=" + me.id() + " 申請=" + id));
        assertTrue(log.contains(
                "(E-4) 入口=GET /api/applications/{番号} 利用する人=" + me.id() + " 申請=999999999"));
        assertTrue(log.contains(
                "(E-4) 入口=GET /api/applications/{番号} 利用する人=" + approver.id() + " 申請=999999998"));
        assertTrue(log.contains("(E-3) 入口=GET /api/applications/mine 利用する人=" + approver.id()));
        assertTrue(log.contains("(E-2) 入口=GET /api/applications/{番号} "));
        for (String secret : List.of("secret-content", "typed", "4321 ")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
    }

    /** 大きさの欄のない上限の中の要求の、日本語を含む内容が、そのまま保存されることを確かめる。 */
    @Test
    void bodyWithoutLengthIsSavedAsSent() throws Exception {
        Person me = person(true, false);

        // 大きさの欄がない(-1)要求は、テスト用の部品の初めの形では作れないので、欄の値だけを差し替える
        MvcResult result = mockMvc.perform(context -> {
            MockHttpServletRequest request = new MockHttpServletRequest(context, "POST", "/api/applications") {
                @Override
                public int getContentLength() {
                    return -1;
                }

                @Override
                public long getContentLengthLong() {
                    return -1;
                }
            };
            request.setContentType(MediaType.APPLICATION_JSON_VALUE);
            request.setContent("{\"amount\":5,\"content\":\"交通費の精算\"}".getBytes(StandardCharsets.UTF_8));
            request.addHeader("X-CSRF-TOKEN", me.client().token);
            request.setCookies(me.client().session);
            return request;
        }).andReturn();

        assertEquals(201, status(result), body(result));
        assertEquals("交通費の精算", jdbc.queryForObject(
                "SELECT content FROM applications WHERE applicant_id = ?", String.class, me.id()));
    }
}
