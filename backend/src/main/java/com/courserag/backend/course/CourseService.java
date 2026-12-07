package com.courserag.backend.course;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.conversation.ConversationRepository;
import com.courserag.backend.document.DocumentRepository;
import com.courserag.backend.document.DocumentStatus;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccountRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CourseService {
    private final CourseRepository courseRepository;
    private final UserAccountRepository userRepository;
    private final DocumentRepository documentRepository;
    private final ConversationRepository conversationRepository;
    private final ResourceAccessService resourceAccessService;

    public CourseService(CourseRepository courseRepository, UserAccountRepository userRepository,
                         DocumentRepository documentRepository, ConversationRepository conversationRepository,
                         ResourceAccessService resourceAccessService) {
        this.courseRepository = courseRepository;
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
        this.conversationRepository = conversationRepository;
        this.resourceAccessService = resourceAccessService;
    }

    @Transactional(readOnly = true)
    public PageResponse<CourseResponse> list(AuthenticatedUser user, int page, int size) {
        validatePage(page, size);
        PageRequest pageable = PageRequest.of(page, size);
        Page<Course> courses = user.role() == Role.TEACHER
                ? courseRepository.findByTeacherIdOrderByUpdatedAtDesc(user.id(), pageable)
                : courseRepository.findAllByOrderByUpdatedAtDesc(pageable);
        return new PageResponse<>(
                courses.getContent().stream().map(this::toResponse).toList(),
                courses.getNumber(), courses.getSize(), courses.getTotalElements(), courses.getTotalPages());
    }

    @Transactional
    public CourseResponse create(CourseRequest request, AuthenticatedUser user) {
        requireTeacher(user);
        String name = request.normalizedName();
        if (courseRepository.existsByTeacherIdAndNameIgnoreCase(user.id(), name)) {
            throw ApiException.conflict("COURSE_NAME_CONFLICT", "同一教师下的课程名称不能重复");
        }
        Course course = new Course(userRepository.getReferenceById(user.id()), name, request.normalizedDescription());
        return toResponse(courseRepository.saveAndFlush(course));
    }

    @Transactional
    public CourseResponse update(UUID courseId, CourseRequest request, AuthenticatedUser user) {
        Course course = resourceAccessService.requireManagedCourse(courseId, user);
        String name = request.normalizedName();
        if (courseRepository.existsByTeacherIdAndNameIgnoreCaseAndIdNot(user.id(), name, courseId)) {
            throw ApiException.conflict("COURSE_NAME_CONFLICT", "同一教师下的课程名称不能重复");
        }
        course.update(name, request.normalizedDescription());
        return toResponse(courseRepository.saveAndFlush(course));
    }

    @Transactional
    public void delete(UUID courseId, AuthenticatedUser user) {
        Course course = resourceAccessService.requireManagedCourse(courseId, user);
        if (documentRepository.existsByCourseId(courseId) || conversationRepository.existsByCourseId(courseId)) {
            throw ApiException.conflict("COURSE_NOT_EMPTY", "请先删除课程资料和关联会话，再删除课程");
        }
        courseRepository.delete(course);
        courseRepository.flush();
    }

    private CourseResponse toResponse(Course course) {
        UUID courseId = course.getId();
        return CourseResponse.from(course, documentRepository.countByCourseId(courseId),
                documentRepository.countByCourseIdAndStatus(courseId, DocumentStatus.READY));
    }

    private void requireTeacher(AuthenticatedUser user) {
        if (user.role() != Role.TEACHER) {
            throw ApiException.forbidden("FORBIDDEN", "只有教师可以创建课程");
        }
    }

    private void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw ApiException.badRequest("MALFORMED_REQUEST", "分页参数必须在允许范围内");
        }
    }
}
