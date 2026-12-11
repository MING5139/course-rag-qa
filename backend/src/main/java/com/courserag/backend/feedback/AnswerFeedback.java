package com.courserag.backend.feedback;

import com.courserag.backend.conversation.Message;
import com.courserag.backend.user.UserAccount;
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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "answer_feedback", schema = "business")
public class AnswerFeedback {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "message_id", nullable = false, unique = true)
    private Message message;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "student_id", nullable = false)
    private UserAccount student;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private FeedbackRating rating;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private FeedbackReason reason;

    @Column(length = 1000)
    private String comment;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AnswerFeedback() {
    }

    private AnswerFeedback(Message message, UserAccount student, FeedbackRating rating,
                           FeedbackReason reason, String comment) {
        this.message = message;
        this.student = student;
        update(rating, reason, comment);
    }

    public static AnswerFeedback create(Message message, UserAccount student, FeedbackRating rating,
                                        FeedbackReason reason, String comment) {
        return new AnswerFeedback(message, student, rating, reason, comment);
    }

    public void update(FeedbackRating rating, FeedbackReason reason, String comment) {
        this.rating = rating;
        this.reason = reason;
        this.comment = comment;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Message getMessage() { return message; }
    public UserAccount getStudent() { return student; }
    public FeedbackRating getRating() { return rating; }
    public FeedbackReason getReason() { return reason; }
    public String getComment() { return comment; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
