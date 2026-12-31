/*
 * 役割: Spring Security が拒んだときの応答と記録(E-1、E-2、E-3、挙げていない URL)。
 * 存在理由: 画面への転送ではなく、仕様の状態コードと本文を返し、拒んだ操作を記録に残すため。
 */
package com.example.expense.security;

import com.example.expense.domain.LoginUser;
import com.example.expense.dto.ErrorResponse;
import com.example.expense.log.OperationLog;
import com.example.expense.web.ErrorResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;

/** 拒んだときの扱い。 */
@Component
public class SecurityErrorHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ErrorResponseWriter writer;

    private final OperationLog operationLog;

    /** 応答を書く部品と、操作の記録の部品を受け取る。 */
    public SecurityErrorHandlers(ErrorResponseWriter writer, OperationLog operationLog) {
        this.writer = writer;
        this.operationLog = operationLog;
    }

    /** ログインしていない人が、ログインの要る入口か、挙げていない入口に来た(E-2)。 */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException error)
            throws IOException {
        operationLog.unauthenticatedRejected(request.getMethod(), request.getRequestURI());
        writer.write(response, HttpServletResponse.SC_UNAUTHORIZED, ErrorResponse.LOGIN_REQUIRED);
    }

    /**
     * CSRF トークンがないか違う(E-1)、ログインしている人の役割が足りない(E-3)、
     * または、ログインしている人が挙げていない入口に来た(403 だけを返す)。
     */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException error)
            throws IOException {
        if (error instanceof CsrfException) {
            operationLog.forgedRequestRejected(currentUserId(), request.getMethod(), request.getRequestURI());
            writer.write(response, HttpServletResponse.SC_FORBIDDEN, ErrorResponse.FORGED_REQUEST);
        } else if (RestrictedEndpoints.isRoleRestricted(request)) {
            operationLog.roleRejected(currentUserId(), request.getMethod(), request.getRequestURI());
            writer.write(response, HttpServletResponse.SC_FORBIDDEN, ErrorResponse.ROLE_NOT_ALLOWED);
        } else {
            operationLog.forbiddenRejected(currentUserId(), request.getMethod(), request.getRequestURI());
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        }
    }

    /** ログインしている人の番号。ログインしていなければ null。 */
    private static Long currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        // instanceof の後ろの名前は、型が合ったときにその型として使える変数
        if (authentication != null && authentication.getPrincipal() instanceof LoginUser user) {
            return user.id();
        }
        return null;
    }
}
