package com.courserag.backend.course;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CourseRequest(
        @NotBlank(message = "课程名称不能为空")
        @Size(max = 100, message = "课程名称不能超过 100 个字符")
        String name,
        @Size(max = 500, message = "课程简介不能超过 500 个字符")
        String description
) {
    public String normalizedName() {
        return name == null ? "" : name.trim();
    }

    public String normalizedDescription() {
        return description == null ? "" : description.trim();
    }
}
