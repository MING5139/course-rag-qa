package com.courserag.backend.conversation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, UUID> {
    List<Message> findByConversationIdOrderBySequenceNoAsc(UUID conversationId);

    List<Message> findTop8ByConversationIdOrderBySequenceNoDesc(UUID conversationId);

    @Query("select coalesce(max(m.sequenceNo), 0) from Message m where m.conversation.id = :conversationId")
    long findMaxSequenceNo(@Param("conversationId") UUID conversationId);

    @Query(value = """
            select assistant.id as messageId,
                   (select question.content
                    from business.messages question
                    where question.conversation_id = assistant.conversation_id
                      and question.role = 'USER'
                      and question.sequence_no < assistant.sequence_no
                    order by question.sequence_no desc
                    limit 1) as question
            from business.messages assistant
            where assistant.id in (:messageIds)
            """, nativeQuery = true)
    List<MessageQuestionProjection> findPrecedingUserQuestions(@Param("messageIds") List<UUID> messageIds);

    @Modifying
    @Transactional
    @Query(value = """
            DELETE FROM business.messages question
            WHERE question.role = 'USER'
              AND NOT EXISTS (
                  SELECT 1 FROM business.messages answer
                  WHERE answer.conversation_id = question.conversation_id
                    AND answer.role = 'ASSISTANT'
                    AND answer.sequence_no > question.sequence_no)
            """, nativeQuery = true)
    int deleteUnansweredUserMessages();
}
