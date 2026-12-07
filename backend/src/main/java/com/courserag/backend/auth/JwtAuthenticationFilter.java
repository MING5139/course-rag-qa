package com.courserag.backend.auth;

import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    public static final String AUTH_ERROR_CODE = JwtAuthenticationFilter.class.getName() + ".ERROR_CODE";
    public static final String AUTH_ERROR_MESSAGE = JwtAuthenticationFilter.class.getName() + ".ERROR_MESSAGE";

    private final JwtService jwtService;
    private final UserAccountRepository userRepository;
    private final SecurityErrorHandler securityErrorHandler;

    public JwtAuthenticationFilter(
            JwtService jwtService,
            UserAccountRepository userRepository,
            SecurityErrorHandler securityErrorHandler
    ) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.securityErrorHandler = securityErrorHandler;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            try {
                authenticate(header.substring(7), request);
            } catch (DataAccessException | TransactionException exception) {
                log.error("Authentication user lookup failed for {}", request.getRequestURI(), exception);
                SecurityContextHolder.clearContext();
                securityErrorHandler.writeInternalError(request, response);
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private void authenticate(String token, HttpServletRequest request) {
        try {
            Claims claims = jwtService.parse(token);
            UUID userId = UUID.fromString(claims.getSubject());
            UserAccount user = userRepository.findById(userId)
                    .orElseThrow(() -> new IllegalArgumentException("Unknown token subject"));
            if (!user.isEnabled()) {
                setError(request, "ACCOUNT_DISABLED", "账号已被禁用");
                return;
            }
            AuthenticatedUser principal = AuthenticatedUser.from(user);
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    principal, null, principal.getAuthorities());
            SecurityContextHolder.getContext().setAuthentication(authentication);
        } catch (ExpiredJwtException exception) {
            setError(request, "TOKEN_EXPIRED", "登录状态已过期，请重新登录");
        } catch (JwtException | IllegalArgumentException exception) {
            setError(request, "INVALID_TOKEN", "登录凭证无效，请重新登录");
        }
    }

    private void setError(HttpServletRequest request, String code, String message) {
        SecurityContextHolder.clearContext();
        request.setAttribute(AUTH_ERROR_CODE, code);
        request.setAttribute(AUTH_ERROR_MESSAGE, message);
    }
}
