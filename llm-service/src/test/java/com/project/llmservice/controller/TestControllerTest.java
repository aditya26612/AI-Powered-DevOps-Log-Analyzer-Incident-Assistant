package com.project.llmservice.controller;

import com.project.llmservice.service.TestLlmService;
import com.project.llmservice.exception.LlmException;
import com.project.llmservice.exception.PromptTemplateNotFoundException;
import com.project.llmservice.exception.PromptValidationException;
import com.project.llmservice.exception.ValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = TestController.class, properties = "INTERNAL_API_KEY=" + TestControllerTest.FIXTURE)
class TestControllerTest {
    static final String FIXTURE = "local-mvc-fixture-only";
    private static final String HEADER = "X-Internal-Api-Key";
    private static final String MARKER = "private-diagnostic-marker";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private TestLlmService testLlmService;

    @Test
    void shouldReturnLlmConnectionResult() throws Exception {

        when(testLlmService.testConnection())
                .thenReturn("READY");

        mockMvc.perform(
                        get("/test").header(HEADER, FIXTURE)
                )
                .andExpect(status().isOk())
                .andExpect(content().string("READY"));
    }

    @Test
    void rejectsMissingInvalidAndDuplicateHeadersBeforeInference() throws Exception {
        for (String[] values : new String[][] {{}, {MARKER}, {FIXTURE, FIXTURE}}) {
            var request = get("/test");
            for (String value : values) {
                request.header(HEADER, value);
            }
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                    .andExpect(jsonPath("$.message").value("Internal authentication required."))
                    .andExpect(jsonPath("$.timestamp").exists())
                    .andExpect(content().string(not(containsString(MARKER))))
                    .andExpect(content().string(not(containsString(FIXTURE))));
        }
        verifyNoInteractions(testLlmService);
    }

    @Test
    void preservesMethodNotAllowedForAuthenticatedRequests() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/test").header(HEADER, FIXTURE))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().exists("Allow"));
        verifyNoInteractions(testLlmService);
    }

    static Stream<Arguments> failures() {
        return Stream.of(
                Arguments.of(new PromptTemplateNotFoundException(MARKER), 500, "PROMPT_TEMPLATE_NOT_FOUND"),
                Arguments.of(new PromptValidationException(MARKER), 500, "PROMPT_ERROR"),
                Arguments.of(new ValidationException(MARKER), 400, "VALIDATION_ERROR"),
                Arguments.of(new LlmException(MARKER), 500, "LLM_ERROR"),
                Arguments.of(new IllegalStateException(MARKER), 500, "INTERNAL_ERROR"));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void sanitizesFailure(RuntimeException failure, int statusCode, String code) throws Exception {
        when(testLlmService.testConnection()).thenThrow(failure);
        mockMvc.perform(get("/test").header(HEADER, FIXTURE))
                .andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(content().string(not(containsString(MARKER))));
    }
}
