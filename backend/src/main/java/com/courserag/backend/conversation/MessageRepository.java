package com.courserag.backend.conversation;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, UUID> {
    List<Message> findByConversationIdOrderByCreatedAtAscIdAsc(UUID conversationId);

    List<Message> findTop8ByConversationIdOrderByCreatedAtDescIdDesc(UUID conversationId);
}
