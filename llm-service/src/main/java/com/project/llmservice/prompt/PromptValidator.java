package com.project.llmservice.prompt;

import com.project.llmservice.exception.PromptValidationException;
import com.project.llmservice.properties.PromptProperties;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class PromptValidator {

    private static final Set<String> REQUIRED = Set.of("timestamp", "level", "serviceName", "message");
    private final int maxLength;

    public PromptValidator(PromptProperties properties) {
        Integer configured = properties.getMaxContextLength();
        // Limit the entire rendered prompt in Java UTF-16 units, including instructions.
        maxLength = configured == null ? 32_768 : configured;
        if (maxLength <= 0) {
            throw new IllegalArgumentException("llm.prompt.max-context-length must be positive.");
        }
    }

    void validateInputs(String template, PromptContext context) {
        if (blank(template)) {
            throw new PromptValidationException("Missing prompt template.");
        }
        if (context == null || blank(context.getTimestamp()) || blank(context.getLevel())
                || blank(context.getServiceName()) || blank(context.getMessage())) {
            throw new PromptValidationException("Missing required log field.");
        }
    }

    void validateRequiredVariables(Set<String> used) {
        if (!used.containsAll(REQUIRED)) {
            throw new PromptValidationException("Missing required prompt variable.");
        }
    }

    void checkLength(long length) {
        if (length > maxLength) {
            throw new PromptValidationException("Prompt exceeds configured length.");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
