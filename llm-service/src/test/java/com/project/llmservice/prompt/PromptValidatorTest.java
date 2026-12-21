package com.project.llmservice.prompt;

import com.project.llmservice.exception.PromptValidationException;
import com.project.llmservice.properties.PromptProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class PromptValidatorTest {

    private final PromptValidator validator = new PromptValidator(new PromptProperties());

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\n\t"})
    void rejectsMissingTemplateOrCoreField(String missing) {
        var context = PromptContext.builder().timestamp("now").level("INFO").serviceName("app").message("ok");
        assertThrows(PromptValidationException.class, () -> validator.validateInputs(missing, context.build()));
        assertThrows(PromptValidationException.class, () -> validator.validateInputs("template", context.message(missing).build()));
        assertThrows(PromptValidationException.class, () -> validator.validateInputs("template", context.message("ok").level(missing).build()));
        assertThrows(PromptValidationException.class, () -> validator.validateInputs("template", context.level("INFO").timestamp(missing).build()));
        assertThrows(PromptValidationException.class, () -> validator.validateInputs("template", context.timestamp("now").serviceName(missing).build()));
    }

    @Test
    void rejectsNullContext() {
        assertThrows(PromptValidationException.class, () -> validator.validateInputs("template", null));
    }

    @Test
    void defaultLimitIsInclusive() {
        assertDoesNotThrow(() -> validator.checkLength(32_768));
        assertThrows(PromptValidationException.class, () -> validator.checkLength(32_769));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidConfiguration(int limit) {
        PromptProperties properties = new PromptProperties();
        properties.setMaxContextLength(limit);
        assertThrows(IllegalArgumentException.class, () -> new PromptValidator(properties));
    }
}
