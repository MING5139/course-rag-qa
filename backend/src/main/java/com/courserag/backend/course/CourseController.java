package com.courserag.backend.course;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.PageResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/courses")
public class CourseController {
    private final CourseService courseService;

    public CourseController(CourseService courseService) {
        this.courseService = courseService;
    }

    @GetMapping
    PageResponse<CourseResponse> list(@RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "20") int size,
                                      @AuthenticationPrincipal AuthenticatedUser user) {
        return courseService.list(user, page, size);
    }

    @PostMapping
    @PreAuthorize("hasRole('TEACHER')")
    @ResponseStatus(HttpStatus.CREATED)
    CourseResponse create(@Valid @RequestBody CourseRequest request,
                          @AuthenticationPrincipal AuthenticatedUser user) {
        return courseService.create(request, user);
    }

    @PutMapping("/{courseId}")
    @PreAuthorize("hasRole('TEACHER')")
    CourseResponse update(@PathVariable UUID courseId, @Valid @RequestBody CourseRequest request,
                          @AuthenticationPrincipal AuthenticatedUser user) {
        return courseService.update(courseId, request, user);
    }

    @DeleteMapping("/{courseId}")
    @PreAuthorize("hasRole('TEACHER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID courseId, @AuthenticationPrincipal AuthenticatedUser user) {
        courseService.delete(courseId, user);
    }
}
