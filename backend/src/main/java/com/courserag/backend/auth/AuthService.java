package com.courserag.backend.auth;

import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserAccountRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final String placeholderPasswordHash;

    public AuthService(UserAccountRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.placeholderPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String username = request.username().trim();
        Optional<UserAccount> account = userRepository.findByUsername(username);
        String passwordHash = account.map(UserAccount::getPasswordHash).orElse(placeholderPasswordHash);
        boolean passwordMatches = passwordEncoder.matches(request.password(), passwordHash);
        if (account.isEmpty() || !passwordMatches) {
            log.info("Login failed: username={}", username);
            throw invalidCredentials();
        }
        UserAccount user = account.get();
        if (!user.isEnabled()) {
            log.info("Login rejected: username={}, userId={}, reason=account_disabled", username, user.getId());
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "账号已被禁用");
        }
        log.info("Login succeeded: userId={}, username={}, role={}", user.getId(), username, user.getRole());
        return AuthResponse.bearer(jwtService.generateToken(user), UserResponse.from(user));
    }

    private ApiException invalidCredentials() {
        return ApiException.unauthorized("INVALID_CREDENTIALS", "用户名或密码错误");
    }
}
