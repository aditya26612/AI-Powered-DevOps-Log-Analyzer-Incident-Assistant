package com.project.llmservice.provider.impl;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.project.llmservice.exception.ProviderException;
import com.project.llmservice.properties.OllamaProperties;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.api.OllamaOptions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class OllamaProviderImplTest {

    private ChatClient chatClient;

    private ChatClient.ChatClientRequestSpec requestSpec;

    private ChatClient.CallResponseSpec responseSpec;

    private OllamaProviderImpl provider;

    @BeforeEach
    void setUp() {

        chatClient = mock(ChatClient.class);
        requestSpec = mock(ChatClient.ChatClientRequestSpec.class);
        responseSpec = mock(ChatClient.CallResponseSpec.class);

        provider = new OllamaProviderImpl(chatClient);
    }

    @Test
    void debugLogsExcludePromptAndResponse() {
        Logger logger = (Logger) LoggerFactory.getLogger(OllamaProviderImpl.class);
        Level previous = logger.getLevel();
        var capture = new ListAppender<ILoggingEvent>();
        capture.start();
        logger.addAppender(capture);
        try {
            logger.setLevel(Level.DEBUG);
            when(chatClient.prompt("private-input")).thenReturn(requestSpec);
            when(requestSpec.call()).thenReturn(responseSpec);
            when(responseSpec.content()).thenReturn("private-output");
            assertEquals("private-output", provider.generate("private-input"));
            assertFalse(capture.list.stream().anyMatch(event -> event.getFormattedMessage().contains("private-")));
        } finally {
            logger.detachAppender(capture);
            capture.stop();
            logger.setLevel(previous);
        }
    }

    @Test
    void shouldGenerateResponseSuccessfully() {

        String prompt = "Analyze this log";
        String expectedResponse = "Database connection failed.";

        when(chatClient.prompt(prompt))
                .thenReturn(requestSpec);

        when(requestSpec.call())
                .thenReturn(responseSpec);

        when(responseSpec.content())
                .thenReturn(expectedResponse);

        String actualResponse = provider.generate(prompt);

        assertEquals(expectedResponse, actualResponse);

        verify(chatClient).prompt(prompt);
        verify(requestSpec).call();
        verify(responseSpec).content();
    }

    @Test
    void shouldThrowProviderExceptionWhenPromptIsNull() {

        ProviderException exception = assertThrows(
                ProviderException.class,
                () -> provider.generate(null)
        );

        assertEquals(
                "Prompt must not be null or empty",
                exception.getMessage()
        );

        verifyNoInteractions(chatClient);
    }

    @Test
    void shouldThrowProviderExceptionWhenPromptIsBlank() {

        ProviderException exception = assertThrows(
                ProviderException.class,
                () -> provider.generate("   ")
        );

        assertEquals(
                "Prompt must not be null or empty",
                exception.getMessage()
        );

        verifyNoInteractions(chatClient);
    }

    @Test
    void shouldThrowProviderExceptionWhenOllamaFails() {

        String prompt = "Analyze this log";

        when(chatClient.prompt(prompt))
                .thenReturn(requestSpec);

        when(requestSpec.call())
                .thenThrow(new RuntimeException("Connection refused"));

        ProviderException exception = assertThrows(
                ProviderException.class,
                () -> provider.generate(prompt)
        );

        assertEquals(
                "Failed to communicate with Ollama provider",
                exception.getMessage()
        );

        assertEquals(
                "Connection refused",
                exception.getCause().getMessage()
        );
    }

    @Test
    void shouldThrowProviderExceptionWhenResponseIsEmpty() {

        String prompt = "Analyze this log";

        when(chatClient.prompt(prompt))
                .thenReturn(requestSpec);

        when(requestSpec.call())
                .thenReturn(responseSpec);

        when(responseSpec.content())
                .thenReturn("");

        ProviderException exception = assertThrows(
                ProviderException.class,
                () -> provider.generate(prompt)
        );

        assertEquals(
                "LLM provider returned an empty response",
                exception.getMessage()
        );
    }

    @Test
    void structuredCallsUseDefaultGenerationParametersWhenUnset() {
        stubStructuredCall("{\"evidence\":\"e\",\"summary\":\"s\",\"rootCause\":\"r\",\"severity\":\"LOW\"}");

        provider.generateDiagnosis("diagnose");
        provider.generateRecommendation("recommend");

        ArgumentCaptor<OllamaOptions> options = ArgumentCaptor.forClass(OllamaOptions.class);
        verify(requestSpec, times(2)).options(options.capture());
        for (OllamaOptions captured : options.getAllValues()) {
            assertEquals(0.2, captured.getTemperature());
            assertEquals(192, captured.getNumPredict());
            assertFalse(captured.getFormat() == null);
        }
    }

    @Test
    void structuredCallsHonorConfiguredTemperatureAndNumPredict() {
        OllamaProperties properties = new OllamaProperties();
        properties.getChat().getOptions().setTemperature(0.0);
        properties.getChat().getOptions().setNumPredict(256);
        OllamaProviderImpl configured = new OllamaProviderImpl(chatClient, properties);
        stubStructuredCall("{\"recommendation\":\"Check pool usage.\"}");

        configured.generateDiagnosis("diagnose");
        configured.generateRecommendation("recommend");

        ArgumentCaptor<OllamaOptions> options = ArgumentCaptor.forClass(OllamaOptions.class);
        verify(requestSpec, times(2)).options(options.capture());
        for (OllamaOptions captured : options.getAllValues()) {
            assertEquals(0.0, captured.getTemperature());
            assertEquals(256, captured.getNumPredict());
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.1, 2.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void rejectsOutOfRangeTemperature(double invalid) {
        OllamaProperties properties = new OllamaProperties();
        properties.getChat().getOptions().setTemperature(invalid);
        assertThrows(IllegalArgumentException.class, () -> new OllamaProviderImpl(chatClient, properties));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 4097})
    void rejectsOutOfRangeNumPredict(int invalid) {
        OllamaProperties properties = new OllamaProperties();
        properties.getChat().getOptions().setNumPredict(invalid);
        assertThrows(IllegalArgumentException.class, () -> new OllamaProviderImpl(chatClient, properties));
    }

    private void stubStructuredCall(String content) {
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.system(anyString())).thenReturn(requestSpec);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.options(any(OllamaOptions.class))).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(responseSpec);
        when(responseSpec.content()).thenReturn(content);
    }
}