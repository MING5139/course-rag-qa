package com.courserag.backend.auth;

import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public record AuthenticatedUser(
        UUID id,
        String username,
        String displayName,
        Role role,
        boolean enabled
) implements UserDetails {

    public static AuthenticatedUser from(UserAccount user) {
        return new AuthenticatedUser(user.getId(), user.getUsername(), user.getDisplayName(), user.getRole(), user.isEnabled());
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return null;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
