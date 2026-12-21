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
    void substitutesOriginalVariablesOnly() {
        String message = "cost $1 \\path\n${prediction} ${retrievedContext} ${} ${unfinished";
        String runbook = "${message} ${unknown} \u2603";
        when(loader.load(TYPE)).thenReturn(LOG + "|${prediction}|${predictionLabel}"
                + "|${decisionScore}|${modelVersion}|${retrievedContext}");
        assertEquals("now|ERROR|checkout|" + message + "|-1|ANOMALOUS|-0.25|v2|" + runbook,
                builder(1024).build(TYPE, context(message, runbook)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"${}", "${unknown}", "${ message}", "${message", "${${message}}"})
    void rejectsMalformedOrUnknownTemplateVariables(String suffix) {
        when(loader.load(TYPE)).thenReturn(LOG + suffix);
        assertThrows(PromptValidationException.class, () -> builder(100).build(TYPE, context("x", "")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"timestamp", "level", "serviceName", "message"})
    void requiresCoreVariablesEvenWhenDataContainsTheirNames(String name) {
        String token = "${" + name + "}";
        when(loader.load(TYPE)).thenReturn(LOG.replace(token, ""));
        assertThrows(PromptValidationException.class, () -> builder(100).build(TYPE, context(token, "")));
    }

    @Test
    void supportsLogOnlyEvaluationAndRepeatedVariables() {
        when(loader.load(TYPE)).thenReturn(LOG + "|${message}");
        assertEquals("now|ERROR|checkout|ok|ok", builder(100).build(TYPE, context("ok", null)));
    }

    @Test
    void countsInstructionsRepeatedValuesAndRunbookWithoutTruncating() {
        when(loader.load(TYPE)).thenReturn("start " + LOG + "${message}${retrievedContext}!");
        String expected = "start now|ERROR|checkout|xxguide!";
        int limit = expected.length();
        assertEquals(expected, builder(limit).build(TYPE, context("x", "guide")));
        assertThrows(PromptValidationException.class, () -> builder(limit - 1).build(TYPE, context("x", "guide")));
        assertThrows(PromptValidationException.class, () -> builder(limit).build(TYPE, context("x", "a".repeat(500))));
        assertThrows(PromptValidationException.class, () -> builder(limit).build(TYPE, context("x".repeat(500), "")));
    }
}
