package com.courserag.backend.conversation;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {
    List<Conversation> findByStudentIdAndCourseIdOrderByLastQuestionAtDescCreatedAtDesc(UUID studentId, UUID courseId);

    List<Conversation> findByCourseTeacherIdAndCourseIdOrderByLastQuestionAtDescCreatedAtDesc(
            UUID teacherId, UUID courseId);

    @Query("select count(c) from Conversation c where c.course.id = :courseId and c.questionStartedAt > :threshold")
    long countActiveQuestions(@Param("courseId") UUID courseId, @Param("threshold") Instant threshold);

    @Modifying
    @Transactional
    @Query("delete from Conversation c where c.course.id = :courseId")
    int deleteByCourseId(@Param("courseId") UUID courseId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("select c from Conversation c join fetch c.student join fetch c.course where c.id = :id")
    Optional<Conversation> findLockedById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("select c from Conversation c where c.course.id = :courseId")
    List<Conversation> findLockedByCourseId(@Param("courseId") UUID courseId);

    @Modifying
    @Transactional
    @Query("update Conversation c set c.questionStartedAt = null where c.questionStartedAt is not null")
    int clearQuestionMarkers();
}
