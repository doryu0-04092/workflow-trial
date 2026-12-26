/*
 * 役割: 役割で使える人を分ける入口の一覧。
 * 存在理由: 入口の許可の設定と、拒んだときの応答(E-3 か、挙げていない入口か)の見分けで、同じ一覧を使うため。
 */
package com.example.expense.config;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 役割で分ける入口。 */
final class RestrictedEndpoints {

    /** 承認者の側の一覧。今は挙げていない入口と同じく拒む({番号} の許可に当たらないようにする)。 */
    static final RequestMatcher PENDING = pathPattern(HttpMethod.GET, "/api/applications/pending");

    /** 申請者だけが使える入口。 */
    static final RequestMatcher APPLICANT_ONLY = new OrRequestMatcher(
            pathPattern(HttpMethod.POST, "/api/applications"),
            pathPattern(HttpMethod.GET, "/api/applications/mine"));

    /** 申請者と承認者が使える入口(詳細)。 */
    static final RequestMatcher DETAIL = pathPattern(HttpMethod.GET, "/api/applications/{id}");

    /** 値だけのクラスなので、外から作らせない。 */
    private RestrictedEndpoints() {
    }

    /** 役割で分ける入口への要求なら真。 */
    static boolean isRoleRestricted(HttpServletRequest request) {
        return !PENDING.matches(request) && (APPLICANT_ONLY.matches(request) || DETAIL.matches(request));
    }
}
