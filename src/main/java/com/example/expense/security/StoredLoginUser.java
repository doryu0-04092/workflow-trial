/*
 * 役割: ログインの状態に保存する「ログインした人」の形。
 * 存在理由: データベースから読んだ値が、決めた項目と範囲のときだけ、ログインした人の情報を組み立てるため。
 */
package com.example.expense.security;

import com.example.expense.domain.InputRules;
import com.example.expense.domain.LoginUser;
import com.example.expense.domain.Role;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * ログインした人の保存の形。パスワードもそのハッシュも、入れる項目がない。
 *
 * @param id 利用する人の番号(1以上)
 * @param loginName ログインの名前(空でなく、100文字まで。U+0000 を含まない)
 * @param displayName 表示の名前(空でなく、U+0000 を含まない。登録に長さの上限がないので、長さでは断らない)
 * @param roles 役割(1つ以上で、重なりがない)
 */
record StoredLoginUser(long id, String loginName, String displayName, List<Role> roles) {

    /** 種類の印。 */
    static final String KIND_VALUE = "loginUser";

    private static final Set<String> ITEMS = Set.of(StoredValues.KIND, "id", "loginName", "displayName", "roles");

    /**
     * ログインの状態に入れようとしている値から作る。ログインのとき(AuthController.startSession)に作る形と
     * 違えば空。違う形を保存すると、読み戻したときに、気づかずに別の中身になるためである。
     */
    static Optional<StoredLoginUser> from(SecurityContext context) {
        if (context.getAuthentication() instanceof UsernamePasswordAuthenticationToken authentication
                && authentication.isAuthenticated()
                && authentication.getCredentials() == null
                && authentication.getDetails() == null
                && authentication.getPrincipal() instanceof LoginUser user
                && names(authentication.getAuthorities()).equals(names(authorities(user.roles())))) {
            return Optional.of(new StoredLoginUser(user.id(), user.loginName(), user.displayName(), user.roles()));
        }
        return Optional.empty();
    }

    /** 読んだ JSON が、決めた項目、型、範囲のとおりのときだけ作る。 */
    static Optional<StoredLoginUser> read(JsonNode node) {
        if (!StoredValues.hasExactly(node, ITEMS)) {
            return Optional.empty();
        }
        JsonNode id = node.get("id");
        // 小数や、文字で書いた数は、番号に読み替えない
        if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() < 1) {
            return Optional.empty();
        }
        Optional<String> loginName = text(node.get("loginName"))
                .filter(name -> !InputRules.exceeds(name, InputRules.LOGIN_NAME_MAX));
        Optional<String> displayName = text(node.get("displayName"));
        Optional<List<Role>> roles = roles(node.get("roles"));
        if (loginName.isEmpty() || displayName.isEmpty() || roles.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new StoredLoginUser(id.longValue(), loginName.get(), displayName.get(), roles.get()));
    }

    /**
     * 空でなく、文字として壊れておらず、U+0000 を含まない文字だけを返す。U+0000 は PostgreSQL の文字の列に
     * 入れられず、ログインの名前を PRINCIPAL_NAME の列に書く保存が失敗するためである。
     */
    private static Optional<String> text(JsonNode node) {
        return StoredValues.text(node).filter(value -> !value.isEmpty()
                && !InputRules.hasUnpairedSurrogate(value)
                // '\0' は U+0000 の書き方
                && value.indexOf('\0') < 0);
    }

    /** 役割の並び。Role にある名前だけで、空と重なりは認めない。 */
    private static Optional<List<Role>> roles(JsonNode node) {
        if (!node.isArray() || node.isEmpty()) {
            return Optional.empty();
        }
        List<Role> roles = new ArrayList<>();
        for (JsonNode element : node) {
            Optional<Role> role = StoredValues.text(element).flatMap(name -> Arrays.stream(Role.values())
                    .filter(candidate -> candidate.name().equals(name))
                    .findFirst());
            if (role.isEmpty()) {
                return Optional.empty();
            }
            roles.add(role.get());
        }
        return new HashSet<>(roles).size() == roles.size() ? Optional.of(List.copyOf(roles)) : Optional.empty();
    }

    /** 渡された空の組に、保存する項目を書いて返す。 */
    ObjectNode write(ObjectNode node) {
        node.put(StoredValues.KIND, KIND_VALUE)
                .put("id", id)
                .put("loginName", loginName)
                .put("displayName", displayName);
        ArrayNode array = node.putArray("roles");
        roles.forEach(role -> array.add(role.name()));
        return node;
    }

    /** ログインのとき(AuthController.startSession)と同じ形の、認証の情報を組み立てる。 */
    SecurityContext toSecurityContext() {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginUser(id, loginName, displayName, roles), null, authorities(roles)));
        return context;
    }

    /** 役割の名前に ROLE_ を付けた、権限の並び。 */
    private static List<SimpleGrantedAuthority> authorities(List<Role> roles) {
        return roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role.name())).toList();
    }

    /** 権限の名前の並び。 */
    private static List<String> names(Collection<? extends GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority).toList();
    }
}
