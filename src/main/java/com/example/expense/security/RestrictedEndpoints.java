/*
 * 役割: 役割で使える人を分ける入口の一覧。
 * 存在理由: 入口の許可の設定と、拒んだときの応答(E-3 か、挙げていない入口か)の見分けで、同じ一覧を使うため。
 */
package com.example.expense.security;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 役割で分ける入口。 */
final class RestrictedEndpoints {

    /** 承認と却下の入口。 */
    static final RequestMatcher DECISION = new OrRequestMatcher(
            pathPattern(HttpMethod.POST, "/api/applications/{id}/approve"),
            pathPattern(HttpMethod.POST, "/api/applications/{id}/reject"));

    /** 承認者だけが使える入口。 */
    static final RequestMatcher APPROVER_ONLY = new OrRequestMatcher(
            pathPattern(HttpMethod.GET, "/api/applications/pending"), DECISION);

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
        return APPLICANT_ONLY.matches(request) || APPROVER_ONLY.matches(request) || DETAIL.matches(request);
    }
}
