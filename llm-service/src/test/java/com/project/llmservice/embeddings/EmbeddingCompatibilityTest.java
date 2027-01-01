package com.project.llmservice.embeddings;

import com.project.llmservice.embeddings.impl.OllamaEmbeddingModelProvider;
import com.project.llmservice.exception.ProviderException;
import com.project.llmservice.properties.OllamaProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.embedding.EmbeddingModel;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmbeddingCompatibilityTest {
    private static final String DIGEST = "a".repeat(64);
    private volatile String inventory = inventory(DIGEST);
    private final EmbeddingModel model = mock(EmbeddingModel.class);
    private HttpServer server;
    private EmbeddingIdentity identity;
    private OllamaEmbeddingModelProvider provider;

    private static String inventory(String digest) {
        return """
                {"models":[{"name":"nomic-embed-text:latest","digest":"%s","size":123}]}
                """.formatted(digest);
    }

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> {
            try (exchange) {
                byte[] bytes = inventory.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        var properties = new OllamaProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getEmbedding().getOptions().setModel("nomic-embed-text");
        identity = new EmbeddingIdentity(properties);
        provider = new OllamaEmbeddingModelProvider(model, identity, Duration.ofSeconds(5));
    }

    @AfterEach
    void stop() {
        provider.shutdown();
        server.stop(0);
    }

    @Test
    void stampsModelAndDigestWithoutChangingSourceMetadata() {
        var source = Map.of("sourceDocumentId", "a.md", "embeddingDigest", "old");
        var stamped = identity.stamp(source);
        assertEquals("a.md", stamped.get("sourceDocumentId"));
        assertEquals("nomic-embed-text:latest", stamped.get("embeddingModel"));
        assertEquals(DIGEST, stamped.get("embeddingDigest"));
        assertEquals("old", source.get("embeddingDigest"));
    }

    @Test
    void changedDigestDuringInferenceDiscardsResult() {
        when(model.embed("test")).thenAnswer(call -> {
            inventory = inventory("b".repeat(64));
            return new float[]{1};
        });
        assertThrows(ProviderException.class, () -> provider.embed("test"));
        assertEquals(DIGEST, identity.digest());
        verify(model, times(1)).embed("test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "invalid", "{\"models\":[]}",
            "{\"models\":[{\"name\":\"nomic-embed-text:latest\",\"digest\":\"short\"}]}"})
    void noInferenceWithoutValidIdentity(String input) {
        inventory = input;
        assertThrows(ProviderException.class, () -> provider.embed("test"));
        verifyNoInteractions(model);
    }

    @Test
    void timeoutCancelsWorkAndDoesNotRetry() throws Exception {
        identity.digest();
        provider.shutdown();
        provider = new OllamaEmbeddingModelProvider(model, identity, Duration.ofMillis(250));
        var interrupted = new CountDownLatch(1);
        when(model.embed("stall")).thenAnswer(call -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ex) {
                interrupted.countDown();
                throw ex;
            }
            return new float[]{1};
        });
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            var error = assertThrows(ProviderException.class, () -> provider.embed("stall"));
            assertEquals("Embedding deadline exceeded", error.getMessage());
        });
        assertTrue(interrupted.await(1, TimeUnit.SECONDS));
        verify(model, times(1)).embed("stall");
        when(model.embed("next")).thenReturn(new float[]{1});
        assertArrayEquals(new float[]{1}, provider.embed("next"));
    }

    @Test
    void rejectsInvalidTimeout() {
        assertThrows(IllegalArgumentException.class,
                () -> new OllamaEmbeddingModelProvider(model, identity, Duration.ZERO));
    }

    @Test
    void embeddingChecksIsUsableMatchesRequireUsable() {
        assertFalse(EmbeddingChecks.isUsable(null));
        assertFalse(EmbeddingChecks.isUsable(new float[0]));
        assertFalse(EmbeddingChecks.isUsable(new float[]{0f, -0.0f}));
        assertFalse(EmbeddingChecks.isUsable(new float[]{Float.NaN, 1f}));
        assertFalse(EmbeddingChecks.isUsable(new float[]{Float.POSITIVE_INFINITY}));
        assertTrue(EmbeddingChecks.isUsable(new float[]{Float.MIN_VALUE}));
        assertTrue(EmbeddingChecks.isUsable(new float[]{0.2f, -0.5f}));
    }
}
