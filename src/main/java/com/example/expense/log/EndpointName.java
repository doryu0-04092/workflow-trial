/*
 * 役割: 要求の方法とパスから、記録に書く入口の名前と、申請の番号を取り出す。
 * 存在理由: URL の読み取りを操作の記録を書く部品から分け、送った人が打った文字を記録に出さない決まりを1か所で守るため。
 */
package com.example.expense.log;

import com.example.expense.domain.InputRules;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 記録に書く入口。
 *
 * @param name 入口の名前(決めた言葉だけ)
 * @param applicationId URL の申請の番号(詳細、承認、却下の番号が数として読めるときだけ。それ以外は null)
 */
record EndpointName(String name, Long applicationId) {

    /** 記録に名前を出してよい入口。ほかの URL は、送った人が決める文字なので出さない。 */
    private static final Set<String> KNOWN_ENDPOINTS = Set.of(
            "POST /api/login", "POST /api/logout", "GET /api/me", "GET /api/csrf-token",
            "POST /api/applications", "GET /api/applications/mine", "GET /api/applications/pending");

    /** 申請の詳細の入口の、記録での名前。送られた番号の文字は入れない。 */
    static final String DETAIL = "GET /api/applications/{番号}";

    /** 申請の詳細の URL の、番号の前の部分。 */
    private static final String DETAIL_PREFIX = "/api/applications/";

    /** 承認と却下の URL。かっこの部分が、順に番号と操作。[^/] は / 以外の文字(改行も含む)。 */
    private static final Pattern DECISION_PATH = Pattern.compile("/api/applications/([^/]+)/(approve|reject)");

    /** 要求の方法とパスを読む。 */
    static EndpointName of(String method, String path) {
        return new EndpointName(name(method, path), numberInPath(method, path));
    }

    /** 記録に書く入口の名前を作る。決めた入口でなければ、送った人の打った文字を出さない言い方にする。 */
    private static String name(String method, String path) {
        String endpoint = method + " " + path;
        if (KNOWN_ENDPOINTS.contains(endpoint)) {
            return endpoint;
        }
        Matcher decision = decisionPath(method, path);
        if (decision != null) {
            return "POST /api/applications/{番号}/" + decision.group(2);
        }
        return isDetail(method, path) ? DETAIL : "挙げていない URL";
    }

    /** 承認か却下の入口への要求なら、番号と操作を取り出したもの。それ以外は null。 */
    private static Matcher decisionPath(String method, String path) {
        Matcher matcher = DECISION_PATH.matcher(path);
        return "POST".equals(method) && matcher.matches() ? matcher : null;
    }

    /** 申請の詳細の入口への要求なら真。承認者の側の一覧(pending)は、詳細ではない。 */
    private static boolean isDetail(String method, String path) {
        if (!"GET".equals(method) || !path.startsWith(DETAIL_PREFIX)) {
            return false;
        }
        String rest = path.substring(DETAIL_PREFIX.length());
        // indexOf が負なら、後ろに / の区切りがない
        return !rest.isEmpty() && rest.indexOf('/') < 0 && !"pending".equals(rest);
    }

    /** 詳細、承認、却下の URL の番号が数として読めるときは、その番号。それ以外は null。 */
    private static Long numberInPath(String method, String path) {
        Matcher decision = decisionPath(method, path);
        if (decision != null) {
            return InputRules.applicationNumber(decision.group(1));
        }
        return isDetail(method, path)
                ? InputRules.applicationNumber(path.substring(DETAIL_PREFIX.length()))
                : null;
    }
}
