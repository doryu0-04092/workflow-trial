/*
 * 役割: ログインの状態の保存の形を、受け口、守りの設定、部品(Spring Session)、H2 のデータベースまでつないで
 * 確かめる(T-1b)。
 * 存在理由: データベースの値を書き換えられても、決めていない部品を組み立てず、仕様のエラーになり、
 * もう一度ログインできることを確かめるため。
 */
package com.example.expense.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.example.expense.repository.UserRepository;
import com.example.expense.support.ApiClient;
import com.example.expense.support.SerializedProbe;
import com.example.expense.support.TestUsers;
import com.example.expense.support.UseFakeMail;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/** ログインの状態の保存の形。 */
@UseFakeMail
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class SessionFormIntegrationTest {

    /** ログインした人の値の名前。 */
    private static final String CONTEXT = "SPRING_SECURITY_CONTEXT";

    /** CSRF トークンの値の名前。 */
    private static final String CSRF = "org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository.CSRF_TOKEN";

    private static final String UNREADABLE = "操作=ログインの状態を読めなかった 利用する人=番号なし(読めない)";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JdbcIndexedSessionRepository sessions;

    /** ログインした人1人分の、名前、パスワード、呼び出し役。 */
    private record LoggedIn(String name, String password, ApiClient client) {
    }

    /** 新しい申請者を入れて、ログインし、CSRF トークンを受け取る。 */
    private LoggedIn loggedIn() throws Exception {
        String name = TestUsers.uniqueName();
        String password = TestUsers.newPassword();
        users.insertIfAbsent(TestUsers.applicant(name, password));
        ApiClient client = new ApiClient(mockMvc);
        assertEquals(200, client.login(name, password).getResponse().getStatus());
        client.fetchToken();
        return new LoggedIn(name, password, client);
    }

    /** Cookie の値から、ログインの状態の番号を取り出す。 */
    private static String sessionId(ApiClient client) {
        return new String(Base64.getDecoder().decode(client.session.getValue()), StandardCharsets.UTF_8);
    }

    /** 保存された値を、データベースから直接読む。 */
    private byte[] stored(ApiClient client, String attribute) {
        return jdbc.queryForObject("""
                SELECT ATTRIBUTE_BYTES FROM SPRING_SESSION_ATTRIBUTES WHERE ATTRIBUTE_NAME = ?
                AND SESSION_PRIMARY_ID = (SELECT PRIMARY_ID FROM SPRING_SESSION WHERE SESSION_ID = ?)
                """, byte[].class, attribute, sessionId(client));
    }

    /** 保存された値を、データベースで直接書き換える。 */
    private void rewrite(ApiClient client, String attribute, byte[] value) {
        assertEquals(1, jdbc.update("""
                UPDATE SPRING_SESSION_ATTRIBUTES SET ATTRIBUTE_BYTES = ? WHERE ATTRIBUTE_NAME = ?
                AND SESSION_PRIMARY_ID = (SELECT PRIMARY_ID FROM SPRING_SESSION WHERE SESSION_ID = ?)
                """, value, attribute, sessionId(client)));
    }

    /** 応答の状態コードと、エラーの番号を確かめる。 */
    private static void assertError(int status, String code, MvcResult result) throws Exception {
        assertEquals(status, result.getResponse().getStatus());
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(code, JsonPath.read(body, "$.code"));
        assertEquals(Set.of("code", "message"), JsonPath.<Map<String, Object>>read(body, "$").keySet());
    }

    /** 同じ Cookie のまま、CSRF トークンを受け取り直してログインし直すと、ふつうに使えることを確かめる。 */
    private void assertCanLoginAgain(LoggedIn person) throws Exception {
        ApiClient client = person.client();
        String cookie = client.session.getValue();
        client.fetchToken();
        assertEquals(cookie, client.session.getValue());
        assertEquals(200, client.login(person.name(), person.password()).getResponse().getStatus());
        assertEquals(200, client.send(get("/api/me")).getResponse().getStatus());
        client.fetchToken();
        assertEquals(204, client.send(client.postWithToken("/api/logout")).getResponse().getStatus());
    }

    /** 保存された値が、2種類の決まった形の JSON で、クラスの名前も秘密も含まないことを確かめる。 */
    @Test
    void storedValuesAreDecidedJson() throws Exception {
        LoggedIn person = loggedIn();
        long id = users.findByLoginName(person.name()).orElseThrow().id();

        byte[] context = stored(person.client(), CONTEXT);
        byte[] token = stored(person.client(), CSRF);

        assertEquals(Map.of("kind", "loginUser", "id", (int) id, "loginName", person.name(),
                "displayName", "表示の名前 " + person.name(), "roles", List.of("APPLICANT")),
                JsonMapper.shared().readValue(context, Map.class));
        Map<?, ?> csrf = JsonMapper.shared().readValue(token, Map.class);
        assertEquals(Set.of("kind", "token"), csrf.keySet());
        assertEquals("csrfToken", csrf.get("kind"));
        for (byte[] value : List.of(context, token)) {
            String text = new String(value, StandardCharsets.UTF_8);
            // Java の直列化の初めの2バイト(AC ED)でない
            assertFalse(value[0] == (byte) 0xac && value[1] == (byte) 0xed);
            for (String word : List.of("com.example", "org.springframework", "java.", "argon2", person.password())) {
                assertFalse(text.contains(word), word);
            }
        }
        assertEquals(person.name(), jdbc.queryForObject(
                "SELECT PRINCIPAL_NAME FROM SPRING_SESSION WHERE SESSION_ID = ?", String.class,
                sessionId(person.client())));
    }

    /** ログインした人の値を直列化した部品に書き換えても、組み立てず、ログインしていない人と同じになることを確かめる。 */
    @Test
    void serializedPartInLoginValueIsNotBuilt(CapturedOutput output) throws Exception {
        LoggedIn person = loggedIn();
        byte[] probe = SerializedProbe.resetAndSerialize();
        rewrite(person.client(), CONTEXT, probe);
        int mark = output.getOut().length();

        assertError(401, "E-2", person.client().send(get("/api/me")));

        assertFalse(SerializedProbe.built());
        String log = output.getOut().substring(mark);
        assertTrue(log.contains(UNREADABLE), log);
        for (String word : List.of("SerializedProbe", "LoginUser", "Exception", person.name())) {
            assertFalse(log.contains(word), word);
        }
        assertCanLoginAgain(person);
        assertFalse(SerializedProbe.built());
        // 同じ値を Java の初めの読み方で読めば印が立つので、このテストは危険を見つけられる
        SerializedProbe.readWithJavaDefault(probe);
        assertTrue(SerializedProbe.built());
    }

    /** CSRF トークンの値を直列化した部品に書き換えても、組み立てず、CSRF トークンが違うときと同じになることを確かめる。 */
    @Test
    void serializedPartInTokenValueIsNotBuilt() throws Exception {
        LoggedIn person = loggedIn();
        ApiClient client = person.client();
        byte[] probe = SerializedProbe.resetAndSerialize();
        rewrite(client, CSRF, probe);

        assertEquals(200, client.send(get("/api/me")).getResponse().getStatus());
        assertError(403, "E-1", client.send(client.postWithToken("/api/logout")));

        assertFalse(SerializedProbe.built());
        // ログインは残る
        assertEquals(200, client.send(get("/api/me")).getResponse().getStatus());
        assertCanLoginAgain(person);
        assertFalse(SerializedProbe.built());
        SerializedProbe.readWithJavaDefault(probe);
        assertTrue(SerializedProbe.built());
    }

    /** 形の違う値に書き換えたときの応答と記録に、書き換えた値も内部の情報も出ないことを確かめる。 */
    @Test
    void rewrittenValuesAreRefusedWithoutLeaking(CapturedOutput output) throws Exception {
        String marker = "rewritten-marker";
        List<byte[]> values = List.of(
                ("{\"@class\":\"" + marker + "\",\"kind\":\"loginUser\",\"id\":1,\"loginName\":\"a\","
                        + "\"displayName\":\"b\",\"roles\":[\"APPROVER\"]}").getBytes(StandardCharsets.UTF_8),
                ("{\"kind\":\"" + marker + "\"}").getBytes(StandardCharsets.UTF_8),
                ("{\"kind\":\"loginUser\"," + marker + "\u0000").getBytes(StandardCharsets.UTF_8));
        for (byte[] value : values) {
            LoggedIn person = loggedIn();
            ApiClient client = person.client();
            int mark = output.getOut().length();

            rewrite(client, CSRF, value);
            assertError(403, "E-1", client.send(client.postWithToken("/api/logout")));
            rewrite(client, CONTEXT, value);
            MvcResult me = client.send(get("/api/me"));
            assertError(401, "E-2", me);

            String body = me.getResponse().getContentAsString(StandardCharsets.UTF_8);
            String log = output.getOut().substring(mark);
            assertTrue(log.contains(UNREADABLE), log);
            for (String word : List.of(marker, "@class", "LoginUser", "Exception", "Jackson", "jackson")) {
                assertFalse(body.contains(word), word);
                assertFalse(log.contains(word), word);
            }
            assertCanLoginAgain(person);
        }
    }

    /** ログインした人の値と CSRF トークンの値を入れ替えても、どちらとしても通らないことを確かめる。 */
    @Test
    void swappedValuesAreNotAccepted(CapturedOutput output) throws Exception {
        LoggedIn person = loggedIn();
        ApiClient client = person.client();
        byte[] context = stored(client, CONTEXT);
        byte[] token = stored(client, CSRF);
        String storedToken = (String) JsonMapper.shared().readValue(token, Map.class).get("token");
        String sentToken = client.token;
        rewrite(client, CONTEXT, token);
        rewrite(client, CSRF, context);
        int mark = output.getOut().length();

        assertError(401, "E-2", client.send(get("/api/me")));
        assertError(403, "E-1", client.send(client.postWithToken("/api/logout")));
        assertError(401, "E-2", client.send(get("/api/me")));
        String newToken = client.fetchToken();

        String log = output.getOut().substring(mark);
        assertTrue(log.contains(UNREADABLE), log);
        for (String word : List.of(storedToken, sentToken, newToken, person.name(), "表示の名前")) {
            assertFalse(log.contains(word), word);
        }
        assertCanLoginAgain(person);
    }

    /** 入れ替わった値のままで、先に CSRF トークンを受け取っても失敗せず、ログインし直せることを確かめる。 */
    @Test
    void tokenCanBeFetchedRightAfterSwap() throws Exception {
        LoggedIn person = loggedIn();
        ApiClient client = person.client();
        byte[] context = stored(client, CONTEXT);
        rewrite(client, CONTEXT, stored(client, CSRF));
        rewrite(client, CSRF, context);

        assertCanLoginAgain(person);
    }

    /** 2種類のほかのものは、新しい状態にも今ある状態にも保存されないことを確かめる。 */
    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void otherValuesAreNotSaved() throws Exception {
        // 部品の中の状態の型は外から使えないので、インターフェースの型にして呼ぶ
        SessionRepository<Session> repository = (SessionRepository) sessions;
        Session created = repository.createSession();
        created.setAttribute("other", "secret-value");

        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class, () -> repository.save(created));

        assertFalse(refused.getMessage().contains("secret-value"));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID = ?", Integer.class, created.getId()));

        LoggedIn person = loggedIn();
        Session existing = repository.findById(sessionId(person.client()));
        existing.setAttribute("other", "secret-value");

        assertThrows(IllegalArgumentException.class, () -> repository.save(existing));

        assertEquals(List.of(CONTEXT, CSRF).stream().sorted().toList(), jdbc.queryForList("""
                SELECT ATTRIBUTE_NAME FROM SPRING_SESSION_ATTRIBUTES
                WHERE SESSION_PRIMARY_ID = (SELECT PRIMARY_ID FROM SPRING_SESSION WHERE SESSION_ID = ?)
                """, String.class, sessionId(person.client())).stream().sorted().toList());
    }
}
