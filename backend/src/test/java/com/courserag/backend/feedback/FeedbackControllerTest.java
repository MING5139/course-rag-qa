package com.courserag.backend.feedback;

import com.courserag.backend.auth.JwtAuthenticationFilter;
import com.courserag.backend.auth.JwtProperties;
import com.courserag.backend.auth.JwtService;
import com.courserag.backend.auth.SecurityErrorHandler;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.common.ratelimit.RateLimitProperties;
import com.courserag.backend.common.ratelimit.RateLimiter;
import com.courserag.backend.common.web.RequestLimitProperties;
import com.courserag.backend.config.SecurityConfig;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = FeedbackController.class)
@Import({SecurityConfig.class, JwtService.class, JwtAuthenticationFilter.class, SecurityErrorHandler.class, RateLimiter.class})
@EnableConfigurationProperties({JwtProperties.class, RateLimitProperties.class, RequestLimitProperties.class})
@TestPropertySource(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H"
})
class FeedbackControllerTest {
    @Autowired MockMvc mockMvc;
    @Autowired JwtService jwtService;
    @MockitoBean UserAccountRepository userRepository;
    @MockitoBean FeedbackService feedbackService;

    @Test
    void studentCanSubmitFeedbackAndReadItInResponse() throws Exception {
        UserAccount student = user(Role.STUDENT);
        UUID messageId = UUID.randomUUID();
        when(feedbackService.submit(any(), any(), any())).thenReturn(new FeedbackResponse(
                messageId, FeedbackRating.DOWN, FeedbackReason.OTHER, "说明", Instant.now(), Instant.now()));

        mockMvc.perform(post("/api/messages/{id}/feedback", messageId)
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"DOWN\",\"reason\":\"OTHER\",\"comment\":\"说明\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value(messageId.toString()))
                .andExpect(jsonPath("$.reason").value("OTHER"));
    }

    @Test
    void teacherCannotSubmitAndStudentCannotListTeacherFeedback() throws Exception {
        UserAccount teacher = user(Role.TEACHER);
        mockMvc.perform(post("/api/messages/{id}/feedback", UUID.randomUUID())
                        .header("Authorization", token(teacher))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"UP\"}"))
                .andExpect(status().isForbidden());

        UserAccount student = user(Role.STUDENT);
        mockMvc.perform(get("/api/feedback").header("Authorization", token(student)))
                .andExpect(status().isForbidden());
        verify(feedbackService, never()).submit(any(), any(), any());
        verify(feedbackService, never()).listForTeacher(any(), any(), any(Integer.class), any(Integer.class), any());
    }

    @Test
    void teacherCanListFeedbackAndInvalidRequestIsRejected() throws Exception {
        UserAccount teacher = user(Role.TEACHER);
        when(feedbackService.listForTeacher(any(), any(), any(Integer.class), any(Integer.class), any()))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));
        mockMvc.perform(get("/api/feedback").header("Authorization", token(teacher)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());

        UserAccount student = user(Role.STUDENT);
        mockMvc.perform(post("/api/messages/{id}/feedback", UUID.randomUUID())
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"DOWN\",\"reason\":\"OTHER\",\"comment\":\""
                                + "a".repeat(1001) + "\"}"))
                .andExpect(status().isUnprocessableEntity());
    }

    private UserAccount user(Role role) {
        UserAccount user = new UserAccount(role.name().toLowerCase(), "测试用户", "hash", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    private String token(UserAccount user) {
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        return "Bearer " + jwtService.generateToken(user).value();
    }
}
