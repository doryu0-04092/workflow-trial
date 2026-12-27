/*
 * 役割: 利用する人の一覧の確かめと登録の単体のテスト(テスト計画書の「パスワードの照合と、利用する人の登録」)。
 * 存在理由: 崩れた一覧の各場合で起動を止める例外が出て、その文に中身が出ないことを確かめるため。
 */
package com.example.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.json.JsonMapper;

/** 一覧の確かめ。 */
class UserRegistrationServiceTest {

    /** 2つ分の大きさを使う文字(サロゲートペア)。 */
    private static final String WIDE = "\uD842\uDFB7";

    /** 決めた方式と設定の部分。 */
    private static final String PREFIX = "$argon2id$v=19$m=19456,t=2,p=1$";

    /** 決めた形のハッシュ(中身は架空。ソルトは16バイト、出力は32バイト)。 */
    private static final String HASH = PREFIX + base64(16) + "$" + base64(32);

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private final UserRepository users = mock(UserRepository.class);

    private final UserRegistrationService service =
            new UserRegistrationService(users, JsonMapper.shared(), VALIDATOR);

    /** 指定のバイト数の、詰め物のない Base64 を作る。 */
    private static String base64(int bytes) {
        return Base64.getEncoder().withoutPadding().encodeToString(new byte[bytes]);
    }

    /** 形の正しい1人分を作る。 */
    private static Map<String, Object> item() {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("loginName", "taro");
        item.put("displayName", "表示の名前");
        item.put("roles", List.of("APPLICANT"));
        item.put("email", "taro@example.com");
        item.put("passwordHash", HASH);
        return item;
    }

    /** 値を JSON の文字にする。 */
    private static String json(Object value) {
        return JsonMapper.shared().writeValueAsString(value);
    }

    /** 1番目の項目を変えた一覧で、その項目の名前を含む例外が出ることを確かめる。 */
    private void assertStops(String field, Consumer<Map<String, Object>> change) {
        Map<String, Object> item = item();
        change.accept(item);
        UserListException error =
                assertThrows(UserListException.class, () -> service.register(json(List.of(item))));
        assertEquals("利用する人の一覧の 1 番目の " + field + " が正しくありません", error.getMessage());
        assertNull(error.getCause());
        verify(users, never()).insertIfAbsent(any());
    }

    /** 1番目の項目を指定の値にした一覧で、上の確かめをする。 */
    private void assertStops(String field, String value) {
        assertStops(field, item -> item.put(field, value));
    }

    /** 正しい一覧の全員を、項目のとおりに登録することを確かめる。 */
    @Test
    void registersValidList() {
        Map<String, Object> second = item();
        second.put("loginName", "hanako");
        second.put("roles", List.of("APPROVER"));

        service.register(json(List.of(item(), second)));

        ArgumentCaptor<UserAccount> saved = ArgumentCaptor.forClass(UserAccount.class);
        verify(users, org.mockito.Mockito.times(2)).insertIfAbsent(saved.capture());
        assertEquals(new UserAccount(null, "taro", "表示の名前", "taro@example.com", HASH, true, false, 0, null),
                saved.getAllValues().get(0));
        assertEquals(true, saved.getAllValues().get(1).isApprover());
        assertEquals(false, saved.getAllValues().get(1).isApplicant());
    }

    /** 空の一覧は、だれも登録しないことを確かめる。 */
    @Test
    void emptyListRegistersNobody() {
        service.register("[]");

        verify(users, never()).insertIfAbsent(any());
    }

    /** 無い一覧や、並びや組の形でない一覧で止まることを確かめる。 */
    @Test
    void unreadableListStops() {
        for (String json : new String[] {null, "", "　", "{", "{}", "\"text\"", "[] []", "[1]", "[null]"}) {
            UserListException error = assertThrows(UserListException.class, () -> service.register(json), json);
            assertNull(error.getCause());
        }
        verify(users, never()).insertIfAbsent(any());
    }

    /** 項目が欠けている、空、文字でないときに止まることを確かめる。 */
    @Test
    void missingBlankOrNonTextItemsStop() {
        for (String field : new String[] {"loginName", "displayName", "email", "passwordHash"}) {
            assertStops(field, item -> item.remove(field));
            assertStops(field, item -> item.put(field, null));
            assertStops(field, item -> item.put(field, ""));
            assertStops(field, item -> item.put(field, " 　"));
            assertStops(field, item -> item.put(field, 1));
        }
    }

    /** 役割がない、形が違う、知らない名前のときに止まることを確かめる。 */
    @Test
    void badRolesStop() {
        assertStops("roles", item -> item.remove("roles"));
        assertStops("roles", item -> item.put("roles", "APPLICANT"));
        assertStops("roles", item -> item.put("roles", List.of()));
        assertStops("roles", item -> item.put("roles", List.of(1)));
        assertStops("roles", item -> item.put("roles", List.of("ADMIN")));
        assertStops("roles", item -> item.put("roles", List.of("applicant")));
    }

    /** ログインの名前の長さの境目と、前後の空白を確かめる。 */
    @Test
    void loginNameLengthAndSurroundingSpaces() {
        assertStops("loginName", item -> item.put("loginName", "a".repeat(101)));
        for (String name : new String[] {" taro", "taro ", "　taro", "taro　", "taro\n"}) {
            assertStops("loginName", item -> item.put("loginName", name));
        }
        Map<String, Object> item = item();
        item.put("loginName", "a".repeat(100));
        service.register(json(List.of(item)));
        verify(users).insertIfAbsent(any());
    }

    /** 一覧の中で名前が重なると止まることを確かめる。 */
    @Test
    void duplicateLoginNameStops() {
        UserListException error = assertThrows(UserListException.class,
                () -> service.register(json(List.of(item(), item()))));

        assertEquals("利用する人の一覧の 2 番目の loginName が正しくありません", error.getMessage());
        verify(users, never()).insertIfAbsent(any());
    }

    /** 指定の長さの、形の正しいメールアドレスを作る。 */
    private static String emailOfLength(int length) {
        // 「@」の前は64文字まで、「@」の後ろの区切りは63文字までという形の決まりの中で長さを作る
        String domain = "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(length - 64 - 1 - 128);
        return "a".repeat(64) + "@" + domain;
    }

    /** メールアドレスの長さの境目を確かめる。 */
    @Test
    void emailLengthBoundary() {
        assertEquals(254, emailOfLength(254).length());
        assertStops("email", item -> item.put("email", emailOfLength(255)));
        Map<String, Object> item = item();
        item.put("email", emailOfLength(254));
        service.register(json(List.of(item)));
        verify(users).insertIfAbsent(any());
    }

    /** 形の違うメールアドレスと、制御文字を含むもので止まることを確かめる。 */
    @Test
    void brokenEmailStops() {
        for (String email : new String[] {
            "taro", "taro@", "@example.com", "a b@example.com", "taro@example.com\n", "ta\rro@example.com",
            "\"a\tb\"@example.com", "taro@example.com\u0085"
        }) {
            assertStops("email", item -> item.put("email", email));
        }
    }

    /** 行の区切りと段落の区切りの文字を含むメールアドレスで止まることを確かめる。 */
    @Test
    void emailWithLineOrParagraphSeparatorStops() {
        for (String email : new String[] {"ta\u2028ro@example.com", "ta\u2029ro@example.com"}) {
            assertStops("email", item -> item.put("email", email));
        }
    }

    /** 前後に、改行できない空白や全角の空白があるメールアドレスとログインの名前で止まることを確かめる。 */
    @Test
    void surroundingSpacesOfAnyKindStop() {
        for (String space : new String[] {" ", "\u00A0", "\u2007", "\u202F", "\u3000"}) {
            assertStops("email", item -> item.put("email", space + "taro@example.com"));
            assertStops("email", item -> item.put("email", "taro@example.com" + space));
            assertStops("loginName", item -> item.put("loginName", space + "taro"));
            assertStops("loginName", item -> item.put("loginName", "taro" + space));
        }
    }

    /** 改行できない空白だけの項目で止まることを確かめる。 */
    @Test
    void noBreakSpaceOnlyItemsStop() {
        for (String field : new String[] {"loginName", "displayName", "email", "passwordHash"}) {
            assertStops(field, item -> item.put(field, "\u00A0\u2007\u202F"));
        }
    }

    /** 方式や設定の値が違うハッシュで止まることを確かめる。 */
    @Test
    void wrongHashStops() {
        for (String hash : new String[] {
            "{noop}password",
            "{argon2}" + HASH,
            "$2a$10$abcdefghijklmnopqrstuuabcdefghijklmnopqrstuvwxyz01234",
            HASH.replace("argon2id", "argon2i"),
            HASH.replace("m=19456", "m=4096"),
            HASH.replace("t=2", "t=3"),
            HASH.replace("p=1", "p=2"),
            HASH.replace("v=19", "v=16"),
            HASH + "$",
            "$argon2id$v=19$m=19456,t=2,p=1$$aGFzaA"
        }) {
            assertStops("passwordHash", item -> item.put("passwordHash", hash));
        }
    }

    /** ソルトが16バイト、出力が32バイトから1バイトでもずれるハッシュで止まることを確かめる。 */
    @Test
    void wrongSaltOrOutputLengthStops() {
        for (String parts : new String[] {
            base64(15) + "$" + base64(32),
            base64(17) + "$" + base64(32),
            base64(16) + "$" + base64(31),
            base64(16) + "$" + base64(33),
            base64(32) + "$" + base64(16)
        }) {
            assertStops("passwordHash", item -> item.put("passwordHash", PREFIX + parts));
        }
    }

    /** ソルトか出力の片方だけが Base64 として読めないハッシュでも止まることを確かめる。 */
    @Test
    void undecodableSaltOrOutputStops() {
        for (String parts : new String[] {"a$" + base64(32), base64(16) + "$a"}) {
            assertStops("passwordHash", item -> item.put("passwordHash", PREFIX + parts));
        }
    }

    /** 指定の項目を変えた一覧が、その値のまま登録されることを確かめる。 */
    private void assertRegisters(String field, String value) {
        UserRepository repository = mock(UserRepository.class);
        Map<String, Object> item = item();
        item.put(field, value);

        new UserRegistrationService(repository, JsonMapper.shared(), VALIDATOR).register(json(List.of(item)));

        verify(repository).insertIfAbsent(any());
    }

    /** ログインの名前は、半角の英字、数字、「.」「_」「-」だけを認め、範囲の両端の隣の文字で止まることを確かめる。 */
    @Test
    void loginNameAllowsOnlyDecidedCharacters() {
        assertRegisters("loginName", "AZaz09._-");
        assertRegisters("loginName", "-");
        // 「@」「[」「`」「{」「/」「:」は、認める範囲の両端のすぐ隣の文字
        for (String name : new String[] {
            "ta@ro", "ta[ro", "ta`ro", "ta{ro", "ta/ro", "ta:ro", "ta ro", "ta+ro", "たろう", "ｔａｒｏ", "１",
            "é", "ta\u0000ro", "ta\u200Bro", "ta\uD800", WIDE
        }) {
            assertStops("loginName", item -> item.put("loginName", name));
        }
    }

    /** メールアドレスは、U+0021 から U+007E の文字だけを認めることを確かめる。 */
    @Test
    void emailAllowsOnlyVisibleAsciiCharacters() {
        // U+0021 は「!」、U+007E は「~」
        assertRegisters("email", "!#$%&'*+-/=?^_`{|}~.a1@example.com");
        for (String email : new String[] {
            "ta ro@example.com", "ta\u001Fro@example.com", "ta\u007Fro@example.com", "ta\u0080ro@example.com",
            "たろう@example.com", "taro@例え.jp", "ｔaro@example.com", "ta\u200Bro@example.com",
            "ta\uD800ro@example.com"
        }) {
            assertStops("email", item -> item.put("email", email));
        }
    }

    /** 表示の名前は、文字、結合の印、数字、句読点、記号と、間の半角と全角の空白を認めることを確かめる。 */
    @Test
    void displayNameAllowsDecidedCharacters() {
        for (String name : new String[] {
            "山田 太郎", "山田\u3000太郎", "Aa\u01C5\u02B0", "e\u0301\u0903\u20DD", "1\u2160\u00BD",
            "_-()\u00AB\u00BB.、。", "+$^\u00A9", WIDE, "\uD83D\uDE00"
        }) {
            assertRegisters("displayName", name);
        }
    }

    /**
     * 表示の名前の、制御文字、書式の文字、サロゲート、私用の文字、割り当てのない文字、
     * 決めた2つのほかの空白で止まることを確かめる。
     */
    @Test
    void displayNameRejectsOtherCharacters() {
        for (String character : new String[] {
            "\u0000", "\t", "\n", "\u007F", "\u0085", "\u00AD", "\u200B", "\u200D", "\u202E", "\uFEFF",
            "\uD800", "\uDC00", "\uE000", "\u0378", "\uFFFF", "\u00A0", "\u2003", "\u2028", "\u2029"
        }) {
            assertStops("displayName", item -> item.put("displayName", "山田" + character + "太郎"));
        }
    }

    /** 表示の名前の前後に空白があると止まることを確かめる。 */
    @Test
    void displayNameWithSurroundingSpacesStops() {
        for (String space : new String[] {" ", "\u3000", "\u00A0"}) {
            assertStops("displayName", item -> item.put("displayName", space + "山田"));
            assertStops("displayName", item -> item.put("displayName", "山田" + space));
        }
    }

    /** 後ろの1人が崩れていれば、前の人も登録しないことを確かめる。 */
    @Test
    void brokenLaterItemPreventsAllInserts() {
        List<Object> list = new ArrayList<>(List.of(item()));
        list.add(Map.of());

        assertThrows(UserListException.class, () -> service.register(json(list)));

        verify(users, never()).insertIfAbsent(any());
    }

    /** 登録の失敗の例外に、データベースの文を持ち込まないことを確かめる。 */
    @Test
    void databaseErrorMessageIsNotCarried() {
        when(users.insertIfAbsent(any())).thenThrow(new DataIntegrityViolationException("row taro@example.com"));

        UserListException error =
                assertThrows(UserListException.class, () -> service.register(json(List.of(item()))));

        assertFalse(error.getMessage().contains("example.com"));
        assertNull(error.getCause());
    }

    /** ソルトと出力が1バイトのハッシュは、形の確かめを通る文字でも止まることを確かめる(通ると、ログインの照合で部品が例外を出す)。 */
    @Test
    void hashWithTooShortSaltAndOutputStops() {
        assertStops("passwordHash", "$argon2id$v=19$m=19456,t=2,p=1$AA$AA");
    }

    /** ソルトと出力が Base64 として読めない長さ(1文字)のハッシュで止まることを確かめる。 */
    @Test
    void hashWithUndecodablePartsStops() {
        assertStops("passwordHash", "$argon2id$v=19$m=19456,t=2,p=1$a$b");
    }

    /** 行の区切り(U+2028)と段落の区切り(U+2029)が、アドレスの「@」の前と末尾にあると止まることを確かめる。 */
    @Test
    void emailWithLineSeparatorStops() {
        assertStops("email", "taro\u2028@example.com");
        assertStops("email", "taro@example.com\u2029");
    }

    /** 前後に全角の空白があるメールアドレスで止まることを確かめる。 */
    @Test
    void emailWithSurroundingFullWidthSpaceStops() {
        assertStops("email", "　taro@example.com");
        assertStops("email", "taro@example.com　");
    }

    /** 前後に改行できない空白(U+00A0)があるログインの名前で止まることを確かめる。 */
    @Test
    void loginNameWithSurroundingNoBreakSpaceStops() {
        assertStops("loginName", "\u00A0taro");
        assertStops("loginName", "taro\u00A0");
    }

    /** 対になっていないサロゲートを含むログインの名前で止まることを確かめる(その名前は、ログインで必ず E-7 になる)。 */
    @Test
    void loginNameWithUnpairedSurrogateStops() {
        assertStops("loginName", "taro\uD800");
        assertStops("loginName", "\uDC00taro");
    }
}
