package com.courserag.backend.conversation;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.course.Course;
import com.courserag.backend.course.CourseRepository;
import com.courserag.backend.document.Document;
import com.courserag.backend.document.DocumentRepository;
import com.courserag.backend.document.DocumentStatus;
import com.courserag.backend.feedback.AnswerFeedbackRepository;
import com.courserag.backend.feedback.FeedbackResponse;
import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagHistoryMessage;
import com.courserag.backend.rag.RagQaCommand;
import com.courserag.backend.rag.RagQaResult;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccountRepository;
import jakarta.persistence.PessimisticLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ConversationService {
    private static final int MAX_HISTORY_CONTENT_CODE_POINTS = 4000;

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final CourseRepository courseRepository;
    private final UserAccountRepository userRepository;
    private final DocumentRepository documentRepository;
    private final ResourceAccessService resourceAccessService;
    private final RagGateway ragGateway;
    private final AnswerFeedbackRepository feedbackRepository;

    public ConversationService(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            CourseRepository courseRepository,
            UserAccountRepository userRepository,
            DocumentRepository documentRepository,
            ResourceAccessService resourceAccessService,
            RagGateway ragGateway,
            AnswerFeedbackRepository feedbackRepository
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.courseRepository = courseRepository;
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
        this.resourceAccessService = resourceAccessService;
        this.ragGateway = ragGateway;
        this.feedbackRepository = feedbackRepository;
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
        List<Message> messages = messageRepository.findByConversationIdOrderByCreatedAtAscIdAsc(conversationId);
        Map<UUID, FeedbackResponse> feedbackByMessage = feedbackRepository
                .findByMessageConversationId(conversationId).stream()
                .map(FeedbackResponse::from)
                .collect(Collectors.toMap(FeedbackResponse::messageId, Function.identity()));
        return messages.stream()
                .map(message -> MessageResponse.from(message, feedbackByMessage.get(message.getId())))
                .toList();
    }

    @Transactional
    public QuestionResponse ask(UUID conversationId, QuestionRequest request, AuthenticatedUser user) {
        requireStudent(user);
        Conversation conversation = lockConversation(conversationId);
        if (!conversation.getStudent().getId().equals(user.id())) {
            throw ApiException.forbidden("RESOURCE_ACCESS_DENIED", "不能向其他学生的会话提问");
        }

        List<Message> history = new ArrayList<>(
                messageRepository.findTop8ByConversationIdOrderByCreatedAtDescIdDesc(conversationId));
        Collections.reverse(history);
        List<RagHistoryMessage> ragHistory = history.stream()
                .map(message -> new RagHistoryMessage(
                        message.getRole().name(), historyContent(message.getContent())))
                .toList();
        List<UUID> readyDocumentIds = documentRepository
                .findByCourseIdAndStatusOrderByCreatedAtAsc(conversation.getCourse().getId(), DocumentStatus.READY)
                .stream().map(Document::getId).toList();
        String question = request.normalizedContent();
        Message userMessage = messageRepository.saveAndFlush(Message.user(conversation, question));
        conversation.recordQuestion(question);

        RagQaResult result = ragGateway.answer(new RagQaCommand(
                conversation.getCourse().getId(), question, ragHistory, readyDocumentIds));
        Message assistantMessage = messageRepository.saveAndFlush(Message.assistant(
                conversation, result.answer(), result.citations(), result.model(), result.refusal()));
        return new QuestionResponse(MessageResponse.from(userMessage), MessageResponse.from(assistantMessage));
    }

    private Conversation lockConversation(UUID conversationId) {
        try {
            return conversationRepository.findLockedById(conversationId)
                    .orElseThrow(() -> ApiException.notFound("CONVERSATION_NOT_FOUND", "会话不存在"));
        } catch (PessimisticLockingFailureException | PessimisticLockException exception) {
            throw ApiException.conflict("QUESTION_IN_PROGRESS", "上一个问题仍在回答中，请稍后再试");
        }
    }

    private String historyContent(String content) {
        int codePointCount = content.codePointCount(0, content.length());
        if (codePointCount <= MAX_HISTORY_CONTENT_CODE_POINTS) {
            return content;
        }
        return content.substring(0, content.offsetByCodePoints(0, MAX_HISTORY_CONTENT_CODE_POINTS));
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
