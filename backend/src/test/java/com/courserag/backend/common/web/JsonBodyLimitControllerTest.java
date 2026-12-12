package com.courserag.backend.common.web;

import com.courserag.backend.auth.AuthController;
import com.courserag.backend.auth.AuthService;
import com.courserag.backend.auth.LoginRequest;
import com.courserag.backend.common.api.GlobalExceptionHandler;
import com.courserag.backend.common.ratelimit.RateLimitProperties;
import com.courserag.backend.common.ratelimit.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class JsonBodyLimitControllerTest {

    private final RequestLimitProperties properties = new RequestLimitProperties();
    private final AuthService authService = mock(AuthService.class);
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new AuthController(authService, new RateLimiter(new RateLimitProperties())))
            .setControllerAdvice(new GlobalExceptionHandler())
            .addFilters(new JsonBodyLimitFilter(properties, new ObjectMapper().registerModule(new JavaTimeModule())))
            .build();

    @Test
    void chunkedLoginBodyOverTheLimitIsRejectedBeforeAuthentication() throws Exception {
        properties.setMaxJsonBodyBytes(64);
        String body = "{\"username\":\"" + "a".repeat(200) + "\",\"password\":\"secret\"}";

        mockMvc.perform(chunkedLogin(body))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));

        verify(authService, never()).login(any());
    }

    @Test
    void chunkedLoginBodyWithinTheLimitIsParsed() throws Exception {
        properties.setMaxJsonBodyBytes(256);

        mockMvc.perform(chunkedLogin("{\"username\":\"teacher\",\"password\":\"secret\"}"))
                .andExpect(status().isOk());

        verify(authService).login(argThat((LoginRequest request) -> "teacher".equals(request.username())));
    }

    private RequestBuilder chunkedLogin(String body) {
        return request -> {
            MockHttpServletRequest chunked = new MockHttpServletRequest("POST", "/api/auth/login") {
                @Override
                public int getContentLength() {
                    return -1;
                }

                @Override
                public long getContentLengthLong() {
                    return -1;
                }
            };
            chunked.setContentType(MediaType.APPLICATION_JSON_VALUE);
            chunked.setContent(body.getBytes(StandardCharsets.UTF_8));
            return chunked;
        };
    }
}
