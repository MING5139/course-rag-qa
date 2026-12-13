package com.courserag.backend.conversation;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.course.Course;
import com.courserag.backend.course.CourseRepository;
import com.courserag.backend.feedback.AnswerFeedback;
import com.courserag.backend.feedback.AnswerFeedbackRepository;
import com.courserag.backend.feedback.FeedbackRating;
import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagQaCommand;
import com.courserag.backend.rag.RagQaResult;
import com.courserag.backend.rag.RagServiceException;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConversationServiceTest {
    @Mock ConversationRepository conversationRepository;
    @Mock MessageRepository messageRepository;
    @Mock CourseRepository courseRepository;
    @Mock UserAccountRepository userRepository;
    @Mock ResourceAccessService resourceAccessService;
    @Mock RagGateway ragGateway;
    @Mock AnswerFeedbackRepository feedbackRepository;
    @Mock ConversationQuestionTransactions questionTransactions;
    @Mock ConversationProperties properties;
    @InjectMocks ConversationService conversationService;

    @Test
    void studentCreatesConversationBoundToCourseAndSelf() {
        UserAccount student = user(Role.STUDENT);
        Course course = course(user(Role.TEACHER));
        when(courseRepository.findById(course.getId())).thenReturn(Optional.of(course));
        when(userRepository.getReferenceById(student.getId())).thenReturn(student);
        when(conversationRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            Conversation conversation = invocation.getArgument(0);
            ReflectionTestUtils.setField(conversation, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(conversation, "createdAt", Instant.now());
            ReflectionTestUtils.setField(conversation, "updatedAt", Instant.now());
            return conversation;
        });

        ConversationResponse response = conversationService.create(
                new ConversationRequest(course.getId(), "  进程讨论  "), AuthenticatedUser.from(student));

        assertThat(response.title()).isEqualTo("进程讨论");
        assertThat(response.courseId()).isEqualTo(course.getId());
        ArgumentCaptor<Conversation> captor = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getStudent()).isSameAs(student);
    }

    @Test
    void teacherCannotCreateStudentConversation() {
        UserAccount teacher = user(Role.TEACHER);

        assertThatThrownBy(() -> conversationService.create(
                new ConversationRequest(UUID.randomUUID(), null), AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("FORBIDDEN"));
        verify(conversationRepository, never()).saveAndFlush(any());
    }

    @Test
    void questionRunsRagBetweenTwoShortTransactions() {
        UserAccount student = user(Role.STUDENT);
        Course course = course(user(Role.TEACHER));
        Conversation conversation = conversation(student, course);
        UUID readyDocumentId = UUID.randomUUID();
        PendingQuestion pending = new PendingQuestion(conversation.getId(), course.getId(), UUID.randomUUID(),
                3, List.of(), List.of(readyDocumentId), Instant.now(), "新会话", null);
        when(questionTransactions.prepare(conversation.getId(), "什么是进程？", AuthenticatedUser.from(student)))
                .thenReturn(pending);
        CitationResponse citation = new CitationResponse(
                1, UUID.randomUUID(), readyDocumentId, "chapter.pdf", "第 1 页", "真实原文");
        when(ragGateway.answer(any())).thenReturn(new RagQaResult(
                "依据回答 [1]", false, "glm-test", List.of(citation)));
        MessageResponse userMessage = message(conversation.getId(), MessageRole.USER, "什么是进程？");
        MessageResponse assistantMessage = message(conversation.getId(), MessageRole.ASSISTANT, "依据回答 [1]");
        when(questionTransactions.complete(pending, new RagQaResult(
                "依据回答 [1]", false, "glm-test", List.of(citation))))
                .thenReturn(new QuestionResponse(userMessage, assistantMessage));

        QuestionResponse response = conversationService.ask(
                conversation.getId(), new QuestionRequest("  什么是进程？  "), AuthenticatedUser.from(student));

        ArgumentCaptor<RagQaCommand> command = ArgumentCaptor.forClass(RagQaCommand.class);
        verify(ragGateway).answer(command.capture());
        assertThat(command.getValue().courseId()).isEqualTo(course.getId());
        assertThat(command.getValue().question()).isEqualTo("什么是进程？");
        assertThat(command.getValue().readyDocumentIds()).containsExactly(readyDocumentId);
        assertThat(response.assistantMessage().content()).isEqualTo("依据回答 [1]");
        InOrder order = inOrder(questionTransactions, ragGateway);
        order.verify(questionTransactions).prepare(conversation.getId(), "什么是进程？", AuthenticatedUser.from(student));
        order.verify(ragGateway).answer(any());
        order.verify(questionTransactions).complete(pending, new RagQaResult(
                "依据回答 [1]", false, "glm-test", List.of(citation)));
        verify(questionTransactions, never()).abandon(any());
    }

    @Test
    void ragFailureAbandonsThePreparedQuestion() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        PendingQuestion pending = new PendingQuestion(conversation.getId(), UUID.randomUUID(), UUID.randomUUID(),
                1, List.of(), List.of(), Instant.now(), "新会话", null);
        when(questionTransactions.prepare(conversation.getId(), "问题", AuthenticatedUser.from(student)))
                .thenReturn(pending);
        when(ragGateway.answer(any())).thenThrow(new RagServiceException("RAG 服务暂时不可用", false, true, null));

        assertThatThrownBy(() -> conversationService.ask(
                conversation.getId(), new QuestionRequest("问题"), AuthenticatedUser.from(student)))
                .isInstanceOf(RagServiceException.class);

        verify(questionTransactions).abandon(pending);
        verify(questionTransactions, never()).complete(any(), any());
    }

    @Test
    void persistenceFailureAfterAnswerAbandonsThePreparedQuestion() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        PendingQuestion pending = new PendingQuestion(conversation.getId(), UUID.randomUUID(), UUID.randomUUID(),
                1, List.of(), List.of(), Instant.now(), "新会话", null);
        when(questionTransactions.prepare(conversation.getId(), "问题", AuthenticatedUser.from(student)))
                .thenReturn(pending);
        when(ragGateway.answer(any())).thenReturn(new RagQaResult("回答", true, "glm-test", List.of()));
        when(questionTransactions.complete(pending, new RagQaResult("回答", true, "glm-test", List.of())))
                .thenThrow(new IllegalStateException("写入失败"));

        assertThatThrownBy(() -> conversationService.ask(
                conversation.getId(), new QuestionRequest("问题"), AuthenticatedUser.from(student)))
                .isInstanceOf(IllegalStateException.class);

        verify(questionTransactions).abandon(pending);
    }

    @Test
    void cleanupFailureDoesNotHideTheOriginalQuestionError() {
        UserAccount student = user(Role.STUDENT);
        Course course = course(user(Role.TEACHER));
        Conversation conversation = conversation(student, course);
        PendingQuestion pending = new PendingQuestion(conversation.getId(), course.getId(), UUID.randomUUID(),
                1, List.of(), List.of(), Instant.now(), "新会话", null);
        when(questionTransactions.prepare(conversation.getId(), "问题", AuthenticatedUser.from(student)))
                .thenReturn(pending);
        RagServiceException ragFailure = new RagServiceException("RAG 服务暂时不可用", false, true, null);
        when(ragGateway.answer(any())).thenThrow(ragFailure);
        IllegalStateException cleanupFailure = new IllegalStateException("清理失败");
        doThrow(cleanupFailure).when(questionTransactions).abandon(pending);

        assertThatThrownBy(() -> conversationService.ask(
                conversation.getId(), new QuestionRequest("问题"), AuthenticatedUser.from(student)))
                .isSameAs(ragFailure)
                .satisfies(error -> assertThat(error.getSuppressed()).contains(cleanupFailure));
    }

    @Test
    void teacherCannotAskQuestion() {
        UserAccount teacher = user(Role.TEACHER);

        assertThatThrownBy(() -> conversationService.ask(
                UUID.randomUUID(), new QuestionRequest("问题"), AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("FORBIDDEN"));
        verify(questionTransactions, never()).prepare(any(), any(), any());
    }

    @Test
    void studentDeletesOwnConversation() {
        UserAccount student = user(Role.STUDENT);
        Course course = course(user(Role.TEACHER));
        Conversation conversation = conversation(student, course);
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));

        conversationService.delete(conversation.getId(), AuthenticatedUser.from(student));

        verify(conversationRepository).delete(conversation);
        verify(conversationRepository).flush();
    }

    @Test
    void refusesToDeleteConversationWhileAQuestionIsBeingAnswered() {
        UserAccount student = user(Role.STUDENT);
        Course course = course(user(Role.TEACHER));
        Conversation conversation = conversation(student, course);
        conversation.beginQuestion(Instant.now());
        when(properties.getQuestionTimeout()).thenReturn(Duration.ofMinutes(5));
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));

        assertThatThrownBy(() -> conversationService.delete(
                conversation.getId(), AuthenticatedUser.from(student)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("CONVERSATION_BUSY"));
        verify(conversationRepository, never()).delete(any());
    }

    @Test
    void refusesToDeleteConversationWhileAQuestionIsBeingPrepared() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        when(conversationRepository.findLockedById(conversation.getId()))
                .thenThrow(new PessimisticLockingFailureException("row is locked"));

        assertThatThrownBy(() -> conversationService.delete(
                conversation.getId(), AuthenticatedUser.from(student)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("CONVERSATION_BUSY"));
        verify(conversationRepository, never()).delete(any());
    }

    @Test
    void anotherStudentCannotDeleteSomeoneElsesConversation() {
        UserAccount owner = user(Role.STUDENT);
        UserAccount other = user(Role.STUDENT);
        Conversation conversation = conversation(owner, course(user(Role.TEACHER)));
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));
        doThrow(ApiException.forbidden("RESOURCE_ACCESS_DENIED", "无权访问该会话"))
                .when(resourceAccessService).requireConversationAccess(conversation, AuthenticatedUser.from(other));

        assertThatThrownBy(() -> conversationService.delete(
                conversation.getId(), AuthenticatedUser.from(other)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RESOURCE_ACCESS_DENIED"));
        verify(conversationRepository, never()).delete(any());
    }

    @Test
    void staleQuestionMarkerDoesNotBlockDeletion() {
        UserAccount student = user(Role.STUDENT);
        Course course = course(user(Role.TEACHER));
        Conversation conversation = conversation(student, course);
        conversation.beginQuestion(Instant.now().minus(Duration.ofMinutes(30)));
        when(properties.getQuestionTimeout()).thenReturn(Duration.ofMinutes(5));
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));

        conversationService.delete(conversation.getId(), AuthenticatedUser.from(student));

        verify(conversationRepository).delete(conversation);
    }

    @Test
    void historyRestoresFeedbackForAssistantMessage() {
        UserAccount student = user(Role.STUDENT);
        Course course = course(user(Role.TEACHER));
        Conversation conversation = conversation(student, course);
        Message question = Message.user(conversation, 1, "进程是什么？");
        Message answer = Message.assistant(conversation, 2, "回答 [1]", List.of(), "glm-test", false);
        for (Message message : List.of(question, answer)) {
            ReflectionTestUtils.setField(message, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(message, "createdAt", Instant.now());
        }
        AnswerFeedback feedback = AnswerFeedback.create(answer, student, FeedbackRating.UP, null, null);
        ReflectionTestUtils.setField(feedback, "createdAt", Instant.now());
        ReflectionTestUtils.setField(feedback, "updatedAt", Instant.now());
        when(messageRepository.findByConversationIdOrderBySequenceNoAsc(conversation.getId()))
                .thenReturn(List.of(question, answer));
        when(feedbackRepository.findByMessageConversationId(conversation.getId())).thenReturn(List.of(feedback));

        List<MessageResponse> response = conversationService.messages(
                conversation.getId(), AuthenticatedUser.from(student));

        assertThat(response.get(0).feedback()).isNull();
        assertThat(response.get(1).feedback().rating()).isEqualTo(FeedbackRating.UP);
        assertThat(response.get(1).feedback().messageId()).isEqualTo(answer.getId());
    }

    private MessageResponse message(UUID conversationId, MessageRole role, String content) {
        return new MessageResponse(UUID.randomUUID(), conversationId, role, content, List.of(),
                role == MessageRole.ASSISTANT ? "glm-test" : null, false, Instant.now(), null);
    }

    private UserAccount user(Role role) {
        UserAccount user = new UserAccount(role.name().toLowerCase(), "测试用户", "hash", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    private Course course(UserAccount teacher) {
        Course course = new Course(teacher, "操作系统", "简介");
        ReflectionTestUtils.setField(course, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(course, "createdAt", Instant.now());
        ReflectionTestUtils.setField(course, "updatedAt", Instant.now());
        return course;
    }

    private Conversation conversation(UserAccount student, Course course) {
        Conversation conversation = new Conversation(student, course, "新会话");
        ReflectionTestUtils.setField(conversation, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(conversation, "createdAt", Instant.now());
        ReflectionTestUtils.setField(conversation, "updatedAt", Instant.now());
        return conversation;
    }
}
