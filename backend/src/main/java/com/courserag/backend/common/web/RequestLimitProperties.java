package com.courserag.backend.common.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.request-limits")
public class RequestLimitProperties {
    private long maxJsonBodyBytes = 256 * 1024L;

    public long getMaxJsonBodyBytes() { return maxJsonBodyBytes; }
    public void setMaxJsonBodyBytes(long maxJsonBodyBytes) { this.maxJsonBodyBytes = maxJsonBodyBytes; }
}
