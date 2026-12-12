package com.courserag.backend.feedback;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.conversation.Conversation;
import com.courserag.backend.conversation.Message;
import com.courserag.backend.conversation.MessageQuestionProjection;
import com.courserag.backend.conversation.MessageRepository;
import com.courserag.backend.conversation.MessageRole;
import com.courserag.backend.course.Course;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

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
class FeedbackServiceTest {
    @Mock AnswerFeedbackRepository feedbackRepository;
    @Mock MessageRepository messageRepository;
    @Mock UserAccountRepository userRepository;
    @Mock ResourceAccessService resourceAccessService;
    @InjectMocks FeedbackService feedbackService;

    @Test
    void studentCreatesUpFeedbackForOwnAssistantMessage() {
        Fixture fixture = fixture(MessageRole.ASSISTANT);
        when(messageRepository.findById(fixture.message.getId())).thenReturn(Optional.of(fixture.message));
        when(feedbackRepository.findByMessageId(fixture.message.getId())).thenReturn(Optional.empty());
        when(userRepository.getReferenceById(fixture.student.getId())).thenReturn(fixture.student);
        when(feedbackRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            AnswerFeedback feedback = invocation.getArgument(0);
            ReflectionTestUtils.setField(feedback, "createdAt", Instant.now());
            ReflectionTestUtils.setField(feedback, "updatedAt", Instant.now());
            return feedback;
        });

        FeedbackResponse response = feedbackService.submit(
                fixture.message.getId(), new FeedbackRequest(FeedbackRating.UP, null, null),
                AuthenticatedUser.from(fixture.student));

        assertThat(response.messageId()).isEqualTo(fixture.message.getId());
        assertThat(response.rating()).isEqualTo(FeedbackRating.UP);
        assertThat(response.reason()).isNull();
    }

    @Test
    void submittingAgainUpdatesSameMessageToDownWithReasonAndComment() {
        Fixture fixture = fixture(MessageRole.ASSISTANT);
        AnswerFeedback existing = AnswerFeedback.create(
                fixture.message, fixture.student, FeedbackRating.UP, null, null);
        when(messageRepository.findById(fixture.message.getId())).thenReturn(Optional.of(fixture.message));
        when(feedbackRepository.findByMessageId(fixture.message.getId())).thenReturn(Optional.of(existing));
        when(feedbackRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            AnswerFeedback feedback = invocation.getArgument(0);
            ReflectionTestUtils.setField(feedback, "updatedAt", Instant.now());
            return feedback;
        });

        FeedbackResponse response = feedbackService.submit(
                fixture.message.getId(),
                new FeedbackRequest(FeedbackRating.DOWN, FeedbackReason.CITATION_MISMATCH, "  引用不对应  "),
                AuthenticatedUser.from(fixture.student));

        assertThat(response.rating()).isEqualTo(FeedbackRating.DOWN);
        assertThat(response.reason()).isEqualTo(FeedbackReason.CITATION_MISMATCH);
        assertThat(response.comment()).isEqualTo("引用不对应");
        verify(feedbackRepository).saveAndFlush(existing);
    }

    @Test
    void invalidRatingReasonCombinationsAreRejectedBeforeLookup() {
        UUID messageId = UUID.randomUUID();
        UserAccount student = user(Role.STUDENT);

        for (FeedbackRequest request : List.of(
                new FeedbackRequest(FeedbackRating.UP, FeedbackReason.OTHER, null),
                new FeedbackRequest(FeedbackRating.DOWN, null, null),
                new FeedbackRequest(null, null, null))) {
            assertThatThrownBy(() -> feedbackService.submit(messageId, request, AuthenticatedUser.from(student)))
                    .isInstanceOfSatisfying(ApiException.class, exception ->
                            assertThat(exception.getCode()).isEqualTo("INVALID_FEEDBACK"));
        }
        verify(messageRepository, never()).findById(any());
    }

    @Test
    void studentCannotFeedbackAnotherStudentsMessageOrUserMessage() {
        Fixture fixture = fixture(MessageRole.ASSISTANT);
        UserAccount other = user(Role.STUDENT);
        when(messageRepository.findById(fixture.message.getId())).thenReturn(Optional.of(fixture.message));

        assertThatThrownBy(() -> feedbackService.submit(
                fixture.message.getId(), new FeedbackRequest(FeedbackRating.UP, null, null),
                AuthenticatedUser.from(other)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("RESOURCE_ACCESS_DENIED"));

        Message userMessage = Message.user(fixture.message.getConversation(), 1, "用户问题");
        ReflectionTestUtils.setField(userMessage, "id", UUID.randomUUID());
        when(messageRepository.findById(userMessage.getId())).thenReturn(Optional.of(userMessage));
        assertThatThrownBy(() -> feedbackService.submit(
                userMessage.getId(), new FeedbackRequest(FeedbackRating.UP, null, null),
                AuthenticatedUser.from(fixture.student)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("FEEDBACK_NOT_ALLOWED"));
    }

    @Test
    void teacherFeedbackPageIsScopedToManagedCourseAndFilters() {
        Fixture fixture = fixture(MessageRole.ASSISTANT);
        AnswerFeedback feedback = AnswerFeedback.create(
                fixture.message, fixture.student, FeedbackRating.DOWN, FeedbackReason.INACCURATE, "需补充");
        ReflectionTestUtils.setField(feedback, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(feedback, "createdAt", Instant.now());
        ReflectionTestUtils.setField(feedback, "updatedAt", Instant.now());
        when(feedbackRepository.searchForTeacher(any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(feedback), PageRequest.of(0, 20), 1));
        MessageQuestionProjection question = mock(MessageQuestionProjection.class);
        when(question.getMessageId()).thenReturn(fixture.message.getId());
        when(question.getQuestion()).thenReturn("什么是进程？");
        when(messageRepository.findPrecedingUserQuestions(List.of(fixture.message.getId())))
                .thenReturn(List.of(question));

        PageResponse<FeedbackRecordResponse> response = feedbackService.listForTeacher(
                fixture.course.getId(), FeedbackRating.DOWN, 0, 20, AuthenticatedUser.from(fixture.teacher));

        verify(resourceAccessService).requireManagedCourse(
                fixture.course.getId(), AuthenticatedUser.from(fixture.teacher));
        verify(feedbackRepository).searchForTeacher(
                fixture.teacher.getId(), fixture.course.getId(), FeedbackRating.DOWN, PageRequest.of(0, 20));
        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.courseName()).isEqualTo("操作系统");
            assertThat(item.conversationTitle()).isEqualTo("新会话");
            assertThat(item.question()).isEqualTo("什么是进程？");
            assertThat(item.answer()).isEqualTo("助手回答");
            assertThat(item.studentName()).isEqualTo(fixture.student.getDisplayName());
        });
    }

    @Test
    void teacherFeedbackPageKeepsNullQuestionWhenNoPrecedingQuestionExists() {
        Fixture fixture = fixture(MessageRole.ASSISTANT);
        AnswerFeedback feedback = AnswerFeedback.create(
                fixture.message, fixture.student, FeedbackRating.DOWN, FeedbackReason.INACCURATE, null);
        ReflectionTestUtils.setField(feedback, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(feedback, "createdAt", Instant.now());
        ReflectionTestUtils.setField(feedback, "updatedAt", Instant.now());
        when(feedbackRepository.searchForTeacher(any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(feedback), PageRequest.of(0, 20), 1));
        MessageQuestionProjection question = mock(MessageQuestionProjection.class);
        when(question.getQuestion()).thenReturn(null);
        when(messageRepository.findPrecedingUserQuestions(List.of(fixture.message.getId())))
                .thenReturn(List.of(question));

        PageResponse<FeedbackRecordResponse> response = feedbackService.listForTeacher(
                null, null, 0, 20, AuthenticatedUser.from(fixture.teacher));

        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.question()).isNull();
            assertThat(item.conversationTitle()).isEqualTo("新会话");
        });
    }

    @Test
    void rejectsPaginationOutsideTheAllowedRangeWithMalformedRequest() {
        UserAccount teacher = user(Role.TEACHER);

        assertThatThrownBy(() -> feedbackService.listForTeacher(
                null, null, -1, 20, AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("MALFORMED_REQUEST"));
        assertThatThrownBy(() -> feedbackService.listForTeacher(
                null, null, 0, 101, AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("MALFORMED_REQUEST"));
        verify(feedbackRepository, never()).searchForTeacher(any(), any(), any(), any());
    }

    private Fixture fixture(MessageRole role) {
        UserAccount teacher = user(Role.TEACHER);
        UserAccount student = user(Role.STUDENT);
        Course course = new Course(teacher, "操作系统", "简介");
        ReflectionTestUtils.setField(course, "id", UUID.randomUUID());
        Conversation conversation = new Conversation(student, course, "新会话");
        ReflectionTestUtils.setField(conversation, "id", UUID.randomUUID());
        Message message = role == MessageRole.ASSISTANT
                ? Message.assistant(conversation, 2, "助手回答", List.of(), "glm-test", false)
                : Message.user(conversation, 1, "用户问题");
        ReflectionTestUtils.setField(message, "id", UUID.randomUUID());
        return new Fixture(teacher, student, course, message);
    }

    private UserAccount user(Role role) {
        UserAccount user = new UserAccount(role.name().toLowerCase(), "测试用户", "hash", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    private record Fixture(UserAccount teacher, UserAccount student, Course course, Message message) {
    }
}
