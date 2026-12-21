package com.project.llmservice.prompt;

import com.project.llmservice.exception.PromptValidationException;
import com.project.llmservice.properties.PromptProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PromptBuilderTest {

    private static final String LOG = "${timestamp}|${level}|${serviceName}|${message}";
    private static final PromptType TYPE = PromptType.ROOT_CAUSE_ANALYSIS;
    private final PromptTemplateLoader loader = mock(PromptTemplateLoader.class);

    private PromptBuilder builder(int limit) {
        PromptProperties properties = new PromptProperties();
        properties.setMaxContextLength(limit);
        return new PromptBuilder(loader, new PromptValidator(properties));
    }

    private PromptContext context(String message, String runbook) {
        return PromptContext.builder().timestamp("now").level("ERROR").serviceName("checkout")
                .message(message).retrievedContext(runbook).prediction(-1)
                .predictionLabel("ANOMALOUS").decisionScore(-0.25).modelVersion("v2").build();
    }

    @Test
    void supportsLogOnlyEvaluationAndRepeatedVariables() {
        when(loader.load(TYPE)).thenReturn(LOG + "|${message}");
        assertEquals("now|ERROR|checkout|ok|ok", builder(100).build(TYPE, context("ok", null)));
    }
}
