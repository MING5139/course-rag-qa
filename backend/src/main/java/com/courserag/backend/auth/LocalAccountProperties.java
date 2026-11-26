package com.courserag.backend.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.local-accounts")
public record LocalAccountProperties(
        String teacherUsername,
        String teacherDisplayName,
        String teacherPassword,
        String studentUsername,
        String studentDisplayName,
        String studentPassword
) {
}
