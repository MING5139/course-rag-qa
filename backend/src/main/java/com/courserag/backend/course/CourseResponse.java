package com.courserag.backend.course;

import java.time.Instant;
import java.util.UUID;

public record CourseResponse(
        UUID id,
        String name,
        String description,
        UUID teacherId,
        long documentCount,
        long readyDocumentCount,
        Instant createdAt,
        Instant updatedAt
) {
    static CourseResponse from(Course course, long documentCount, long readyDocumentCount) {
        return new CourseResponse(
                course.getId(), course.getName(), course.getDescription(), course.getTeacher().getId(),
                documentCount, readyDocumentCount, course.getCreatedAt(), course.getUpdatedAt());
    }
}
