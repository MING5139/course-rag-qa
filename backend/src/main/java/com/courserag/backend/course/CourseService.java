package com.courserag.backend.course;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.conversation.ConversationProperties;
import com.courserag.backend.conversation.ConversationRepository;
import com.courserag.backend.document.DocumentCountProjection;
import com.courserag.backend.document.DocumentRepository;
import com.courserag.backend.document.DocumentStatus;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccountRepository;
import jakarta.persistence.PessimisticLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CourseService {
    private final CourseRepository courseRepository;
    private final UserAccountRepository userRepository;
    private final DocumentRepository documentRepository;
    private final ConversationRepository conversationRepository;
    private final ResourceAccessService resourceAccessService;
    private final ConversationProperties conversationProperties;

    public CourseService(CourseRepository courseRepository, UserAccountRepository userRepository,
                         DocumentRepository documentRepository, ConversationRepository conversationRepository,
                         ResourceAccessService resourceAccessService,
                         ConversationProperties conversationProperties) {
        this.courseRepository = courseRepository;
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
        this.conversationRepository = conversationRepository;
        this.resourceAccessService = resourceAccessService;
        this.conversationProperties = conversationProperties;
    }

    @Transactional(readOnly = true)
    public PageResponse<CourseResponse> list(AuthenticatedUser user, int page, int size) {
        validatePage(page, size);
        PageRequest pageable = PageRequest.of(page, size);
        Page<Course> courses = user.role() == Role.TEACHER
                ? courseRepository.findByTeacherIdOrderByUpdatedAtDesc(user.id(), pageable)
                : courseRepository.findAllByOrderByUpdatedAtDesc(pageable);
        return new PageResponse<>(
                toResponses(courses.getContent()),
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
        if (documentRepository.existsByCourseId(courseId)) {
            throw ApiException.conflict("COURSE_NOT_EMPTY", "请先删除课程资料，再删除课程");
        }
        lockConversations(courseId);
        if (conversationRepository.countActiveQuestions(
                courseId, Instant.now().minus(conversationProperties.getQuestionTimeout())) > 0) {
            throw ApiException.conflict("COURSE_BUSY", "课程下仍有会话正在回答，请稍后再试");
        }
        conversationRepository.deleteByCourseId(courseId);
        courseRepository.delete(course);
        courseRepository.flush();
    }

    private void lockConversations(UUID courseId) {
        try {
            conversationRepository.findLockedByCourseId(courseId);
        } catch (PessimisticLockingFailureException | PessimisticLockException exception) {
            throw ApiException.conflict("COURSE_BUSY", "课程下仍有会话正在回答，请稍后再试");
        }
    }

    private CourseResponse toResponse(Course course) {
        return toResponses(List.of(course)).getFirst();
    }

    private List<CourseResponse> toResponses(List<Course> courses) {
        List<UUID> courseIds = courses.stream().map(Course::getId).toList();
        Map<UUID, DocumentCountProjection> counts = courseIds.isEmpty()
                ? Map.of()
                : documentRepository.countDocumentsByCourseIds(courseIds, DocumentStatus.READY).stream()
                        .collect(Collectors.toMap(DocumentCountProjection::courseId, Function.identity()));
        return courses.stream()
                .map(course -> {
                    DocumentCountProjection count = counts.get(course.getId());
                    return CourseResponse.from(course,
                            count == null ? 0 : count.total(),
                            count == null ? 0 : count.ready());
                })
                .toList();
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
