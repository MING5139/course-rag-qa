package com.courserag.backend.auth;

public record AuthResponse(
        String token,
        String tokenType,
        long expiresIn,
        UserResponse user
) {
    public static AuthResponse bearer(JwtService.JwtToken token, UserResponse user) {
        return new AuthResponse(token.value(), "Bearer", token.expiresIn(), user);
    }
}
