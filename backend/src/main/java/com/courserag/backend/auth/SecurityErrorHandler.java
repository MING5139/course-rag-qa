package com.courserag.backend.auth;

import com.courserag.backend.common.api.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class SecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    public SecurityErrorHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception
    ) throws IOException {
        String code = (String) request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_CODE);
        String message = (String) request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_MESSAGE);
        int status = "ACCOUNT_DISABLED".equals(code) ? 403 : 401;
        write(response, request, status,
                code == null ? "AUTHENTICATION_REQUIRED" : code,
                message == null ? "请先登录后再访问" : message);
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException exception
    ) throws IOException {
        write(response, request, 403, "FORBIDDEN", "当前账号无权执行此操作");
    }

    public void writeInternalError(HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(response, request, 500, "INTERNAL_ERROR", "服务暂时不可用，请稍后重试");
    }

    private void write(
            HttpServletResponse response,
            HttpServletRequest request,
            int status,
            String code,
            String message
    ) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiErrorResponse.of(status, code, message, request.getRequestURI()));
    }
}
