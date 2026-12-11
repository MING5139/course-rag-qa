package com.courserag.backend;

import com.courserag.backend.auth.JwtAuthenticationFilter;
import com.courserag.backend.auth.JwtProperties;
import com.courserag.backend.auth.JwtService;
import com.courserag.backend.auth.SecurityErrorHandler;
import com.courserag.backend.common.web.RequestLimitProperties;
import com.courserag.backend.config.SecurityConfig;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(HealthController.class)
@Import({SecurityConfig.class, JwtService.class, JwtAuthenticationFilter.class, SecurityErrorHandler.class})
@EnableConfigurationProperties({JwtProperties.class, RequestLimitProperties.class})
@TestPropertySource(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H"
})
class HealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserAccountRepository userRepository;

    @Test
    void healthReturnsUpWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.service").value("course-rag-qa-backend"));
    }
}
