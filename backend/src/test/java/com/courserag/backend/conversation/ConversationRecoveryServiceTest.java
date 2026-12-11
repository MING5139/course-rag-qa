package com.courserag.backend.conversation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConversationRecoveryServiceTest {
    @Mock ConversationRepository conversationRepository;
    @Mock MessageRepository messageRepository;

    @Test
    void interruptedQuestionsAreClearedOnStartup() {
        when(conversationRepository.clearQuestionMarkers()).thenReturn(2);
        when(messageRepository.deleteUnansweredUserMessages()).thenReturn(1);

        new ConversationRecoveryService(conversationRepository, messageRepository)
                .recoverInterruptedQuestions();

        verify(conversationRepository).clearQuestionMarkers();
        verify(messageRepository).deleteUnansweredUserMessages();
    }
}
