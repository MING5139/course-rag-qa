package com.courserag.backend.rag;

import jakarta.annotation.PostConstruct;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
public class RagServiceConfigurationValidator {
    private static final String DEFAULT_TOKEN = "local-rag-internal-token-change-me";

    private final RagServiceProperties properties;
    private final Environment environment;

    public RagServiceConfigurationValidator(RagServiceProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @PostConstruct
    void validate() {
        boolean localProfile = environment.getActiveProfiles().length == 0
                || environment.acceptsProfiles(Profiles.of("local", "test"));
        String token = properties.getInternalServiceToken();
        if (!localProfile && (token == null || token.isBlank() || DEFAULT_TOKEN.equals(token))) {
            throw new IllegalStateException("非 local/test 环境必须设置独立且非默认的 RAG_INTERNAL_SERVICE_TOKEN");
        }
    }
}
