package com.courserag.backend.feedback;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AnswerFeedbackRepository extends JpaRepository<AnswerFeedback, UUID> {
    Optional<AnswerFeedback> findByMessageId(UUID messageId);

    List<AnswerFeedback> findByMessageConversationId(UUID conversationId);

    @Query(value = """
            select f from AnswerFeedback f
            join fetch f.message m
            join fetch m.conversation c
            join fetch c.course course
            join fetch f.student student
            where course.teacher.id = :teacherId
              and (:courseId is null or course.id = :courseId)
              and (:rating is null or f.rating = :rating)
            order by f.updatedAt desc
            """,
            countQuery = """
            select count(f) from AnswerFeedback f
            join f.message m
            join m.conversation c
            join c.course course
            where course.teacher.id = :teacherId
              and (:courseId is null or course.id = :courseId)
              and (:rating is null or f.rating = :rating)
            """)
    Page<AnswerFeedback> searchForTeacher(@Param("teacherId") UUID teacherId,
                                          @Param("courseId") UUID courseId,
                                          @Param("rating") FeedbackRating rating,
                                          Pageable pageable);
}
