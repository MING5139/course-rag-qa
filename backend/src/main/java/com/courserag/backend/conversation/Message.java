package com.courserag.backend.conversation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "messages", schema = "business")
public class Message {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private Conversation conversation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MessageRole role;

    @Column(name = "sequence_no", nullable = false)
    private long sequenceNo;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<CitationResponse> citations;

    @Column(length = 100)
    private String model;

    @Column(nullable = false)
    private boolean refusal;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Message() {
    }

    private Message(Conversation conversation, MessageRole role, long sequenceNo, String content,
                    List<CitationResponse> citations, String model, boolean refusal) {
        this.conversation = conversation;
        this.role = role;
        this.sequenceNo = sequenceNo;
        this.content = content;
        this.citations = List.copyOf(citations);
        this.model = model;
        this.refusal = refusal;
    }

    public static Message user(Conversation conversation, long sequenceNo, String content) {
        return new Message(conversation, MessageRole.USER, sequenceNo, content, List.of(), null, false);
    }

    public static Message assistant(Conversation conversation, long sequenceNo, String content,
                                    List<CitationResponse> citations, String model, boolean refusal) {
        return new Message(conversation, MessageRole.ASSISTANT, sequenceNo, content, citations, model, refusal);
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Conversation getConversation() { return conversation; }
    public MessageRole getRole() { return role; }
    public long getSequenceNo() { return sequenceNo; }
    public String getContent() { return content; }
    public List<CitationResponse> getCitations() { return citations == null ? List.of() : List.copyOf(citations); }
    public String getModel() { return model; }
    public boolean isRefusal() { return refusal; }
    public Instant getCreatedAt() { return createdAt; }
}
