package com.project.llmservice.service.impl;

import com.project.llmservice.health.ProviderHealthChecker;
import com.project.llmservice.dto.response.HealthResponse;
import com.project.llmservice.properties.ApplicationProperties;
import com.project.llmservice.properties.OllamaProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HealthServiceImplTest {

    private ApplicationProperties applicationProperties;
    private OllamaProperties ollamaProperties;

    private HealthServiceImpl healthService;
    private final ProviderHealthChecker checker = mock(ProviderHealthChecker.class);

    @BeforeEach
    void setUp() {

        applicationProperties =
                new ApplicationProperties();

        applicationProperties.setProvider("OLLAMA");

        ollamaProperties =
                new OllamaProperties();

        ollamaProperties.getChat()
                .getOptions()
                .setModel("llama2:latest");

        healthService =
                new HealthServiceImpl(
                        applicationProperties,
                        ollamaProperties, checker
                );
    }

    @Test
    void shouldReturnHealthyResponse() {

        when(checker.isHealthy()).thenReturn(true);
        HealthResponse response =
                healthService.getHealth();

        assertNotNull(response);

        assertEquals("UP", response.getStatus());
        assertEquals(
                "DevInsight LLM Service",
                response.getService()
        );
        assertEquals("1.0.0", response.getVersion());
        assertEquals("OLLAMA", response.getProvider());
        assertEquals(
                "llama2:latest",
                response.getModel()
        );

        assertFalse(response.isModelLoaded());
        assertNotNull(response.getTimestamp());
    }

    @Test
    void unavailableProviderDoesNotTriggerASecondProbe() {
        assertEquals("DOWN", healthService.getHealth().getStatus());
        verify(checker, never()).isChatModelLoaded();
    }

    @Test
    void reportsResidentChatModel() {
        when(checker.isHealthy()).thenReturn(true);
        when(checker.isChatModelLoaded()).thenReturn(true);
        assertTrue(healthService.getHealth().isModelLoaded());
    }
}
