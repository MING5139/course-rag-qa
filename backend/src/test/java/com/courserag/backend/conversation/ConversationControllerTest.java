package com.courserag.backend.conversation;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.auth.JwtAuthenticationFilter;
import com.courserag.backend.auth.JwtProperties;
import com.courserag.backend.auth.JwtService;
import com.courserag.backend.auth.SecurityErrorHandler;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ConversationController.class)
@Import({SecurityConfig.class, JwtService.class, JwtAuthenticationFilter.class, SecurityErrorHandler.class, RateLimiter.class})
@EnableConfigurationProperties({JwtProperties.class, RateLimitProperties.class, RequestLimitProperties.class})
@TestPropertySource(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H"
})
class ConversationControllerTest {
    @Autowired MockMvc mockMvc;
    @Autowired JwtService jwtService;
    @MockitoBean UserAccountRepository userRepository;
    @MockitoBean ConversationService conversationService;

    @Test
    void anonymousUserCannotListConversations() throws Exception {
        mockMvc.perform(get("/api/conversations").param("courseId", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void studentCanCreateConversationAndAskQuestion() throws Exception {
        UserAccount student = user(Role.STUDENT);
        UUID courseId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        ConversationResponse conversation = new ConversationResponse(
                conversationId, courseId, "新会话", null, Instant.now(), Instant.now());
        when(conversationService.create(any(), any())).thenReturn(conversation);
        MessageResponse userMessage = message(conversationId, MessageRole.USER, "什么是进程？", false);
        MessageResponse assistantMessage = message(conversationId, MessageRole.ASSISTANT, "回答 [1]", false);
        when(conversationService.ask(any(), any(), any())).thenReturn(new QuestionResponse(userMessage, assistantMessage));

        mockMvc.perform(post("/api/conversations").header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseId\":\"" + courseId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(conversationId.toString()));
        mockMvc.perform(post("/api/conversations/{id}/questions", conversationId)
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"什么是进程？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assistantMessage.content").value("回答 [1]"));
    }

    @Test
    void teacherCannotSubmitQuestionAndBlankQuestionIsRejected() throws Exception {
        UserAccount teacher = user(Role.TEACHER);
        UUID conversationId = UUID.randomUUID();

        mockMvc.perform(post("/api/conversations/{id}/questions", conversationId)
                        .header("Authorization", token(teacher))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"问题\"}"))
                .andExpect(status().isForbidden());
        verify(conversationService, never()).ask(any(), any(), any());

        UserAccount student = user(Role.STUDENT);
        mockMvc.perform(post("/api/conversations/{id}/questions", conversationId)
                        .header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"   \"}"))
                .andExpect(status().isUnprocessableEntity());
        verify(conversationService, never()).ask(any(), any(), any());
    }

    @Test
    void studentCanDeleteConversationAndAnonymousCannot() throws Exception {
        UserAccount student = user(Role.STUDENT);
        UUID conversationId = UUID.randomUUID();

        mockMvc.perform(delete("/api/conversations/{id}", conversationId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(delete("/api/conversations/{id}", conversationId)
                        .header("Authorization", token(student)))
                .andExpect(status().isNoContent());
        verify(conversationService).delete(conversationId, AuthenticatedUser.from(student));
    }

    private MessageResponse message(UUID conversationId, MessageRole role, String content, boolean refusal) {
        return new MessageResponse(UUID.randomUUID(), conversationId, role, content, List.of(),
                role == MessageRole.ASSISTANT ? "glm-test" : null, refusal, Instant.now(), null);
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
