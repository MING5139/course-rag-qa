package com.courserag.backend.conversation;

import com.courserag.backend.course.Course;
import com.courserag.backend.user.UserAccount;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "conversations", schema = "business")
public class Conversation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "student_id", nullable = false)
    private UserAccount student;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "last_question_at")
    private Instant lastQuestionAt;

    @Column(name = "question_started_at")
    private Instant questionStartedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Conversation() {
    }

    public Conversation(UserAccount student, Course course, String title) {
        this.student = student;
        this.course = course;
        this.title = title;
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

    public UUID getId() {
        return id;
    }

    public UserAccount getStudent() {
        return student;
    }

    public Course getCourse() {
        return course;
    }

    public String getTitle() {
        return title;
    }

    public Instant getLastQuestionAt() { return lastQuestionAt; }
    public Instant getQuestionStartedAt() { return questionStartedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void recordQuestion(String question) {
        Instant now = Instant.now();
        lastQuestionAt = now;
        updatedAt = now;
        if ("新会话".equals(title)) {
            title = question.length() <= 40 ? question : question.substring(0, 40);
        }
    }

    public void beginQuestion(Instant startedAt) {
        questionStartedAt = startedAt;
        updatedAt = startedAt;
    }

    public void endQuestion() {
        questionStartedAt = null;
        updatedAt = Instant.now();
    }

    public boolean endQuestion(Instant expectedStartedAt) {
        if (expectedStartedAt == null || questionStartedAt == null
                || !expectedStartedAt.truncatedTo(ChronoUnit.MICROS)
                        .equals(questionStartedAt.truncatedTo(ChronoUnit.MICROS))) {
            return false;
        }
        endQuestion();
        return true;
    }

    public void restoreQuestionRecord(String title, Instant lastQuestionAt) {
        this.title = title;
        this.lastQuestionAt = lastQuestionAt;
        this.updatedAt = Instant.now();
    }
}
