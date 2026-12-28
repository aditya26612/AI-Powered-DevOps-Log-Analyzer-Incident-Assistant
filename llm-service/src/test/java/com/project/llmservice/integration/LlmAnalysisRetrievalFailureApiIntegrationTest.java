package com.project.llmservice.integration;

import com.project.llmservice.exception.RetrievalException;
import com.project.llmservice.rag.Retriever;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class LlmAnalysisRetrievalFailureApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean(name = "sharedDiagnosisRetriever")
    private Retriever retriever;

    @MockitoBean
    private com.project.llmservice.provider.OllamaProvider provider;

    @Test
    void diagnosesFromLogWhenRetrievalFails()
            throws Exception {

        when(retriever.retrieveForDiagnosis(anyString(), anyInt()))
                .thenThrow(
                        new RetrievalException(
                                "Knowledge retrieval failed"
                        )
                );

        when(provider.generate(anyString())).thenReturn("""
                {"summary":"Database connection failed","rootCause":"Unverified outage",
                 "severity":"HIGH","recommendation":"Check the database logs"}
                """);
        String request = """
                {
                    "timestamp": "2026-08-27T18:00:00",
                    "level": "ERROR",
                    "service_name": "payment-service",
                    "message": "Database connection failed"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/llm/analyze")
                                .header("X-Internal-Api-Key", "stage02-llm-internal-test-fixture")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(request)
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rootCause").value("The underlying cause is not established by the log."))
                .andExpect(jsonPath("$.summary").value("Database connection failed"));
        org.mockito.Mockito.verify(provider).generate(org.mockito.ArgumentMatchers.argThat(prompt ->
                prompt.contains("LOG_ONLY") && prompt.contains("Database connection failed")
                        && !prompt.contains("Knowledge retrieval failed")));
    }
}