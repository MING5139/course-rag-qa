package com.courserag.backend.conversation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
public class ConversationRecoveryService {
    private static final Logger log = LoggerFactory.getLogger(ConversationRecoveryService.class);

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;

    public ConversationRecoveryService(ConversationRepository conversationRepository,
                                       MessageRepository messageRepository) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedQuestions() {
        int clearedMarkers = conversationRepository.clearQuestionMarkers();
        int removedQuestions = messageRepository.deleteUnansweredUserMessages();
        if (clearedMarkers > 0 || removedQuestions > 0) {
            log.info("Interrupted questions recovered: clearedMarkers={}, removedQuestions={}",
                    clearedMarkers, removedQuestions);
        }
    }
}
