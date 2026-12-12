package com.courserag.backend.auth;

import com.courserag.backend.config.SecurityConfig;
import com.courserag.backend.common.ratelimit.RateLimitProperties;
import com.courserag.backend.common.ratelimit.RateLimiter;
import com.courserag.backend.common.web.RequestLimitProperties;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, AuthControllerTest.TeacherProbeController.class})
@Import({SecurityConfig.class, JwtService.class, JwtAuthenticationFilter.class, SecurityErrorHandler.class, AuthService.class, RateLimiter.class, AuthControllerTest.TeacherProbeController.class})
@EnableConfigurationProperties({JwtProperties.class, RateLimitProperties.class, RequestLimitProperties.class})
@TestPropertySource(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H"
})
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private UserAccountRepository userRepository;

    @Test
    void teacherCanLoginAndReceiveToken() throws Exception {
        UserAccount teacher = user("teacher", Role.TEACHER, "correct-password");
        when(userRepository.findByUsername("teacher")).thenReturn(Optional.of(teacher));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"teacher\",\"password\":\"correct-password\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(7200))
                .andExpect(jsonPath("$.user.username").value("teacher"))
                .andExpect(jsonPath("$.user.role").value("TEACHER"))
                .andExpect(jsonPath("$.user.id").value(teacher.getId().toString()))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    @Test
    void wrongPasswordReturnsGenericUnauthorizedError() throws Exception {
        UserAccount teacher = user("teacher", Role.TEACHER, "correct-password");
        when(userRepository.findByUsername("teacher")).thenReturn(Optional.of(teacher));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"teacher\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("用户名或密码错误"));
    }

    @Test
    void blankCredentialsReturnFieldValidationErrors() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.username").exists())
                .andExpect(jsonPath("$.fieldErrors.password").exists());
    }

    @Test
    void usernameWithControlCharactersIsRejectedBeforeAuthentication() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"teacher\\nInjected\",\"password\":\"secret\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.username").exists());

        verify(userRepository, never()).findByUsername(anyString());
    }

    @Test
    void passwordLongerThanSeventyTwoBytesIsRejected() throws Exception {
        String password = "密".repeat(30);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"teacher\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.password").exists());

        verify(userRepository, never()).findByUsername(anyString());
    }

    @Test
    void validTokenReturnsCurrentUser() throws Exception {
        UserAccount student = user("student", Role.STUDENT, "password");
        String token = jwtService.generateToken(student).value();
        when(userRepository.findById(student.getId())).thenReturn(Optional.of(student));

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("student"))
                .andExpect(jsonPath("$.role").value("STUDENT"));
    }

    @Test
    void missingTokenReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void malformedTokenReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void expiredTokenHasSpecificErrorCode() throws Exception {
        UserAccount student = user("student", Role.STUDENT, "password");
        String token = jwtService.generateToken(student, Duration.ofSeconds(-60)).value();

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }

    @Test
    void disabledAccountCannotUseExistingToken() throws Exception {
        UserAccount student = user("student", Role.STUDENT, "password");
        String token = jwtService.generateToken(student).value();
        student.setEnabled(false);
        when(userRepository.findById(student.getId())).thenReturn(Optional.of(student));

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void studentCannotAccessTeacherEndpoint() throws Exception {
        UserAccount student = user("student", Role.STUDENT, "password");
        String token = jwtService.generateToken(student).value();
        when(userRepository.findById(student.getId())).thenReturn(Optional.of(student));

        mockMvc.perform(get("/api/test/teacher-only").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void teacherCanAccessTeacherEndpoint() throws Exception {
        UserAccount teacher = user("teacher", Role.TEACHER, "password");
        String token = jwtService.generateToken(teacher).value();
        when(userRepository.findById(teacher.getId())).thenReturn(Optional.of(teacher));

        mockMvc.perform(get("/api/test/teacher-only").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true));
    }

    @Test
    void databaseFailureDuringAuthenticationReturnsServerError() throws Exception {
        UserAccount student = user("student", Role.STUDENT, "password");
        String token = jwtService.generateToken(student).value();
        when(userRepository.findById(student.getId()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    @Test
    void transactionFailureDuringAuthenticationReturnsServerError() throws Exception {
        UserAccount student = user("student", Role.STUDENT, "password");
        String token = jwtService.generateToken(student).value();
        when(userRepository.findById(student.getId()))
                .thenThrow(new CannotCreateTransactionException("transaction begin failed"));

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    private UserAccount user(String username, Role role, String rawPassword) {
        UserAccount user = new UserAccount(username, username + " display", passwordEncoder.encode(rawPassword), role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    @RestController
    static class TeacherProbeController {

        @GetMapping("/api/test/teacher-only")
        @PreAuthorize("hasRole('TEACHER')")
        Map<String, Boolean> teacherOnly() {
            return Map.of("allowed", true);
        }
    }
}
