package com.courserag.backend.auth;

import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;

import java.util.UUID;

public record UserResponse(
        UUID id,
        String username,
        String displayName,
        Role role
) {
    public static UserResponse from(UserAccount user) {
        return new UserResponse(user.getId(), user.getUsername(), user.getDisplayName(), user.getRole());
    }

    public static UserResponse from(AuthenticatedUser user) {
        return new UserResponse(user.id(), user.username(), user.displayName(), user.role());
    }
}
