package com.courserag.backend.conversation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, UUID> {
    List<Message> findByConversationIdOrderByCreatedAtAscIdAsc(UUID conversationId);

    List<Message> findTop8ByConversationIdOrderByCreatedAtDescIdDesc(UUID conversationId);

    @Query(value = """
            select assistant.id as messageId,
                   (select question.content
                    from business.messages question
                    where question.conversation_id = assistant.conversation_id
                      and question.role = 'USER'
                      and (question.created_at < assistant.created_at
                           or (question.created_at = assistant.created_at and question.id < assistant.id))
                    order by question.created_at desc, question.id desc
                    limit 1) as question
            from business.messages assistant
            where assistant.id in (:messageIds)
            """, nativeQuery = true)
    List<MessageQuestionProjection> findPrecedingUserQuestions(@Param("messageIds") List<UUID> messageIds);
}
