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
        if (InputRules.exceeds(loginName, InputRules.LOGIN_NAME_MAX) || InputRules.hasSurroundingSpace(loginName)) {
            throw broken(number, "loginName");
        }
        String email = entry.email();
        if (InputRules.exceeds(email, InputRules.EMAIL_MAX)
                || InputRules.hasSurroundingSpace(email)
                || email.codePoints().anyMatch(UserRegistrationService::isControlOrLineSeparator)
                || !validator.validateProperty(entry, "email").isEmpty()) {
            throw broken(number, "email");
        }
        if (!isDecidedHash(entry.passwordHash())) {
            throw broken(number, "passwordHash");
        }
        return new UserAccount(
                null,
                loginName,
                entry.displayName(),
                email,
                entry.passwordHash(),
                entry.roles().contains(Role.APPLICANT.name()),
                entry.roles().contains(Role.APPROVER.name()),
                0,
                null);
    }

    /** 改行などの制御文字か、行の区切りの文字(U+2028)、段落の区切りの文字(U+2029)なら真。 */
    private static boolean isControlOrLineSeparator(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isISOControl(codePoint)
                || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR;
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
