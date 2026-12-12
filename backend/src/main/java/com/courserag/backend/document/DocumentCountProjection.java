package com.courserag.backend.document;

import java.util.UUID;

public record DocumentCountProjection(UUID courseId, long total, long ready) {
}
