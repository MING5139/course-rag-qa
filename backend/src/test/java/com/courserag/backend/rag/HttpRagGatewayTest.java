package com.courserag.backend.rag;

import com.courserag.backend.common.logging.RequestIdFilter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpRagGatewayTest {
    private HttpServer server;
    private RagServiceProperties properties;
    private AtomicReference<HttpHandler> handler;
    private java.util.concurrent.ExecutorService serverExecutor;
    private UUID documentId;

    @BeforeEach
    void setUp() throws IOException {
        documentId = UUID.randomUUID();
        handler = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/documents/", exchange -> handler.get().handle(exchange));
        server.createContext("/internal/qa", exchange -> handler.get().handle(exchange));
        serverExecutor = java.util.concurrent.Executors.newCachedThreadPool();
        server.setExecutor(serverExecutor);
        server.start();
        properties = new RagServiceProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setConnectTimeout(Duration.ofMillis(200));
        properties.setReadTimeout(Duration.ofMillis(100));
        properties.setRetryBackoff(Duration.ZERO);
        properties.setMaxAttempts(3);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        serverExecutor.shutdownNow();
    }

    @Test
    void retriesIdempotentIndexAfterServerErrorsAndSendsInternalToken() {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> token = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        handler.set(exchange -> {
            token.set(exchange.getRequestHeaders().getFirst(HttpRagGateway.INTERNAL_TOKEN_HEADER));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (calls.incrementAndGet() < 3) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            respond(exchange, 200, "{\"documentId\":\"" + documentId + "\",\"status\":\"READY\"," +
                    "\"chunkCount\":2,\"embeddingModel\":\"hashing-local-v1\",\"vectorDimension\":64}");
        });

        RagIndexResult result = gateway().index(command());

        assertThat(result.status()).isEqualTo("READY");
        assertThat(calls).hasValue(3);
        assertThat(token).hasValue(properties.getInternalServiceToken());
        assertThat(requestBody.get()).contains("\"processingVersion\":7");
    }

    @Test
    void forwardsCurrentRequestIdToRagService() {
        AtomicReference<String> requestId = new AtomicReference<>();
        handler.set(exchange -> {
            requestId.set(exchange.getRequestHeaders().getFirst(RequestIdFilter.HEADER));
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, "{\"answer\":\"回答 [1]\",\"refusal\":false,\"model\":\"glm-test\","
                    + "\"citations\":[{\"number\":1,\"chunkId\":\"" + UUID.randomUUID() + "\","
                    + "\"documentId\":\"" + documentId + "\",\"documentName\":\"chapter.pdf\","
                    + "\"location\":\"第 1 页\",\"excerpt\":\"真实原文\"}]}");
        });

        MDC.put(RequestIdFilter.MDC_KEY, "trace-2026-12-11");
        try {
            gateway().answer(qaCommand());
        } finally {
            MDC.remove(RequestIdFilter.MDC_KEY);
        }

        assertThat(requestId).hasValue("trace-2026-12-11");
    }

    @Test
    void omitsRequestIdHeaderWhenNoTraceIsActive() {
        AtomicReference<String> requestId = new AtomicReference<>();
        handler.set(exchange -> {
            requestId.set(exchange.getRequestHeaders().getFirst(RequestIdFilter.HEADER));
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, "{\"answer\":\"回答 [1]\",\"refusal\":false,\"model\":\"glm-test\","
                    + "\"citations\":[{\"number\":1,\"chunkId\":\"" + UUID.randomUUID() + "\","
                    + "\"documentId\":\"" + documentId + "\",\"documentName\":\"chapter.pdf\","
                    + "\"location\":\"第 1 页\",\"excerpt\":\"真实原文\"}]}");
        });

        gateway().answer(qaCommand());

        assertThat(requestId.get()).isNull();
    }

    @Test
    void stopsAfterConfiguredAttemptsAndClassifiesReadTimeout() {
        AtomicInteger calls = new AtomicInteger();
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            calls.incrementAndGet();
            try {
                Thread.sleep(250);
                respond(exchange, 200, "{}");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });

        assertThatThrownBy(() -> gateway().index(command()))
                .isInstanceOfSatisfying(RagServiceException.class, exception -> {
                    assertThat(exception.isTimeout())
                            .as("safeMessage=%s, cause=%s", exception.getSafeMessage(), exception.getCause())
                            .isTrue();
                    assertThat(exception.getSafeMessage()).contains("超时");
                });
        assertThat(calls).hasValue(3);
    }

    @Test
    void doesNotRetryPermanentDocumentValidationFailure() {
        AtomicInteger calls = new AtomicInteger();
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            calls.incrementAndGet();
            respond(exchange, 422, "{\"detail\":\"No text\"}");
        });

        assertThatThrownBy(() -> gateway().index(command()))
                .isInstanceOfSatisfying(RagServiceException.class, exception ->
                        assertThat(exception.isRetryable()).isFalse());
        assertThat(calls).hasValue(1);
    }

    @Test
    void mapsModelConflictToSafeActionableMessage() {
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 422, "{\"code\":\"EMBEDDING_MODEL_CONFLICT\","
                    + "\"message\":\"internal details must not leak\"}");
        });

        assertThatThrownBy(() -> gateway().index(command()))
                .isInstanceOfSatisfying(RagServiceException.class, exception -> {
                    assertThat(exception.getSafeMessage()).contains("模型配置不一致");
                    assertThat(exception.getSafeMessage()).doesNotContain("internal details");
                    assertThat(exception.isRetryable()).isFalse();
                });
    }

    @Test
    void mapsStoragePathErrorToDedicatedMessage() {
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 422, "{\"code\":\"STORAGE_PATH_INVALID\","
                    + "\"message\":\"资料文件路径超出允许范围\"}");
        });

        assertThatThrownBy(() -> gateway().index(command()))
                .isInstanceOfSatisfying(RagServiceException.class, exception -> {
                    assertThat(exception.getSafeMessage()).contains("存储目录");
                    assertThat(exception.isRetryable()).isFalse();
                });
    }

    @Test
    void doesNotRetryWhenRagServiceMarksTheFailureAsNotRetryable() {
        AtomicInteger calls = new AtomicInteger();
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            calls.incrementAndGet();
            respond(exchange, 503, "{\"code\":\"EMBEDDING_UPSTREAM_ERROR\",\"retryable\":false,"
                    + "\"message\":\"Embedding 服务触发限流，请稍后重试\"}");
        });

        assertThatThrownBy(() -> gateway().index(command()))
                .isInstanceOfSatisfying(RagServiceException.class, exception ->
                        assertThat(exception.isRetryable()).isFalse());
        assertThat(calls).hasValue(1);
    }

    @Test
    void acceptsRefusalWithoutModelName() {
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, "{\"answer\":\"未在当前课程资料中找到足够依据\",\"refusal\":true,"
                    + "\"model\":null,\"citations\":[]}");
        });

        RagQaResult result = gateway().answer(qaCommand());

        assertThat(result.refusal()).isTrue();
        assertThat(result.model()).isNull();
    }

    @Test
    void rejectsReadyResultWithoutRealChunksOrVectorDimension() {
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, "{\"documentId\":\"" + documentId + "\",\"status\":\"READY\","
                    + "\"chunkCount\":0,\"embeddingModel\":\"hashing-local-v1\","
                    + "\"vectorDimension\":0}");
        });

        assertThatThrownBy(() -> gateway().index(command()))
                .isInstanceOfSatisfying(RagServiceException.class, exception ->
                        assertThat(exception.getSafeMessage()).contains("无效的建库结果"));
    }

    @Test
    void deleteUsesSameIdempotentRetryContract() {
        AtomicInteger calls = new AtomicInteger();
        handler.set(exchange -> {
            assertThat(exchange.getRequestMethod()).isEqualTo("DELETE");
            calls.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });

        gateway().deleteIndex(documentId);

        assertThat(calls).hasValue(1);
    }

    @Test
    void answerSendsReadyWhitelistAndDoesNotRetryGeneration() {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> requestBody = new AtomicReference<>();
        handler.set(exchange -> {
            calls.incrementAndGet();
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"answer\":\"回答 [1]\",\"refusal\":false,\"model\":\"glm-test\","
                    + "\"citations\":[{\"number\":1,\"chunkId\":\"" + UUID.randomUUID() + "\","
                    + "\"documentId\":\"" + documentId + "\",\"documentName\":\"chapter.pdf\","
                    + "\"location\":\"第 1 页\",\"excerpt\":\"真实原文\"}]}");
        });

        RagQaResult result = gateway().answer(qaCommand());

        assertThat(result.citations()).hasSize(1);
        assertThat(requestBody.get()).contains("\"readyDocumentIds\":[\"" + documentId + "\"]");
        assertThat(requestBody.get()).contains("\"role\":\"USER\"");
        assertThat(calls).hasValue(1);
    }

    @Test
    void answerRejectsCitationOutsideReadyWhitelist() {
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, "{\"answer\":\"回答 [1]\",\"refusal\":false,\"model\":\"glm-test\","
                    + "\"citations\":[{\"number\":1,\"chunkId\":\"" + UUID.randomUUID() + "\","
                    + "\"documentId\":\"" + UUID.randomUUID() + "\",\"documentName\":\"other.pdf\","
                    + "\"location\":\"第 1 页\",\"excerpt\":\"越界原文\"}]}");
        });

        assertThatThrownBy(() -> gateway().answer(qaCommand()))
                .isInstanceOfSatisfying(RagServiceException.class, exception ->
                        assertThat(exception.getSafeMessage()).contains("越界"));
    }

    @Test
    void answerDoesNotRetryServerFailureAtBackendLayer() {
        AtomicInteger calls = new AtomicInteger();
        handler.set(exchange -> {
            exchange.getRequestBody().readAllBytes();
            calls.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });

        assertThatThrownBy(() -> gateway().answer(qaCommand()))
                .isInstanceOf(RagServiceException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void readsIndexStatesWithInternalToken() {
        AtomicReference<String> token = new AtomicReference<>();
        handler.set(exchange -> {
            token.set(exchange.getRequestHeaders().getFirst(HttpRagGateway.INTERNAL_TOKEN_HEADER));
            respond(exchange, 200, "{\"truncated\":false,\"states\":[{\"documentId\":\"" + documentId + "\","
                    + "\"courseId\":\"" + UUID.randomUUID() + "\",\"processingVersion\":2,"
                    + "\"embeddingModel\":\"hashing-local-v1\",\"vectorDimension\":64,"
                    + "\"chunkCount\":5,\"storedChunkCount\":4}]}");
        });

        RagIndexStates states = gateway().indexStates();

        assertThat(token).hasValue(properties.getInternalServiceToken());
        assertThat(states.truncated()).isFalse();
        assertThat(states.states()).singleElement().satisfies(state -> {
            assertThat(state.documentId()).isEqualTo(documentId);
            assertThat(state.processingVersion()).isEqualTo(2);
            assertThat(state.chunkCount()).isEqualTo(5);
            assertThat(state.storedChunkCount()).isEqualTo(4);
        });
    }

    private RagQaCommand qaCommand() {
        return new RagQaCommand(UUID.randomUUID(), "什么是进程？",
                java.util.List.of(new RagHistoryMessage("USER", "之前的问题")), java.util.List.of(documentId));
    }

    private HttpRagGateway gateway() {
        return new HttpRagGateway(properties, RestClient.builder());
    }

    private RagIndexCommand command() {
        return new RagIndexCommand(UUID.randomUUID(), documentId, "/internal/chapter.pdf", "chapter.pdf",
                "a".repeat(64), "hashing-local-v1", 7);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
