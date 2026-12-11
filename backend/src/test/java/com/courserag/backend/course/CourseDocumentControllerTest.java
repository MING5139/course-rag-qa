package com.courserag.backend.course;

import com.courserag.backend.auth.JwtAuthenticationFilter;
import com.courserag.backend.auth.JwtProperties;
import com.courserag.backend.auth.JwtService;
import com.courserag.backend.auth.SecurityErrorHandler;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.common.web.RequestLimitProperties;
import com.courserag.backend.config.SecurityConfig;
import com.courserag.backend.document.DocumentController;
import com.courserag.backend.document.DocumentResponse;
import com.courserag.backend.document.DocumentService;
import com.courserag.backend.document.DocumentStatus;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {CourseController.class, DocumentController.class})
@Import({SecurityConfig.class, JwtService.class, JwtAuthenticationFilter.class, SecurityErrorHandler.class})
@EnableConfigurationProperties({JwtProperties.class, RequestLimitProperties.class})
@TestPropertySource(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H"
})
class CourseDocumentControllerTest {
    @Autowired MockMvc mockMvc;
    @Autowired JwtService jwtService;
    @Autowired PasswordEncoder passwordEncoder;
    @MockitoBean UserAccountRepository userRepository;
    @MockitoBean CourseService courseService;
    @MockitoBean DocumentService documentService;

    @Test
    void anonymousUserCannotListCourses() throws Exception {
        mockMvc.perform(get("/api/courses"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void teacherCanListCoursesAndCreateCourse() throws Exception {
        UserAccount teacher = user("teacher", Role.TEACHER);
        UUID courseId = UUID.randomUUID();
        CourseResponse course = new CourseResponse(courseId, "操作系统", "进程与线程", teacher.getId(),
                0, 0, Instant.now(), Instant.now());
        when(courseService.list(any(), any(Integer.class), any(Integer.class)))
                .thenReturn(new PageResponse<>(List.of(course), 0, 20, 1, 1));
        when(courseService.create(any(), any())).thenReturn(course);

        mockMvc.perform(get("/api/courses").header("Authorization", token(teacher)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("操作系统"))
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(post("/api/courses").header("Authorization", token(teacher))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"操作系统\",\"description\":\"进程与线程\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.teacherId").value(teacher.getId().toString()));
    }

    @Test
    void invalidCourseRequestReturnsFieldValidation() throws Exception {
        UserAccount teacher = user("teacher", Role.TEACHER);

        mockMvc.perform(post("/api/courses").header("Authorization", token(teacher))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" \",\"description\":\"\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fieldErrors.name").exists());
        verify(courseService, never()).create(any(), any());
    }

    @Test
    void studentCannotUseCourseOrDocumentManagementEndpoints() throws Exception {
        UserAccount student = user("student", Role.STUDENT);

        mockMvc.perform(post("/api/courses").header("Authorization", token(student))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"越权课程\",\"description\":\"\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/courses/{id}/documents", UUID.randomUUID())
                        .header("Authorization", token(student)))
                .andExpect(status().isForbidden());
        verify(courseService, never()).create(any(), any());
        verify(documentService, never()).list(any(), any());
    }

    @Test
    void uploadReturnsAcceptedDocumentWithoutLeakingStoragePath() throws Exception {
        UserAccount teacher = user("teacher", Role.TEACHER);
        UUID courseId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        DocumentResponse document = new DocumentResponse(documentId, courseId, "chapter.pdf", 100,
                DocumentStatus.PENDING, null, 0, null, Instant.now(), Instant.now());
        when(documentService.upload(any(), any(), any())).thenReturn(document);
        MockMultipartFile file = new MockMultipartFile("file", "chapter.pdf", "application/pdf", "%PDF-1.7".getBytes());

        mockMvc.perform(multipart("/api/courses/{id}/documents", courseId).file(file)
                        .header("Authorization", token(teacher)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(documentId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.storagePath").doesNotExist())
                .andExpect(jsonPath("$.contentHash").doesNotExist());
    }

    private String token(UserAccount user) {
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        return "Bearer " + jwtService.generateToken(user).value();
    }

    private UserAccount user(String username, Role role) {
        UserAccount user = new UserAccount(username, username, passwordEncoder.encode("password"), role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }
}
