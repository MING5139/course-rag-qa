package com.courserag.backend.rag;

import com.courserag.backend.common.logging.RequestIdFilter;
import com.courserag.backend.conversation.CitationResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

@Component
public class HttpRagGateway implements RagGateway {
    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Service-Token";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final RagServiceProperties properties;
    private final RestClient client;

    public HttpRagGateway(RagServiceProperties properties, RestClient.Builder builder) {
        this.properties = properties;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getConnectTimeout());
        requestFactory.setReadTimeout(properties.getReadTimeout());
        this.client = builder.baseUrl(properties.getBaseUrl()).requestFactory(requestFactory).build();
    }

    @Override
    public RagIndexResult index(RagIndexCommand command) {
        return withRetries(() -> {
            try {
                RestClient.RequestBodySpec request = client.post()
                        .uri("/internal/documents/{documentId}/index", command.documentId());
                applyInternalHeaders(request);
                ResponseEntity<RagIndexResult> response = request.body(command)
                        .retrieve()
                        .toEntity(RagIndexResult.class);
                RagIndexResult result = response.getBody();
                if (result == null || !command.documentId().equals(result.documentId())
                        || !"READY".equals(result.status()) || result.chunkCount() <= 0
                        || result.vectorDimension() <= 0) {
                    throw new RagServiceException("RAG 服务返回了无效的建库结果", false, false, null);
                }
                return result;
            } catch (RestClientResponseException exception) {
                throw translate(exception);
            } catch (ResourceAccessException exception) {
                throw translate(exception);
            } catch (RestClientException exception) {
                boolean timeout = hasTimeoutCause(exception);
                throw new RagServiceException(timeout ? "RAG 服务响应超时" : "RAG 服务返回了无法解析的响应",
                        timeout, timeout, exception);
            }
        });
    }

    @Override
    public void deleteIndex(UUID documentId) {
        withRetries(() -> {
            try {
                RestClient.RequestHeadersSpec<?> request = client.delete()
                        .uri("/internal/documents/{documentId}/index", documentId);
                applyInternalHeaders(request);
                request.retrieve().toBodilessEntity();
                return null;
            } catch (RestClientResponseException exception) {
                throw translate(exception);
            } catch (ResourceAccessException exception) {
                throw translate(exception);
            } catch (RestClientException exception) {
                boolean timeout = hasTimeoutCause(exception);
                throw new RagServiceException(timeout ? "RAG 服务响应超时" : "RAG 服务返回了无法解析的响应",
                        timeout, timeout, exception);
            }
        });
    }

    @Override
    public RagQaResult answer(RagQaCommand command) {
        try {
            RestClient.RequestBodySpec request = client.post().uri("/internal/qa");
            applyInternalHeaders(request);
            RagQaResult result = request.body(command)
                    .retrieve()
                    .body(RagQaResult.class);
            validateQaResult(command, result);
            return result;
        } catch (RestClientResponseException exception) {
            throw translate(exception);
        } catch (ResourceAccessException exception) {
            throw translate(exception);
        } catch (RestClientException exception) {
            boolean timeout = hasTimeoutCause(exception);
            throw new RagServiceException(timeout ? "RAG 问答服务响应超时" : "RAG 服务返回了无法解析的问答响应",
                    timeout, timeout, exception);
        }
    }

    @Override
    public RagIndexStates indexStates() {
        return withRetries(() -> {
            try {
                RestClient.RequestHeadersSpec<?> request = client.get().uri("/internal/documents/index-state");
                applyInternalHeaders(request);
                RagIndexStates states = request.retrieve().body(RagIndexStates.class);
                if (states == null || states.states() == null) {
                    throw new RagServiceException("RAG 服务返回了无效的索引状态", false, false, null);
                }
                return states;
            } catch (RestClientResponseException exception) {
                throw translate(exception);
            } catch (ResourceAccessException exception) {
                throw translate(exception);
            } catch (RestClientException exception) {
                boolean timeout = hasTimeoutCause(exception);
                throw new RagServiceException(timeout ? "RAG 服务响应超时" : "RAG 服务返回了无法解析的索引状态",
                        timeout, timeout, exception);
            }
        });
    }

    private void applyInternalHeaders(RestClient.RequestHeadersSpec<?> request) {
        request.header(INTERNAL_TOKEN_HEADER, properties.getInternalServiceToken());
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId != null && !requestId.isBlank()) {
            request.header(RequestIdFilter.HEADER, requestId);
        }
    }

    private void validateQaResult(RagQaCommand command, RagQaResult result) {
        if (result == null || result.answer() == null || result.answer().isBlank()
                || result.model() == null || result.model().isBlank() || result.citations() == null) {
            throw new RagServiceException("RAG 服务返回了无效的问答结果", false, false, null);
        }
        if (result.refusal()) {
            if (!result.citations().isEmpty()) {
                throw new RagServiceException("拒答结果不能携带引用", false, false, null);
            }
            return;
        }
        if (result.citations().isEmpty()) {
            throw new RagServiceException("非拒答结果必须包含有效引用", false, false, null);
        }
        Set<Integer> citationNumbers = new HashSet<>();
        for (CitationResponse citation : result.citations()) {
            if (citation == null || citation.number() <= 0 || citation.chunkId() == null
                    || citation.documentId() == null || !command.readyDocumentIds().contains(citation.documentId())
                    || citation.documentName() == null || citation.documentName().isBlank()
                    || citation.location() == null || citation.location().isBlank()
                    || citation.excerpt() == null || citation.excerpt().isBlank()
                    || !citationNumbers.add(citation.number())) {
                throw new RagServiceException("RAG 返回了越界或无效的引用", false, false, null);
            }
        }
    }

    private <T> T withRetries(Supplier<T> action) {
        int attempts = Math.max(1, properties.getMaxAttempts());
        for (int attempt = 1; ; attempt++) {
            try {
                return action.get();
            } catch (RagServiceException exception) {
                if (!exception.isRetryable() || attempt >= attempts) {
                    throw exception;
                }
                try {
                    Thread.sleep(properties.getRetryBackoff().toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new RagServiceException("资料处理被中断", false, false, interrupted);
                }
            }
        }
    }

    private RagServiceException translate(RestClientResponseException exception) {
        HttpStatusCode status = exception.getStatusCode();
        if (status.value() == 422) {
            return new RagServiceException(permanentErrorMessage(exception), false, false, exception);
        }
        if (status.is5xxServerError()) {
            boolean timeout = status.value() == 504;
            return new RagServiceException(timeout ? "RAG 服务响应超时" : "RAG 服务暂时不可用", timeout, true, exception);
        }
        if (status.value() == 401 || status.value() == 403) {
            return new RagServiceException("RAG 内部服务认证失败", false, false, exception);
        }
        return new RagServiceException("RAG 服务拒绝了处理请求", false, false, exception);
    }

    private String permanentErrorMessage(RestClientResponseException exception) {
        try {
            JsonNode body = OBJECT_MAPPER.readTree(exception.getResponseBodyAsByteArray());
            String code = body.path("code").asText();
            return switch (code) {
                case "EMBEDDING_MODEL_CONFLICT" -> "Embedding 模型配置不一致，请检查后端与 RAG 服务配置";
                case "EMBEDDING_CONFIGURATION_ERROR" -> "Embedding 模型或接口配置不正确，请检查配置后重试";
                case "LLM_CONFIGURATION_ERROR" -> "大模型或接口配置不正确，请检查配置后重试";
                case "VALIDATION_ERROR" -> "RAG 请求格式不正确";
                case "DOCUMENT_CONTENT_INVALID" -> "文档没有可提取的有效文字或文档结构无效";
                default -> "文档解析或建库校验未通过，请检查资料与配置";
            };
        } catch (Exception ignored) {
            return "文档没有可提取的有效文字或文档结构无效";
        }
    }

    private RagServiceException translate(ResourceAccessException exception) {
        boolean timeout = hasTimeoutCause(exception);
        return new RagServiceException(timeout ? "RAG 服务响应超时" : "无法连接 RAG 服务", timeout, true, exception);
    }

    private boolean hasTimeoutCause(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SocketTimeoutException || current instanceof InterruptedIOException
                    || current instanceof java.net.http.HttpTimeoutException
                    || current instanceof java.util.concurrent.TimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
