package com.courserag.backend.common.web;

import com.courserag.backend.common.api.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonBodyLimitFilterTest {

    private final RequestLimitProperties properties = new RequestLimitProperties();
    private final JsonBodyLimitFilter filter = new JsonBodyLimitFilter(
            properties, new ObjectMapper().registerModule(new JavaTimeModule()));

    @Test
    void rejectsJsonBodyLargerThanTheLimit() throws Exception {
        properties.setMaxJsonBodyBytes(32);
        MockHttpServletRequest request = jsonRequest(64);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, chain(continued));

        assertThat(continued).isFalse();
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).contains("PAYLOAD_TOO_LARGE");
    }

    @Test
    void allowsJsonBodyWithinTheLimit() throws Exception {
        properties.setMaxJsonBodyBytes(64);
        MockHttpServletRequest request = jsonRequest(16);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, chain(continued));

        assertThat(continued).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void doesNotApplyToMultipartUploads() throws Exception {
        properties.setMaxJsonBodyBytes(8);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/courses/x/documents");
        request.setContentType(MediaType.MULTIPART_FORM_DATA_VALUE);
        request.setContent(new byte[64]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean continued = new AtomicBoolean();

        filter.doFilter(request, response, chain(continued));

        assertThat(continued).isTrue();
    }

    @Test
    void rejectsChunkedJsonBodyThatExceedsTheLimit() {
        properties.setMaxJsonBodyBytes(32);
        MockHttpServletRequest request = chunkedJsonRequest(64);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<byte[]> body = new AtomicReference<>();

        assertThatThrownBy(() -> filter.doFilter(request, response, readingChain(body)))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException apiException = (ApiException) error;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
                    assertThat(apiException.getCode()).isEqualTo("PAYLOAD_TOO_LARGE");
                });
        assertThat(body.get()).isNull();
    }

    @Test
    void allowsChunkedJsonBodyWithinTheLimit() throws Exception {
        properties.setMaxJsonBodyBytes(64);
        MockHttpServletRequest request = chunkedJsonRequest(16);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<byte[]> body = new AtomicReference<>();

        filter.doFilter(request, response, readingChain(body));

        assertThat(body.get()).hasSize(16);
    }

    @Test
    void rejectsChunkedJsonBodyReadThroughTheReader() {
        properties.setMaxJsonBodyBytes(32);
        MockHttpServletRequest request = chunkedJsonRequest(64);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> body = new AtomicReference<>();

        assertThatThrownBy(() -> filter.doFilter(request, response, readerChain(body)))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException apiException = (ApiException) error;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
                    assertThat(apiException.getCode()).isEqualTo("PAYLOAD_TOO_LARGE");
                });
        assertThat(body.get()).isNull();
    }

    @Test
    void allowsChunkedJsonBodyReadThroughTheReader() throws Exception {
        properties.setMaxJsonBodyBytes(64);
        MockHttpServletRequest request = chunkedJsonRequest(16);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> body = new AtomicReference<>();

        filter.doFilter(request, response, readerChain(body));

        assertThat(body.get()).hasSize(16);
    }

    private MockHttpServletRequest jsonRequest(int bodySize) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent("x".repeat(bodySize).getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private MockHttpServletRequest chunkedJsonRequest(int bodySize) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login") {
            @Override
            public int getContentLength() {
                return -1;
            }

            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent("x".repeat(bodySize).getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private FilterChain chain(AtomicBoolean continued) {
        return (request, response) -> continued.set(true);
    }

    private FilterChain readingChain(AtomicReference<byte[]> body) {
        return (request, response) -> body.set(request.getInputStream().readAllBytes());
    }

    private FilterChain readerChain(AtomicReference<String> body) {
        return (request, response) -> body.set(request.getReader().lines().reduce("", (left, right) -> left + right));
    }
}
