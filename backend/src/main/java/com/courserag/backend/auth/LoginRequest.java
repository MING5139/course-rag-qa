package com.courserag.backend.auth;

import com.courserag.backend.common.validation.Utf8BytesLength;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record LoginRequest(
        @NotBlank(message = "用户名不能为空")
        @Pattern(
                regexp = USERNAME_PATTERN,
                message = "用户名只能包含 1～50 个字母、数字、下划线、点或连字符"
        )
        String username,

        @NotBlank(message = "密码不能为空")
        @Utf8BytesLength(max = 72, message = "密码不能超过 72 字节")
        String password
) {
    public static final String USERNAME_PATTERN = "^[\\p{L}\\p{N}_.\\-]{1,50}$";

    public static boolean isValidUsername(String username) {
        return username != null && username.matches(USERNAME_PATTERN);
    }
}
