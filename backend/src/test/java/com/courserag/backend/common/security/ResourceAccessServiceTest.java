package com.courserag.backend.common.security;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.conversation.Conversation;
import com.courserag.backend.conversation.ConversationRepository;
import com.courserag.backend.course.Course;
import com.courserag.backend.course.CourseRepository;
import com.courserag.backend.document.Document;
import com.courserag.backend.document.DocumentRepository;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResourceAccessServiceTest {

    @Mock
    private CourseRepository courseRepository;

    @Mock
    private ConversationRepository conversationRepository;

    @Mock
    private DocumentRepository documentRepository;

    @InjectMocks
    private ResourceAccessService resourceAccessService;

    @Test
    void teacherCanManageOwnCourse() {
        UserAccount owner = user(Role.TEACHER);
        AuthenticatedUser principal = AuthenticatedUser.from(owner);
        Course course = new Course(owner, "操作系统", "");
        UUID courseId = UUID.randomUUID();
        when(courseRepository.findById(courseId)).thenReturn(Optional.of(course));

        assertThat(resourceAccessService.requireManagedCourse(courseId, principal)).isSameAs(course);
    }

    @Test
    void teacherCannotManageAnotherTeachersCourse() {
        UserAccount owner = user(Role.TEACHER);
        UserAccount otherTeacher = user(Role.TEACHER);
        Course course = new Course(owner, "操作系统", "");
        UUID courseId = UUID.randomUUID();
        when(courseRepository.findById(courseId)).thenReturn(Optional.of(course));

        assertThatThrownBy(() -> resourceAccessService.requireManagedCourse(courseId, AuthenticatedUser.from(otherTeacher)))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(exception.getCode()).isEqualTo("RESOURCE_ACCESS_DENIED");
                });
    }

    @Test
    void studentCannotUseCourseManagementAccess() {
        AuthenticatedUser student = AuthenticatedUser.from(user(Role.STUDENT));

        assertThatThrownBy(() -> resourceAccessService.requireManagedCourse(UUID.randomUUID(), student))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void studentCanOnlyAccessOwnConversation() {
        UserAccount student = user(Role.STUDENT);
        UserAccount otherStudent = user(Role.STUDENT);
        Course course = new Course(user(Role.TEACHER), "数据结构", "");
        Conversation conversation = new Conversation(student, course, "二叉树");
        UUID conversationId = UUID.randomUUID();
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conversation));

        assertThat(resourceAccessService.requireConversationAccess(conversationId, AuthenticatedUser.from(student)))
                .isSameAs(conversation);
        assertThatThrownBy(() -> resourceAccessService.requireConversationAccess(
                conversationId, AuthenticatedUser.from(otherStudent)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void onlyResponsibleTeacherCanReadCourseConversation() {
        UserAccount owner = user(Role.TEACHER);
        UserAccount otherTeacher = user(Role.TEACHER);
        Course course = new Course(owner, "数据结构", "");
        Conversation conversation = new Conversation(user(Role.STUDENT), course, "二叉树");
        UUID conversationId = UUID.randomUUID();
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conversation));

        assertThat(resourceAccessService.requireConversationAccess(conversationId, AuthenticatedUser.from(owner)))
                .isSameAs(conversation);
        assertThatThrownBy(() -> resourceAccessService.requireConversationAccess(
                conversationId, AuthenticatedUser.from(otherTeacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void teacherCannotManageAnotherTeachersDocument() {
        UserAccount owner = user(Role.TEACHER);
        UserAccount otherTeacher = user(Role.TEACHER);
        Course course = new Course(owner, "操作系统", "");
        UUID documentId = UUID.randomUUID();
        Document document = new Document(documentId, course, "chapter.pdf", "generated.pdf",
                "application/pdf", 100, "a".repeat(64));
        when(documentRepository.findById(documentId)).thenReturn(Optional.of(document));

        assertThat(resourceAccessService.requireManagedDocument(documentId, AuthenticatedUser.from(owner)))
                .isSameAs(document);
        assertThatThrownBy(() -> resourceAccessService.requireManagedDocument(
                documentId, AuthenticatedUser.from(otherTeacher)))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    private UserAccount user(Role role) {
        UserAccount user = new UserAccount(role.name().toLowerCase() + UUID.randomUUID(), "测试用户", "not-a-real-hash", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }
}
