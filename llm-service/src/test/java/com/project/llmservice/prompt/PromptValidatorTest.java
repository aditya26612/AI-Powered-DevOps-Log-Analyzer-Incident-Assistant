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

    @Test
    void rejectsNullContext() {
        assertThrows(PromptValidationException.class, () -> validator.validateInputs("template", null));
    }
}
