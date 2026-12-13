package com.courserag.backend.conversation;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.course.Course;
import com.courserag.backend.course.CourseRepository;
import com.courserag.backend.feedback.AnswerFeedbackRepository;
import com.courserag.backend.feedback.FeedbackResponse;
import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagQaCommand;
import com.courserag.backend.rag.RagQaResult;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccountRepository;
import jakarta.persistence.PessimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ConversationService {
    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final CourseRepository courseRepository;
    private final UserAccountRepository userRepository;
    private final ResourceAccessService resourceAccessService;
    private final RagGateway ragGateway;
    private final AnswerFeedbackRepository feedbackRepository;
    private final ConversationQuestionTransactions questionTransactions;
    private final ConversationProperties properties;

    public ConversationService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            CourseRepository courseRepository,
            UserAccountRepository userRepository,
            ResourceAccessService resourceAccessService,
            RagGateway ragGateway,
            AnswerFeedbackRepository feedbackRepository,
            ConversationQuestionTransactions questionTransactions,
            ConversationProperties properties
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.courseRepository = courseRepository;
        this.userRepository = userRepository;
        this.resourceAccessService = resourceAccessService;
        this.ragGateway = ragGateway;
        this.feedbackRepository = feedbackRepository;
        this.questionTransactions = questionTransactions;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public List<ConversationResponse> list(UUID courseId, AuthenticatedUser user) {
        if (user.role() == Role.TEACHER) {
            resourceAccessService.requireManagedCourse(courseId, user);
        } else {
            requireStudent(user);
            requireCourse(courseId);
        }
        List<Conversation> conversations = user.role() == Role.TEACHER
                ? conversationRepository.findByCourseTeacherIdAndCourseIdOrderByLastQuestionAtDescCreatedAtDesc(
                        user.id(), courseId)
                : conversationRepository.findByStudentIdAndCourseIdOrderByLastQuestionAtDescCreatedAtDesc(
                        user.id(), courseId);
        return conversations.stream().map(ConversationResponse::from).toList();
    }

    @Transactional
    public ConversationResponse create(ConversationRequest request, AuthenticatedUser user) {
        requireStudent(user);
        Course course = requireCourse(request.courseId());
        Conversation conversation = new Conversation(
                userRepository.getReferenceById(user.id()), course, request.normalizedTitle());
        return ConversationResponse.from(conversationRepository.saveAndFlush(conversation));
    }

    @Transactional(readOnly = true)
    public List<MessageResponse> messages(UUID conversationId, AuthenticatedUser user) {
        resourceAccessService.requireConversationAccess(conversationId, user);
        List<Message> messages = messageRepository.findByConversationIdOrderBySequenceNoAsc(conversationId);
        Map<UUID, FeedbackResponse> feedbackByMessage = feedbackRepository
                .findByMessageConversationId(conversationId).stream()
                .map(FeedbackResponse::from)
                .collect(Collectors.toMap(FeedbackResponse::messageId, Function.identity()));
        return messages.stream()
                .map(message -> MessageResponse.from(message, feedbackByMessage.get(message.getId())))
                .toList();
    }

    @Transactional
    public void delete(UUID conversationId, AuthenticatedUser user) {
        Conversation conversation = lockForDelete(conversationId);
        resourceAccessService.requireConversationAccess(conversation, user);
        Instant startedAt = conversation.getQuestionStartedAt();
        if (startedAt != null && startedAt.isAfter(Instant.now().minus(properties.getQuestionTimeout()))) {
            throw ApiException.conflict("CONVERSATION_BUSY", "会话正在回答中，请稍后再试");
        }
        conversationRepository.delete(conversation);
        conversationRepository.flush();
        log.info("Conversation deleted: conversationId={}, courseId={}, userId={}",
                conversationId, conversation.getCourse().getId(), user.id());
    }

    private Conversation lockForDelete(UUID conversationId) {
        try {
            return conversationRepository.findLockedById(conversationId)
                    .orElseThrow(() -> ApiException.notFound("CONVERSATION_NOT_FOUND", "会话不存在"));
        } catch (PessimisticLockingFailureException | PessimisticLockException exception) {
            throw ApiException.conflict("CONVERSATION_BUSY", "会话正在回答中，请稍后再试");
        }
    }

    public QuestionResponse ask(UUID conversationId, QuestionRequest request, AuthenticatedUser user) {
        requireStudent(user);
        String question = request.normalizedContent();
        long startedAt = System.nanoTime();
        PendingQuestion pending = questionTransactions.prepare(conversationId, question, user);
        RagQaResult result;
        try {
            result = ragGateway.answer(new RagQaCommand(
                    pending.courseId(), question, pending.history(), pending.readyDocumentIds()));
        } catch (RuntimeException exception) {
            abandonQuietly(pending, exception);
            log.warn("Question failed before answering: conversationId={}, courseId={}, studentId={}, durationMs={}",
                    conversationId, pending.courseId(), user.id(), elapsedMillis(startedAt));
            throw exception;
        }
        QuestionResponse response;
        try {
            response = questionTransactions.complete(pending, result);
        } catch (RuntimeException exception) {
            abandonQuietly(pending, exception);
            log.error("Question answer could not be persisted: conversationId={}, courseId={}, studentId={}",
                    conversationId, pending.courseId(), user.id(), exception);
            throw exception;
        }
        log.info("Question answered: conversationId={}, courseId={}, studentId={}, refusal={}, citationCount={}, "
                        + "durationMs={}",
                conversationId, pending.courseId(), user.id(), result.refusal(), result.citations().size(),
                elapsedMillis(startedAt));
        return response;
    }

    private long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    private void abandonQuietly(PendingQuestion pending, RuntimeException original) {
        try {
            questionTransactions.abandon(pending);
        } catch (RuntimeException cleanupFailure) {
            original.addSuppressed(cleanupFailure);
            log.warn("Question cleanup failed: conversationId={}, courseId={}",
                    pending.conversationId(), pending.courseId(), cleanupFailure);
        }
    }

    private Course requireCourse(UUID courseId) {
        return courseRepository.findById(courseId)
                .orElseThrow(() -> ApiException.notFound("COURSE_NOT_FOUND", "课程不存在"));
    }

    private void requireStudent(AuthenticatedUser user) {
        if (user.role() != Role.STUDENT) {
            throw ApiException.forbidden("FORBIDDEN", "只有学生可以创建会话或提问");
        }
    }
}
