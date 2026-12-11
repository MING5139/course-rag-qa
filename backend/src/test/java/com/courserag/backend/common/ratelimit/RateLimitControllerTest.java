package com.courserag.backend.common.ratelimit;

import com.courserag.backend.auth.AuthController;
import com.courserag.backend.auth.AuthService;
import com.courserag.backend.auth.JwtAuthenticationFilter;
import com.courserag.backend.auth.JwtProperties;
import com.courserag.backend.auth.JwtService;
import com.courserag.backend.auth.SecurityErrorHandler;
import com.courserag.backend.common.web.RequestLimitProperties;
import com.courserag.backend.config.SecurityConfig;
import com.courserag.backend.conversation.ConversationController;
import com.courserag.backend.conversation.ConversationService;
import com.courserag.backend.conversation.MessageResponse;
import com.courserag.backend.conversation.MessageRole;
import com.courserag.backend.conversation.QuestionResponse;
import com.courserag.backend.feedback.FeedbackController;
import com.courserag.backend.feedback.FeedbackRating;
import com.courserag.backend.feedback.FeedbackResponse;
import com.courserag.backend.feedback.FeedbackService;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, ConversationController.class, FeedbackController.class})
@Import({SecurityConfig.class, JwtService.class, JwtAuthenticationFilter.class, SecurityErrorHandler.class,
        AuthService.class, RateLimiter.class})
@EnableConfigurationProperties({JwtProperties.class, RateLimitProperties.class, RequestLimitProperties.class})
@TestPropertySource(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H",
        "app.rate-limit.login-max-requests=1",
        "app.rate-limit.question-max-requests=1",
        "app.rate-limit.feedback-max-requests=1"
})
class RateLimitControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserAccountRepository userRepository;

    @MockitoBean
    private ConversationService conversationService;

    @MockitoBean
    private FeedbackService feedbackService;

    @Test
    void repeatedLoginFromSameAddressIsRateLimited() throws Exception {
        String body = "{\"username\":\"unknown\",\"password\":\"wrong-password\"}";

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void repeatedQuestionFromSameStudentIsRateLimited() throws Exception {
        UserAccount student = student();
        UUID conversationId = UUID.randomUUID();
        when(conversationService.ask(any(), any(), any())).thenReturn(new QuestionResponse(
                message(conversationId, MessageRole.USER, "什么是进程？"),
                message(conversationId, MessageRole.ASSISTANT, "回答 [1]")));

        mockMvc.perform(post("/api/conversations/{id}/questions", conversationId)
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"什么是进程？\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/conversations/{id}/questions", conversationId)
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"什么是线程？\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        verify(conversationService, times(1)).ask(any(), any(), any());
    }

    @Test
    void repeatedFeedbackFromSameStudentIsRateLimited() throws Exception {
        UserAccount student = student();
        UUID messageId = UUID.randomUUID();
        when(feedbackService.submit(any(), any(), any())).thenReturn(new FeedbackResponse(
                messageId, FeedbackRating.UP, null, null, Instant.now(), Instant.now()));

        mockMvc.perform(post("/api/messages/{id}/feedback", messageId)
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"UP\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/messages/{id}/feedback", messageId)
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"DOWN\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        verify(feedbackService, times(1)).submit(any(), any(), any());
    }

    private MessageResponse message(UUID conversationId, MessageRole role, String content) {
        return new MessageResponse(UUID.randomUUID(), conversationId, role, content, List.of(),
                role == MessageRole.ASSISTANT ? "glm-test" : null, false, Instant.now(), null);
    }

    private UserAccount student() {
        UserAccount user = new UserAccount("student", "测试学生", "hash", Role.STUDENT);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    private String token(UserAccount user) {
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        return "Bearer " + jwtService.generateToken(user).value();
    }
}
