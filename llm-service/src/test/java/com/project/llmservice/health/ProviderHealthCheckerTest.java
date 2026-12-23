package com.project.llmservice.health;

import com.project.llmservice.properties.OllamaProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ProviderHealthCheckerTest {
    private static final String BOTH = """
            {"models":[{"name":"phi3:mini"},{"name":"nomic-embed-text:latest"}]}
            """;
    private HttpServer server;
    private ProviderHealthChecker checker;
    private final AtomicInteger calls = new AtomicInteger();
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile String inventory = BOTH;
    private volatile int status = 200;
    private volatile boolean stall;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            try (exchange) {
                if (stall) {
                    release.await(5, TimeUnit.SECONDS);
                    return;
                }
                String body = switch (exchange.getRequestURI().getPath()) {
                    case "/api/tags" -> inventory;
                    case "/api/ps" -> "{\"models\":[{\"name\":\"phi3:mini\"}]}";
                    default -> throw new AssertionError("Probe must not run inference");
                };
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var properties = new OllamaProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getChat().getOptions().setModel("phi3:mini");
        properties.getEmbedding().getOptions().setModel("nomic-embed-text");
        checker = new ProviderHealthChecker(properties);
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) server.stop(0);
    }

    @Test
    void checksInstallationSeparatelyFromResidency() {
        assertTrue(checker.isHealthy());
        assertEquals(1, calls.get());
        assertTrue(checker.isChatModelLoaded());
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "invalid", "{\"models\":[]}", "{\"models\":[null]}",
            "{\"models\":[{\"name\":\"phi3:mini\"}]}",
            "{\"models\":[{\"name\":\"nomic-embed-text:latest\"}]}"})
    void missingModelsOrMalformedInventoryFailUntilRecovered(String body) {
        inventory = body;
        assertFalse(checker.isHealthy());
        inventory = BOTH;
        assertTrue(checker.isHealthy());
    }

    @Test
    void providerErrorDoesNotRetry() {
        status = 503;
        assertFalse(checker.isHealthy());
        assertEquals(1, calls.get());
    }

    @Test
    void stalledProbeTimesOutWithoutRetry() {
        stall = true;
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> assertFalse(checker.isHealthy()));
        assertEquals(1, calls.get());
    }

    @Test
    void stoppedServerIsUnavailable() {
        server.stop(0);
        server = null;
        assertFalse(checker.isHealthy());
    }
}
