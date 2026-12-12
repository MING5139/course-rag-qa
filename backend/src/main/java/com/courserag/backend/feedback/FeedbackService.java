package com.courserag.backend.feedback;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.conversation.Message;
import com.courserag.backend.conversation.MessageRepository;
import com.courserag.backend.conversation.MessageRole;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccountRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class FeedbackService {
    private final AnswerFeedbackRepository feedbackRepository;
    private final MessageRepository messageRepository;
    private final UserAccountRepository userRepository;
    private final ResourceAccessService resourceAccessService;

    public FeedbackService(AnswerFeedbackRepository feedbackRepository,
                           MessageRepository messageRepository,
                           UserAccountRepository userRepository,
                           ResourceAccessService resourceAccessService) {
        this.feedbackRepository = feedbackRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.resourceAccessService = resourceAccessService;
    }

    @Transactional
    public FeedbackResponse submit(UUID messageId, FeedbackRequest request, AuthenticatedUser user) {
        if (user.role() != Role.STUDENT) {
            throw ApiException.forbidden("FORBIDDEN", "只有学生可以评价答案");
        }
        if (request.rating() == null
                || (request.rating() == FeedbackRating.UP && request.reason() != null)
                || (request.rating() == FeedbackRating.DOWN && request.reason() == null)) {
            throw ApiException.unprocessable("INVALID_FEEDBACK", "无用评价必须选择原因，有用评价不能填写原因");
        }
        Message message = messageRepository.findById(messageId)
                .orElseThrow(() -> ApiException.notFound("MESSAGE_NOT_FOUND", "消息不存在"));
        if (message.getRole() != MessageRole.ASSISTANT) {
            throw ApiException.unprocessable("FEEDBACK_NOT_ALLOWED", "只能评价课程助手的回答");
        }
        if (!message.getConversation().getStudent().getId().equals(user.id())) {
            throw ApiException.forbidden("RESOURCE_ACCESS_DENIED", "不能评价其他学生会话中的回答");
        }

        AnswerFeedback feedback = feedbackRepository.findByMessageId(messageId)
                .orElseGet(() -> AnswerFeedback.create(
                        message, userRepository.getReferenceById(user.id()),
                        request.rating(), request.reason(), request.normalizedComment()));
        feedback.update(request.rating(), request.reason(), request.normalizedComment());
        return FeedbackResponse.from(feedbackRepository.saveAndFlush(feedback));
    }

    @Transactional(readOnly = true)
    public PageResponse<FeedbackRecordResponse> listForTeacher(
            UUID courseId, FeedbackRating rating, int page, int size, AuthenticatedUser user) {
        if (user.role() != Role.TEACHER) {
            throw ApiException.forbidden("FORBIDDEN", "只有教师可以查看反馈记录");
        }
        if (courseId != null) {
            resourceAccessService.requireManagedCourse(courseId, user);
        }
        if (page < 0 || size < 1 || size > 100) {
            throw ApiException.badRequest("MALFORMED_REQUEST", "分页参数必须在允许范围内");
        }
        Page<AnswerFeedback> result = feedbackRepository.searchForTeacher(
                user.id(), courseId, rating, PageRequest.of(page, size));
        Map<UUID, String> questions = new HashMap<>();
        if (!result.getContent().isEmpty()) {
            messageRepository.findPrecedingUserQuestions(
                            result.getContent().stream().map(feedback -> feedback.getMessage().getId()).toList())
                    .forEach(projection -> {
                        if (projection.getQuestion() != null) {
                            questions.put(projection.getMessageId(), projection.getQuestion());
                        }
                    });
        }
        return new PageResponse<>(
                result.getContent().stream()
                        .map(feedback -> FeedbackRecordResponse.from(
                                feedback, questions.get(feedback.getMessage().getId())))
                        .toList(),
                page, size, result.getTotalElements(), result.getTotalPages());
    }
}
