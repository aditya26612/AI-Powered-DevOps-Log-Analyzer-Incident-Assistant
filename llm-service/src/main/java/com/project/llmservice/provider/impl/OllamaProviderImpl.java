package com.project.llmservice.provider.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.llmservice.exception.ProviderException;
import com.project.llmservice.properties.OllamaProperties;
import com.project.llmservice.provider.OllamaProvider;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.api.OllamaOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class OllamaProviderImpl implements OllamaProvider {

    static final double DEFAULT_TEMPERATURE = 0.2;
    static final int DEFAULT_NUM_PREDICT = 192;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonNode DIAGNOSIS_SCHEMA = buildDiagnosisSchema();
    private static final JsonNode ADVICE_SCHEMA = buildAdviceSchema();

    private final ChatClient chatClient;
    private final double temperature;
    private final int numPredict;

    public OllamaProviderImpl(ChatClient chatClient) {
        this(chatClient, null);
    }

    @Autowired
    public OllamaProviderImpl(ChatClient chatClient, OllamaProperties properties) {
        this.chatClient = chatClient;
        OllamaProperties.Model.Options options = (properties != null && properties.getChat() != null)
                ? properties.getChat().getOptions()
                : null;
        this.temperature = resolveTemperature(options == null ? null : options.getTemperature());
        this.numPredict = resolveNumPredict(options == null ? null : options.getNumPredict());
    }

    @Override
    public String generate(String prompt) {
        return call(prompt, null);
    }

    public String generateDiagnosis(String prompt) {
        return call(prompt, DIAGNOSIS_SCHEMA);
    }

    public String generateRecommendation(String prompt) {
        return call(prompt, ADVICE_SCHEMA);
    }

    private String call(String prompt, JsonNode schema) {
        if (prompt == null || prompt.isBlank()) {
            throw new ProviderException("Prompt must not be null or empty");
        }
        try {
            var spec = (schema == null)
                    ? chatClient.prompt(prompt)
                    : chatClient.prompt()
                            .system(com.project.llmservice.prompt.PromptBuilder.SYSTEM)
                            .user(prompt)
                            .options(OllamaOptions.builder()
                                    .temperature(temperature)
                                    .numPredict(numPredict)
                                    .format(schema)
                                    .build());
            String response = spec.call().content();
            if (response == null || response.isBlank()) {
                throw new ProviderException("LLM provider returned an empty response");
            }
            return response;
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("Failed to communicate with Ollama provider", e);
        }
    }

    private static double resolveTemperature(Double configured) {
        double value = configured == null ? DEFAULT_TEMPERATURE : configured;
        if (!Double.isFinite(value)
                || value < OllamaProperties.MIN_TEMPERATURE
                || value > OllamaProperties.MAX_TEMPERATURE) {
            throw new IllegalArgumentException(
                    "spring.ai.ollama.chat.options.temperature must be finite and between 0.0 and 2.0");
        }
        return value;
    }

    private static int resolveNumPredict(Integer configured) {
        int value = configured == null ? DEFAULT_NUM_PREDICT : configured;
        if (value < OllamaProperties.MIN_NUM_PREDICT || value > OllamaProperties.MAX_NUM_PREDICT) {
            throw new IllegalArgumentException(
                    "spring.ai.ollama.chat.options.num-predict must be between 1 and 4096");
        }
        return value;
    }

    private static JsonNode buildDiagnosisSchema() {
        try {
            return MAPPER.readTree("""
                    {
                      "type": "object",
                      "properties": {
                        "evidence": {"type": "string", "minLength": 1},
                        "summary": {"type": "string", "minLength": 1},
                        "rootCause": {"type": "string", "minLength": 1},
                        "severity": {"type": "string", "enum": ["LOW", "MEDIUM", "HIGH", "CRITICAL"]}
                      },
                      "additionalProperties": false,
                      "required": ["evidence", "summary", "rootCause", "severity"]
                    }
                    """);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static JsonNode buildAdviceSchema() {
        return MAPPER.valueToTree(Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("recommendation"),
                "properties", Map.of("recommendation", Map.of("type", "string", "minLength", 1))));
    }
}
