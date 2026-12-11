package com.courserag.backend.common.logging;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void generatesRequestIdForMdcAndResponse() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcValue = new AtomicReference<>();

        filter.doFilter(request, response, chain(mdcValue));

        assertThat(mdcValue.get()).isNotBlank();
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(mdcValue.get());
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void keepsWellFormedIncomingRequestId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "trace-2026-12-11");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcValue = new AtomicReference<>();

        filter.doFilter(request, response, chain(mdcValue));

        assertThat(mdcValue.get()).isEqualTo("trace-2026-12-11");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("trace-2026-12-11");
    }

    @Test
    void replacesUnsafeIncomingRequestId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "bad value with spaces");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcValue = new AtomicReference<>();

        filter.doFilter(request, response, chain(mdcValue));

        assertThat(mdcValue.get()).isNotEqualTo("bad value with spaces");
        assertThat(mdcValue.get()).matches("[A-Za-z0-9_-]{1,64}");
    }

    private FilterChain chain(AtomicReference<String> mdcValue) {
        return (request, response) -> mdcValue.set(MDC.get(RequestIdFilter.MDC_KEY));
    }
}
