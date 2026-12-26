/*
 * 役割: 利用する人の一覧(JSON)を確かめて、データベースに登録する。
 * 存在理由: 崩れた一覧で起動しないようにし、すでにいる人は書き換えないため。
 */
package com.example.expense.service;

import com.example.expense.dto.InputRules;
import com.example.expense.dto.Role;
import com.example.expense.dto.UserEntry;
import com.example.expense.entity.UserAccount;
import com.example.expense.repository.UserRepository;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 利用する人の登録。 */
@Service
public class UserRegistrationService {

    /**
     * Argon2id で、設定が m=19456、t=2、p=1 のハッシュの形(ソルトと出力は、詰め物のない Base64)。
     * 丸かっこの2か所で、ソルトと出力を取り出す。
     */
    private static final Pattern ARGON2ID_HASH =
            Pattern.compile("\\$argon2id\\$v=19\\$m=19456,t=2,p=1\\$([A-Za-z0-9+/]+)\\$([A-Za-z0-9+/]+)");

    /** ログインの名前に使ってよい文字。半角の英字、数字、「.」「_」「-」だけ。 */
    private static final Pattern LOGIN_NAME_CHARACTERS = Pattern.compile("[A-Za-z0-9._-]+");

    /** メールアドレスに使ってよい文字。半角の英数字と記号(U+0021 から U+007E。空白と制御文字は入らない)。 */
    private static final Pattern EMAIL_CHARACTERS = Pattern.compile("[\\x21-\\x7E]+");

    private final UserRepository users;

    private final JsonMapper jsonMapper;

    private final Validator validator;

    /** 利用する人の読み書き、JSON の解析、形の確かめの部品を受け取る。 */
    public UserRegistrationService(UserRepository users, JsonMapper jsonMapper, Validator validator) {
        this.users = users;
        this.jsonMapper = jsonMapper;
        this.validator = validator;
    }

    /**
     * 一覧をすべて確かめてから、まだいない人だけを登録する。
     *
     * @param json 一覧(無いときは null)
     * @throws UserListException 一覧が読めないか、項目が崩れているとき
     */
    @Transactional
    public void register(String json) {
        List<UserAccount> accounts = read(json);
        for (int i = 0; i < accounts.size(); i++) {
            try {
                users.insertIfAbsent(accounts.get(i));
            } catch (DataAccessException e) {
                // データベースの文には行の中身が含まれることがあるので、つながない
                throw new UserListException("利用する人の一覧の " + (i + 1) + " 番目を登録できません("
                        + e.getClass().getSimpleName() + ")");
            }
        }
    }

    /** 一覧の全体を読んで確かめ、登録する形の並びにする。1人でも崩れていれば例外にし、登録の前に止める。 */
    private List<UserAccount> read(String json) {
        if (InputRules.isBlank(json)) {
            throw new UserListException("利用する人の一覧がありません");
        }
        JsonNode root;
        try {
            root = jsonMapper.readTree(json);
        } catch (JacksonException e) {
            // 解析のエラーの文には中身の一部が含まれることがあるので、つながない
            throw new UserListException("利用する人の一覧を JSON として読めません");
        }
        if (!root.isArray()) {
            throw new UserListException("利用する人の一覧が並び(配列)ではありません");
        }
        List<UserAccount> accounts = new ArrayList<>();
        Set<String> loginNames = new HashSet<>();
        for (int i = 0; i < root.size(); i++) {
            UserAccount account = toAccount(root.get(i), i + 1);
            if (!loginNames.add(account.loginName())) {
                throw broken(i + 1, "loginName");
            }
            accounts.add(account);
        }
        return accounts;
    }

    /** 一覧の1人分を確かめて、表の行の形にする。 */
    private UserAccount toAccount(JsonNode node, int number) {
        if (!node.isObject()) {
            throw new UserListException("利用する人の一覧の " + number + " 番目が項目の組ではありません");
        }
        UserEntry entry = new UserEntry(
                text(node, "loginName", number),
                text(node, "displayName", number),
                roles(node, number),
                text(node, "email", number),
                text(node, "passwordHash", number));
        String loginName = entry.loginName();
        if (InputRules.exceeds(loginName, InputRules.LOGIN_NAME_MAX)
                || !LOGIN_NAME_CHARACTERS.matcher(loginName).matches()) {
            throw broken(number, "loginName");
        }
        String displayName = entry.displayName();
        // UserRegistrationService::isDisplayNameCharacter は、1文字ずつこのメソッドに渡す書き方
        if (InputRules.hasSurroundingSpace(displayName)
                || !displayName.codePoints().allMatch(UserRegistrationService::isDisplayNameCharacter)) {
            throw broken(number, "displayName");
        }
        String email = entry.email();
        if (InputRules.exceeds(email, InputRules.EMAIL_MAX)
                || !EMAIL_CHARACTERS.matcher(email).matches()
                || !validator.validateProperty(entry, "email").isEmpty()) {
            throw broken(number, "email");
        }
        if (!isDecidedHash(entry.passwordHash())) {
            throw broken(number, "passwordHash");
        }
        return new UserAccount(
                null,
                loginName,
                displayName,
                email,
                entry.passwordHash(),
                entry.roles().contains(Role.APPLICANT.name()),
                entry.roles().contains(Role.APPROVER.name()),
                0,
                null);
    }

    /**
     * 表示の名前に使ってよい文字なら真。半角の空白(U+0020)、全角の空白(U+3000)と、
     * Unicode の一般カテゴリーが、文字(L)、結合の印(M)、数字(N)、句読点(P)、記号(S)の文字。
     * ここに挙げない種類(制御文字、書式の文字、サロゲート、私用、割り当てなしなど)は、すべて偽。
     */
    private static boolean isDisplayNameCharacter(int codePoint) {
        if (codePoint == ' ' || codePoint == '\u3000') {
            return true;
        }
        // 「case A, B -> 値」は、どれかに当たればその値を返す switch の書き方
        return switch (Character.getType(codePoint)) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                    Character.MODIFIER_LETTER, Character.OTHER_LETTER,
                    Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK,
                    Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
                    Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION,
                    Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL,
                    Character.OTHER_SYMBOL -> true;
            default -> false;
        };
    }

    /**
     * 決めた方式の形で、ソルトと出力が決めた長さの Base64 なら真。
     * 形だけを見て通すと、ログインの照合のときに失敗するため、登録の前に長さまで確かめる。
     */
    private static boolean isDecidedHash(String hash) {
        Matcher matcher = ARGON2ID_HASH.matcher(hash);
        return matcher.matches()
                && isBase64OfLength(matcher.group(1), InputRules.HASH_SALT_BYTES)
                && isBase64OfLength(matcher.group(2), InputRules.HASH_OUTPUT_BYTES);
    }

    /** Base64 として読めて、読んだ結果が指定のバイト数なら真。 */
    private static boolean isBase64OfLength(String text, int bytes) {
        try {
            return Base64.getDecoder().decode(text).length == bytes;
        } catch (IllegalArgumentException e) {
            // 長さが半端で、Base64 として読めない
            return false;
        }
    }

    /** 文字の項目を取り出す。無い、文字でない、空、空白だけなら、起動を止める。 */
    private static String text(JsonNode node, String field, int number) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString() || InputRules.isBlank(value.stringValue())) {
            throw broken(number, field);
        }
        return value.stringValue();
    }

    /** 役割を取り出す。1つもない、知らない名前があるなら、起動を止める。 */
    private static List<String> roles(JsonNode node, int number) {
        JsonNode value = node.get("roles");
        if (value == null || !value.isArray() || value.isEmpty()) {
            throw broken(number, "roles");
        }
        List<String> names = new ArrayList<>();
        for (int i = 0; i < value.size(); i++) {
            JsonNode role = value.get(i);
            if (!role.isString() || !isRoleName(role.stringValue())) {
                throw broken(number, "roles");
            }
            names.add(role.stringValue());
        }
        return names;
    }

    /** 決めた役割の名前なら真。 */
    private static boolean isRoleName(String name) {
        return Role.APPLICANT.name().equals(name) || Role.APPROVER.name().equals(name);
    }

    /** 何番目のどの項目が崩れているかだけを持つ例外を作る(値は入れない)。 */
    private static UserListException broken(int number, String field) {
        return new UserListException("利用する人の一覧の " + number + " 番目の " + field + " が正しくありません");
    }
}
