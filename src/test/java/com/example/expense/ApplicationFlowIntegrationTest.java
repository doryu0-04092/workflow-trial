/*
 * 役割: 経費の申請の API を、受け口、守りの設定、サービス、H2 のデータベースまでつないで確かめる(T-1b)。
 * 存在理由: 入力の確かめ、役割ごとの入口、他人の申請の扱い、エラーの順と形、操作の記録を確かめるため。
 * H2 は文字の長さを UTF-16 の数で数えるため、サロゲートペアを含む200文字の保存は E2E(ApplicationSchemaIT)で確かめる。
 */
package com.example.expense;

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
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 申請の流れ。 */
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

    /** 承認か却下をした形の行にする(承認の入口は次の機能で作るので、直接書き換える)。 */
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

    /** 承認者の側の入口と、取り消しと直しのメソッドが拒まれることを確かめる。 */
    @Test
    void approverEntriesAndChangeMethodsAreDenied() throws Exception {
        Person both = person(true, true);
        long id = applied(both.client(), 1, "a");
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", id);
        ApiClient client = both.client();
        String path = "/api/applications/" + id;

        for (MvcResult result : List.of(
                client.send(get("/api/applications/pending")),
                client.send(get(URI.create("/api/applications/%70ending"))),
                client.send(client.postWithToken(path + "/approve")),
                client.send(client.postWithToken(path + "/reject")),
                client.send(client.postWithToken(path)),
                client.send(put(path).header("X-CSRF-TOKEN", client.token)),
                client.send(patch(path).header("X-CSRF-TOKEN", client.token)),
                client.send(delete(path).header("X-CSRF-TOKEN", client.token)))) {
            assertEquals(403, status(result));
            assertEquals("", body(result));
        }
        assertEquals(401, status(new ApiClient(mockMvc).send(get("/api/applications/pending"))));
        assertEquals(before, jdbc.queryForMap("SELECT * FROM applications WHERE id = ?", id));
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
        approver.client().send(get("/api/applications/" + id));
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
                "(E-4) 入口=GET /api/applications/{番号} 利用する人=" + approver.id() + " 申請=" + id));
        assertTrue(log.contains("(E-3) 入口=GET /api/applications/mine 利用する人=" + approver.id()));
        assertTrue(log.contains("(E-2) 入口=GET /api/applications/{番号} "));
        for (String secret : List.of("secret-content", "typed", "4321 ")) {
            assertFalse(output.getAll().contains(secret), secret);
        }
    }
}
