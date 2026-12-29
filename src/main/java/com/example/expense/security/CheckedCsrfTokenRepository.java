/*
 * 役割: 合言葉の保存先。部品(HttpSessionCsrfTokenRepository)を包み、合言葉でない値は「ない」とする。
 * 存在理由: 部品は、ログインの状態の値の形を確かめずに合言葉として読むので、ログインした人の値と入れ替えられると
 * 例外になり、合言葉を受け取れず、ログインし直すこともできなくなるため。
 */
package com.example.expense.security;

import com.example.expense.log.OperationLog;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

/**
 * 値の形を確かめる、合言葉の保存先。
 * 遅れて読むためのメソッド(loadDeferredToken)は、約束の初めの形のままにする。その形は、このクラスの
 * loadToken を呼ぶ。中の部品に渡すと、中の部品が値を直接読み、確かめを通らなくなる。
 */
public class CheckedCsrfTokenRepository implements CsrfTokenRepository {

    /** ログインの状態の中の、合言葉の名前。部品の初めの名前と同じ。 */
    private static final String ATTRIBUTE_NAME = HttpSessionCsrfTokenRepository.class.getName() + ".CSRF_TOKEN";

    /** 合言葉を作ることと、保存することを任せる部品。 */
    private final HttpSessionCsrfTokenRepository repository = new HttpSessionCsrfTokenRepository();

    private final OperationLog operationLog;

    /** 読めなかったことを残す、操作の記録の部品を受け取る。 */
    public CheckedCsrfTokenRepository(OperationLog operationLog) {
        this.operationLog = operationLog;
        repository.setSessionAttributeName(ATTRIBUTE_NAME);
    }

    /** 新しい合言葉を作る。作り方を変えないために、中の部品に任せる。 */
    @Override
    public CsrfToken generateToken(HttpServletRequest request) {
        return repository.generateToken(request);
    }

    /** 合言葉をログインの状態に保存する(null なら消す)。読むときの確かめは要らないので、中の部品に任せる。 */
    @Override
    public void saveToken(CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
        repository.saveToken(token, request, response);
    }

    /**
     * 保存した合言葉を返す。ないときと、合言葉でない値のときは null(部品が新しい合言葉を作る)。
     * 合言葉でない値を見つけたときは、記録を残す。
     */
    @Override
    public CsrfToken loadToken(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        Object value = session.getAttribute(ATTRIBUTE_NAME);
        if (value == null) {
            return null;
        }
        if (value instanceof CsrfToken token) {
            return token;
        }
        operationLog.sessionUnreadable();
        return null;
    }
}
