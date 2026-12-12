package com.courserag.backend.conversation;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.course.Course;
import com.courserag.backend.course.CourseRepository;
import com.courserag.backend.document.Document;
import com.courserag.backend.document.DocumentRepository;
import com.courserag.backend.document.DocumentStatus;
import com.courserag.backend.rag.RagQaResult;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConversationQuestionTransactionsTest {
    @Mock ConversationRepository conversationRepository;
    @Mock MessageRepository messageRepository;
    @Mock DocumentRepository documentRepository;
    @Mock CourseRepository courseRepository;

    private final ConversationProperties properties = properties();
    private ConversationQuestionTransactions transactions;

    @BeforeEach
    void setUp() {
        transactions = new ConversationQuestionTransactions(
                conversationRepository, messageRepository, documentRepository, properties);
    }

    @Test
    void preparePersistsUserMessageWithNextSequenceAndMarksConversationBusy() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        UUID readyDocumentId = UUID.randomUUID();
        Document readyDocument = mock(Document.class);
        when(readyDocument.getId()).thenReturn(readyDocumentId);
        Message previousQuestion = message(conversation, MessageRole.USER, 1, "之前的问题");
        Message previousAnswer = message(conversation, MessageRole.ASSISTANT, 2, "之前的回答");
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));
        when(messageRepository.findTop8ByConversationIdOrderBySequenceNoDesc(conversation.getId()))
                .thenReturn(List.of(previousAnswer, previousQuestion));
        when(documentRepository.findByCourseIdAndStatusOrderByCreatedAtAsc(
                conversation.getCourse().getId(), DocumentStatus.READY)).thenReturn(List.of(readyDocument));
        when(messageRepository.findMaxSequenceNo(conversation.getId())).thenReturn(2L);
        when(messageRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            Message saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(saved, "createdAt", Instant.now());
            return saved;
        });

        PendingQuestion pending = transactions.prepare(
                conversation.getId(), "什么是进程？", AuthenticatedUser.from(student));

        ArgumentCaptor<Message> saved = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(MessageRole.USER);
        assertThat(saved.getValue().getSequenceNo()).isEqualTo(3);
        assertThat(saved.getValue().getContent()).isEqualTo("什么是进程？");
        assertThat(pending.userSequenceNo()).isEqualTo(3);
        assertThat(pending.readyDocumentIds()).containsExactly(readyDocumentId);
        assertThat(pending.history()).extracting(item -> item.role() + ":" + item.content())
                .containsExactly("USER:之前的问题", "ASSISTANT:之前的回答");
        assertThat(conversation.getQuestionStartedAt()).isNotNull();
        assertThat(conversation.getTitle()).isEqualTo("什么是进程？");
        assertThat(pending.questionStartedAt()).isEqualTo(conversation.getQuestionStartedAt());
        assertThat(pending.previousTitle()).isEqualTo("新会话");
        assertThat(pending.previousLastQuestionAt()).isNull();
    }

    @Test
    void prepareRejectsQuestionWhileAnotherQuestionIsStillRunning() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        conversation.beginQuestion(Instant.now().minusSeconds(30));
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));

        assertThatThrownBy(() -> transactions.prepare(
                conversation.getId(), "并发问题", AuthenticatedUser.from(student)))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo("QUESTION_IN_PROGRESS");
                    assertThat(exception.getStatus().value()).isEqualTo(409);
                });
        verify(messageRepository, never()).saveAndFlush(any());
    }

    @Test
    void prepareTakesOverAQuestionMarkerThatTimedOut() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        conversation.beginQuestion(Instant.now().minus(properties.getQuestionTimeout()).minusSeconds(1));
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));
        when(messageRepository.findTop8ByConversationIdOrderBySequenceNoDesc(conversation.getId()))
                .thenReturn(List.of());
        when(documentRepository.findByCourseIdAndStatusOrderByCreatedAtAsc(any(), any())).thenReturn(List.of());
        when(messageRepository.findMaxSequenceNo(conversation.getId())).thenReturn(0L);
        when(messageRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            Message saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(saved, "createdAt", Instant.now());
            return saved;
        });

        PendingQuestion pending = transactions.prepare(
                conversation.getId(), "超时后的问题", AuthenticatedUser.from(student));

        assertThat(pending.userSequenceNo()).isEqualTo(1);
        assertThat(conversation.getQuestionStartedAt())
                .isAfter(Instant.now().minus(properties.getQuestionTimeout()));
    }

    @Test
    void prepareReturnsConflictWhenTheConversationRowIsLocked() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        when(conversationRepository.findLockedById(conversation.getId()))
                .thenThrow(new PessimisticLockingFailureException("row is locked"));

        assertThatThrownBy(() -> transactions.prepare(
                conversation.getId(), "并发问题", AuthenticatedUser.from(student)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("QUESTION_IN_PROGRESS"));
        verify(messageRepository, never()).saveAndFlush(any());
    }

    @Test
    void prepareRejectsAnotherStudent() {
        UserAccount owner = user(Role.STUDENT);
        UserAccount other = user(Role.STUDENT);
        Conversation conversation = conversation(owner, course(user(Role.TEACHER)));
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));

        assertThatThrownBy(() -> transactions.prepare(
                conversation.getId(), "越权问题", AuthenticatedUser.from(other)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RESOURCE_ACCESS_DENIED"));
        verify(messageRepository, never()).saveAndFlush(any());
    }

    @Test
    void historyContentIsLimitedToFourThousandUnicodeCodePoints() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        String longAnswer = "a".repeat(3999) + "😀" + "b".repeat(100);
        Message previous = message(conversation, MessageRole.ASSISTANT, 1, longAnswer);
        when(conversationRepository.findLockedById(conversation.getId())).thenReturn(Optional.of(conversation));
        when(messageRepository.findTop8ByConversationIdOrderBySequenceNoDesc(conversation.getId()))
                .thenReturn(List.of(previous));
        when(documentRepository.findByCourseIdAndStatusOrderByCreatedAtAsc(any(), any())).thenReturn(List.of());
        when(messageRepository.findMaxSequenceNo(conversation.getId())).thenReturn(1L);
        when(messageRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            Message saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(saved, "createdAt", Instant.now());
            return saved;
        });

        PendingQuestion pending = transactions.prepare(
                conversation.getId(), "后续问题", AuthenticatedUser.from(student));

        String content = pending.history().getFirst().content();
        assertThat(content.codePointCount(0, content.length())).isEqualTo(4000);
        assertThat(content).isEqualTo("a".repeat(3999) + "😀");
    }

    @Test
    void completeStoresAssistantMessageAfterTheQuestionAndClearsTheMarker() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        Instant startedAt = Instant.now();
        conversation.beginQuestion(startedAt);
        Message userMessage = message(conversation, MessageRole.USER, 5, "什么是进程？");
        PendingQuestion pending = new PendingQuestion(conversation.getId(),
                conversation.getCourse().getId(), userMessage.getId(), 5, List.of(), List.of(),
                startedAt, "新会话", null);
        when(conversationRepository.findById(conversation.getId())).thenReturn(Optional.of(conversation));
        when(messageRepository.findById(userMessage.getId())).thenReturn(Optional.of(userMessage));
        when(messageRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            Message saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(saved, "createdAt", Instant.now());
            return saved;
        });
        CitationResponse citation = new CitationResponse(
                1, UUID.randomUUID(), UUID.randomUUID(), "chapter.pdf", "第 1 页", "真实原文");

        QuestionResponse response = transactions.complete(
                pending, new RagQaResult("依据回答 [1]", false, "glm-test", List.of(citation)));

        ArgumentCaptor<Message> saved = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(MessageRole.ASSISTANT);
        assertThat(saved.getValue().getSequenceNo()).isEqualTo(6);
        assertThat(saved.getValue().getCitations()).containsExactly(citation);
        assertThat(response.userMessage().content()).isEqualTo("什么是进程？");
        assertThat(response.assistantMessage().content()).isEqualTo("依据回答 [1]");
        assertThat(conversation.getQuestionStartedAt()).isNull();
    }

    @Test
    void abandonRemovesThePreparedQuestionAndClearsTheMarker() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        Instant startedAt = Instant.now();
        conversation.beginQuestion(startedAt);
        UUID userMessageId = UUID.randomUUID();
        PendingQuestion pending = new PendingQuestion(conversation.getId(),
                conversation.getCourse().getId(), userMessageId, 1, List.of(), List.of(),
                startedAt, "新会话", null);
        when(conversationRepository.findById(conversation.getId())).thenReturn(Optional.of(conversation));

        transactions.abandon(pending);

        verify(messageRepository).deleteById(userMessageId);
        assertThat(conversation.getQuestionStartedAt()).isNull();
    }

    @Test
    void abandonRestoresTheTitleAndLastQuestionTimeRecordedDuringPrepare() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        Instant previousLastQuestionAt = Instant.now().minusSeconds(600);
        conversation.restoreQuestionRecord("之前的问题", previousLastQuestionAt);
        Instant startedAt = Instant.now();
        conversation.recordQuestion("失败的问题");
        conversation.beginQuestion(startedAt);
        PendingQuestion pending = new PendingQuestion(conversation.getId(),
                conversation.getCourse().getId(), UUID.randomUUID(), 1, List.of(), List.of(),
                startedAt, "之前的问题", previousLastQuestionAt);
        when(conversationRepository.findById(conversation.getId())).thenReturn(Optional.of(conversation));

        transactions.abandon(pending);

        assertThat(conversation.getTitle()).isEqualTo("之前的问题");
        assertThat(conversation.getLastQuestionAt()).isEqualTo(previousLastQuestionAt);
        assertThat(conversation.getQuestionStartedAt()).isNull();
    }

    @Test
    void abandonKeepsAMarkerThatANewerQuestionTookOver() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        Instant staleStartedAt = Instant.now().minusSeconds(600);
        Instant newerStartedAt = Instant.now();
        conversation.beginQuestion(newerStartedAt);
        PendingQuestion pending = new PendingQuestion(conversation.getId(),
                conversation.getCourse().getId(), UUID.randomUUID(), 1, List.of(), List.of(),
                staleStartedAt, "新会话", null);
        when(conversationRepository.findById(conversation.getId())).thenReturn(Optional.of(conversation));

        transactions.abandon(pending);

        assertThat(conversation.getQuestionStartedAt()).isEqualTo(newerStartedAt);
        assertThat(conversation.getTitle()).isEqualTo("新会话");
    }

    @Test
    void completeKeepsAMarkerThatANewerQuestionTookOver() {
        UserAccount student = user(Role.STUDENT);
        Conversation conversation = conversation(student, course(user(Role.TEACHER)));
        Instant newerStartedAt = Instant.now();
        conversation.beginQuestion(newerStartedAt);
        Message userMessage = message(conversation, MessageRole.USER, 5, "过期的问题");
        PendingQuestion pending = new PendingQuestion(conversation.getId(),
                conversation.getCourse().getId(), userMessage.getId(), 5, List.of(), List.of(),
                Instant.now().minusSeconds(600), "新会话", null);
        when(conversationRepository.findById(conversation.getId())).thenReturn(Optional.of(conversation));
        when(messageRepository.findById(userMessage.getId())).thenReturn(Optional.of(userMessage));
        when(messageRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            Message saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(saved, "createdAt", Instant.now());
            return saved;
        });

        transactions.complete(pending, new RagQaResult("回答", true, "glm-test", List.of()));

        assertThat(conversation.getQuestionStartedAt()).isEqualTo(newerStartedAt);
    }

    private static ConversationProperties properties() {
        ConversationProperties properties = new ConversationProperties();
        properties.setQuestionTimeout(Duration.ofMinutes(5));
        return properties;
    }

    private Message message(Conversation conversation, MessageRole role, long sequenceNo, String content) {
        Message message = role == MessageRole.USER
                ? Message.user(conversation, sequenceNo, content)
                : Message.assistant(conversation, sequenceNo, content, List.of(), "glm-test", false);
        ReflectionTestUtils.setField(message, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(message, "createdAt", Instant.now());
        return message;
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
