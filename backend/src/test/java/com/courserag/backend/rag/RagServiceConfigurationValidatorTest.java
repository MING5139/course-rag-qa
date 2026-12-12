package com.courserag.backend.rag;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagServiceConfigurationValidatorTest {
    @Test
    void localProfileAllowsDocumentedDevelopmentDefault() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");

        assertThatCode(() -> validator(new RagServiceProperties(), environment).validate())
                .doesNotThrowAnyException();
    }

    @Test
    void missingProfileIsNotTreatedAsLocal() {
        MockEnvironment environment = new MockEnvironment();

        assertThatThrownBy(() -> validator(new RagServiceProperties(), environment).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RAG_INTERNAL_SERVICE_TOKEN");
    }

    @Test
    void nonLocalProfileRejectsDefaultToken() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("production");

        assertThatThrownBy(() -> validator(new RagServiceProperties(), environment).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RAG_INTERNAL_SERVICE_TOKEN");
    }

    @Test
    void nonLocalProfileAcceptsIndependentToken() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("production");
        RagServiceProperties properties = new RagServiceProperties();
        properties.setInternalServiceToken("independent-test-token");

        assertThatCode(() -> validator(properties, environment).validate()).doesNotThrowAnyException();
    }

    private RagServiceConfigurationValidator validator(
            RagServiceProperties properties,
            MockEnvironment environment
    ) {
        return new RagServiceConfigurationValidator(properties, environment);
    }
}
