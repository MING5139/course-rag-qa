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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ResourceAccessService {

    private final CourseRepository courseRepository;
    private final ConversationRepository conversationRepository;
    private final DocumentRepository documentRepository;

    public ResourceAccessService(CourseRepository courseRepository, ConversationRepository conversationRepository,
                                 DocumentRepository documentRepository) {
        this.courseRepository = courseRepository;
        this.conversationRepository = conversationRepository;
        this.documentRepository = documentRepository;
    }

    @Transactional(readOnly = true)
    public Course requireManagedCourse(UUID courseId, AuthenticatedUser user) {
        requireRole(user, Role.TEACHER);
        Course course = courseRepository.findById(courseId)
                .orElseThrow(() -> ApiException.notFound("COURSE_NOT_FOUND", "课程不存在"));
        if (!course.getTeacher().getId().equals(user.id())) {
            throw ApiException.forbidden("RESOURCE_ACCESS_DENIED", "不能管理其他教师的课程");
        }
        return course;
    }

    @Transactional(readOnly = true)
    public Document requireManagedDocument(UUID documentId, AuthenticatedUser user) {
        requireRole(user, Role.TEACHER);
        Document document = documentRepository.findById(documentId)
                .orElseThrow(() -> ApiException.notFound("DOCUMENT_NOT_FOUND", "资料不存在"));
        if (!document.getCourse().getTeacher().getId().equals(user.id())) {
            throw ApiException.forbidden("RESOURCE_ACCESS_DENIED", "不能管理其他教师课程的资料");
        }
        return document;
    }

    @Transactional(readOnly = true)
    public Conversation requireConversationAccess(UUID conversationId, AuthenticatedUser user) {
        return requireConversationAccess(
                conversationRepository.findById(conversationId)
                        .orElseThrow(() -> ApiException.notFound("CONVERSATION_NOT_FOUND", "会话不存在")),
                user);
    }

    public Conversation requireConversationAccess(Conversation conversation, AuthenticatedUser user) {
        boolean studentOwner = user.role() == Role.STUDENT && conversation.getStudent().getId().equals(user.id());
        boolean courseTeacher = user.role() == Role.TEACHER && conversation.getCourse().getTeacher().getId().equals(user.id());
        if (!studentOwner && !courseTeacher) {
            throw ApiException.forbidden("RESOURCE_ACCESS_DENIED", "无权访问该会话");
        }
        return conversation;
    }

    private void requireRole(AuthenticatedUser user, Role role) {
        if (user.role() != role) {
            throw ApiException.forbidden("FORBIDDEN", "当前角色无权执行此操作");
        }
    }
}
