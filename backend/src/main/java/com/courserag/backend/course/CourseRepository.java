package com.courserag.backend.course;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CourseRepository extends JpaRepository<Course, UUID> {
    Page<Course> findByTeacherIdOrderByUpdatedAtDesc(UUID teacherId, Pageable pageable);

    Page<Course> findAllByOrderByUpdatedAtDesc(Pageable pageable);

    boolean existsByTeacherIdAndNameIgnoreCase(UUID teacherId, String name);

    boolean existsByTeacherIdAndNameIgnoreCaseAndIdNot(UUID teacherId, String name, UUID id);
}
