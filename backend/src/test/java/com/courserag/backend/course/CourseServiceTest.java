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
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CourseServiceTest {
    @Mock CourseRepository courseRepository;
    @Mock UserAccountRepository userRepository;
    @Mock DocumentRepository documentRepository;
    @Mock ConversationRepository conversationRepository;
    @Mock ResourceAccessService resourceAccessService;
    @Mock ConversationProperties conversationProperties;
    @InjectMocks CourseService courseService;

    @Test
    void teacherListsOnlyOwnCoursesWithAggregatedDocumentCounts() {
        UserAccount teacher = user(Role.TEACHER);
        Course course = course(teacher, "操作系统");
        PageRequest pageable = PageRequest.of(0, 20);
        when(courseRepository.findByTeacherIdOrderByUpdatedAtDesc(teacher.getId(), pageable))
                .thenReturn(new PageImpl<>(List.of(course), pageable, 1));
        when(documentRepository.countDocumentsByCourseIds(List.of(course.getId()), DocumentStatus.READY))
                .thenReturn(List.of(new DocumentCountProjection(course.getId(), 3, 2)));

        PageResponse<CourseResponse> response = courseService.list(AuthenticatedUser.from(teacher), 0, 20);

        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.name()).isEqualTo("操作系统");
            assertThat(item.documentCount()).isEqualTo(3);
            assertThat(item.readyDocumentCount()).isEqualTo(2);
        });
        verify(documentRepository).countDocumentsByCourseIds(List.of(course.getId()), DocumentStatus.READY);
        verify(courseRepository, never()).findAllByOrderByUpdatedAtDesc(any());
    }

    @Test
    void rejectsDuplicateCourseName() {
        UserAccount teacher = user(Role.TEACHER);
        CourseRequest request = new CourseRequest(" 操作系统 ", "");
        when(courseRepository.existsByTeacherIdAndNameIgnoreCase(teacher.getId(), "操作系统")).thenReturn(true);

        assertThatThrownBy(() -> courseService.create(request, AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(exception.getCode()).isEqualTo("COURSE_NAME_CONFLICT");
                });
        verify(courseRepository, never()).saveAndFlush(any());
    }

    @Test
    void refusesToDeleteCourseWithDocuments() {
        UserAccount teacher = user(Role.TEACHER);
        Course course = course(teacher, "数据结构");
        when(resourceAccessService.requireManagedCourse(course.getId(), AuthenticatedUser.from(teacher))).thenReturn(course);
        when(documentRepository.existsByCourseId(course.getId())).thenReturn(true);

        assertThatThrownBy(() -> courseService.delete(course.getId(), AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("COURSE_NOT_EMPTY"));
        verify(courseRepository, never()).delete(any());
        verify(conversationRepository, never()).deleteByCourseId(any());
    }

    @Test
    void deletingCourseRemovesItsConversations() {
        UserAccount teacher = user(Role.TEACHER);
        Course course = course(teacher, "数据结构");
        when(resourceAccessService.requireManagedCourse(course.getId(), AuthenticatedUser.from(teacher))).thenReturn(course);
        when(documentRepository.existsByCourseId(course.getId())).thenReturn(false);
        when(conversationProperties.getQuestionTimeout()).thenReturn(Duration.ofMinutes(5));
        when(conversationRepository.countActiveQuestions(eq(course.getId()), any())).thenReturn(0L);

        courseService.delete(course.getId(), AuthenticatedUser.from(teacher));

        verify(conversationRepository).findLockedByCourseId(course.getId());
        verify(conversationRepository).deleteByCourseId(course.getId());
        verify(courseRepository).delete(course);
    }

    @Test
    void refusesToDeleteCourseWhileAQuestionIsBeingAnswered() {
        UserAccount teacher = user(Role.TEACHER);
        Course course = course(teacher, "数据结构");
        when(resourceAccessService.requireManagedCourse(course.getId(), AuthenticatedUser.from(teacher))).thenReturn(course);
        when(documentRepository.existsByCourseId(course.getId())).thenReturn(false);
        when(conversationProperties.getQuestionTimeout()).thenReturn(Duration.ofMinutes(5));
        when(conversationRepository.countActiveQuestions(eq(course.getId()), any())).thenReturn(1L);

        assertThatThrownBy(() -> courseService.delete(course.getId(), AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("COURSE_BUSY"));
        verify(conversationRepository, never()).deleteByCourseId(any());
        verify(courseRepository, never()).delete(any());
    }

    @Test
    void refusesToDeleteCourseWhileAQuestionIsBeingPrepared() {
        UserAccount teacher = user(Role.TEACHER);
        Course course = course(teacher, "数据结构");
        when(resourceAccessService.requireManagedCourse(course.getId(), AuthenticatedUser.from(teacher))).thenReturn(course);
        when(documentRepository.existsByCourseId(course.getId())).thenReturn(false);
        when(conversationRepository.findLockedByCourseId(course.getId()))
                .thenThrow(new PessimisticLockingFailureException("row is locked"));

        assertThatThrownBy(() -> courseService.delete(course.getId(), AuthenticatedUser.from(teacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("COURSE_BUSY"));
        verify(conversationRepository, never()).deleteByCourseId(any());
        verify(courseRepository, never()).delete(any());
    }

    private UserAccount user(Role role) {
        UserAccount user = new UserAccount(role.name().toLowerCase(), "测试用户", "hash", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    private Course course(UserAccount teacher, String name) {
        Course course = new Course(teacher, name, "课程简介");
        ReflectionTestUtils.setField(course, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(course, "createdAt", Instant.now());
        ReflectionTestUtils.setField(course, "updatedAt", Instant.now());
        return course;
    }
}
