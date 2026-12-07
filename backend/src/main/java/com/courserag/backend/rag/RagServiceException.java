package com.courserag.backend.rag;

public class RagServiceException extends RuntimeException {
    private final boolean timeout;
    private final boolean retryable;
    private final String safeMessage;

    public RagServiceException(String safeMessage, boolean timeout, boolean retryable, Throwable cause) {
        super(safeMessage, cause);
        this.safeMessage = safeMessage;
        this.timeout = timeout;
        this.retryable = retryable;
    }

    public boolean isTimeout() { return timeout; }
    public boolean isRetryable() { return retryable; }
    public String getSafeMessage() { return safeMessage; }
}
