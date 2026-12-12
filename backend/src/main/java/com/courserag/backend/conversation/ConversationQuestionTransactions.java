package com.courserag.backend.conversation;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.document.Document;
import com.courserag.backend.document.DocumentRepository;
import com.courserag.backend.document.DocumentStatus;
import com.courserag.backend.rag.RagHistoryMessage;
import com.courserag.backend.rag.RagQaResult;
import jakarta.persistence.PessimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
public class ConversationQuestionTransactions {
    private static final Logger log = LoggerFactory.getLogger(ConversationQuestionTransactions.class);
    private static final int MAX_HISTORY_CONTENT_CODE_POINTS = 4000;

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final DocumentRepository documentRepository;
    private final ConversationProperties properties;

    public ConversationQuestionTransactions(
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            DocumentRepository documentRepository,
            ConversationProperties properties
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.documentRepository = documentRepository;
        this.properties = properties;
    }

    @Transactional
    public PendingQuestion prepare(UUID conversationId, String question, AuthenticatedUser user) {
        Conversation conversation = lockConversation(conversationId);
        if (!conversation.getStudent().getId().equals(user.id())) {
            throw ApiException.forbidden("RESOURCE_ACCESS_DENIED", "不能向其他学生的会话提问");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant startedAt = conversation.getQuestionStartedAt();
        if (startedAt != null && startedAt.isAfter(now.minus(properties.getQuestionTimeout()))) {
            throw ApiException.conflict("QUESTION_IN_PROGRESS", "上一个问题仍在回答中，请稍后再试");
        }

        List<Message> history = new ArrayList<>(
                messageRepository.findTop8ByConversationIdOrderBySequenceNoDesc(conversationId));
        Collections.reverse(history);
        List<RagHistoryMessage> ragHistory = history.stream()
                .map(message -> new RagHistoryMessage(
                        message.getRole().name(), historyContent(message.getContent())))
                .toList();
        List<UUID> readyDocumentIds = documentRepository
                .findByCourseIdAndStatusOrderByCreatedAtAsc(conversation.getCourse().getId(), DocumentStatus.READY)
                .stream().map(Document::getId).toList();

        long userSequenceNo = messageRepository.findMaxSequenceNo(conversationId) + 1;
        Message userMessage = messageRepository.saveAndFlush(
                Message.user(conversation, userSequenceNo, question));
        String previousTitle = conversation.getTitle();
        Instant previousLastQuestionAt = conversation.getLastQuestionAt();
        conversation.recordQuestion(question);
        conversation.beginQuestion(now);
        return new PendingQuestion(conversationId, conversation.getCourse().getId(), userMessage.getId(),
                userSequenceNo, ragHistory, readyDocumentIds, now, previousTitle, previousLastQuestionAt);
    }

    @Transactional
    public QuestionResponse complete(PendingQuestion pending, RagQaResult result) {
        Conversation conversation = requireConversation(pending.conversationId());
        Message userMessage = messageRepository.findById(pending.userMessageId())
                .orElseThrow(() -> ApiException.notFound("MESSAGE_NOT_FOUND", "消息不存在"));
        Message assistantMessage = messageRepository.saveAndFlush(Message.assistant(
                conversation, pending.userSequenceNo() + 1, result.answer(), result.citations(),
                result.model(), result.refusal()));
        if (!conversation.endQuestion(pending.questionStartedAt())) {
            log.warn("Question marker was taken over by a newer question: conversationId={}", pending.conversationId());
        }
        return new QuestionResponse(MessageResponse.from(userMessage), MessageResponse.from(assistantMessage));
    }

    @Transactional
    public void abandon(PendingQuestion pending) {
        conversationRepository.findById(pending.conversationId()).ifPresent(conversation -> {
            if (conversation.endQuestion(pending.questionStartedAt())) {
                conversation.restoreQuestionRecord(pending.previousTitle(), pending.previousLastQuestionAt());
            }
        });
        messageRepository.deleteById(pending.userMessageId());
    }

    private Conversation lockConversation(UUID conversationId) {
        try {
            return conversationRepository.findLockedById(conversationId)
                    .orElseThrow(() -> ApiException.notFound("CONVERSATION_NOT_FOUND", "会话不存在"));
        } catch (PessimisticLockingFailureException | PessimisticLockException exception) {
            throw ApiException.conflict("QUESTION_IN_PROGRESS", "上一个问题仍在回答中，请稍后再试");
        }
    }

    private Conversation requireConversation(UUID conversationId) {
        return conversationRepository.findById(conversationId)
                .orElseThrow(() -> ApiException.notFound("CONVERSATION_NOT_FOUND", "会话不存在"));
    }

    private String historyContent(String content) {
        int codePointCount = content.codePointCount(0, content.length());
        if (codePointCount <= MAX_HISTORY_CONTENT_CODE_POINTS) {
            return content;
        }
        return content.substring(0, content.offsetByCodePoints(0, MAX_HISTORY_CONTENT_CODE_POINTS));
    }
}
