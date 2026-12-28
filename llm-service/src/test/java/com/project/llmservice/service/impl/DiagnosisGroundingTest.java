package com.project.llmservice.service.impl;

import com.project.llmservice.dto.response.LlmAnalysisResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DiagnosisGroundingTest {
    @Test
    void blocksInventedPortExceptionAndDestructiveAdvice() {
        var response = DiagnosisGrounding.apply("Spring Boot failed to start",
                new LlmAnalysisResponse("BeanCreationException", "Port 8080 occupied", "HIGH", "Terminate the process"));
        assertFalse(response.getSummary().contains("Exception"));
        assertEquals(DiagnosisGrounding.UNKNOWN, response.getRootCause());
        assertEquals(DiagnosisGrounding.CHECK, response.getRecommendation());
        assertEquals("HIGH", response.getSeverity());
    }

    @Test
    void badGatewayDoesNotProveTimeoutOrAnInfrastructureDependency() {
        var response = DiagnosisGrounding.apply("Nginx bad gateway",
                new LlmAnalysisResponse("Upstream timed out", "Network timeout", "HIGH", "Check Redis"));
        assertFalse(response.getSummary().contains("timed out"));
        assertEquals(DiagnosisGrounding.UNKNOWN, response.getRootCause());
        assertEquals(DiagnosisGrounding.CHECK, response.getRecommendation());
    }

    @Test
    void doesNotAssumePoolerOrServiceImpactOrSuggestChangingSettings() {
        for (var suggestion : java.util.List.of("Check PgBouncer", "Increase the connection limit")) {
            var response = DiagnosisGrounding.apply("PostgreSQL connection limit reached",
                    new LlmAnalysisResponse("Service disruption", "Pool exhausted", "HIGH", suggestion));
            assertEquals(DiagnosisGrounding.CHECK, response.getRecommendation());
            assertFalse(response.getSummary().contains("disruption"));
        }
    }

    @Test
    void preservesExplicitEvidenceAndReadOnlyGuidance() {
        var response = new LlmAnalysisResponse("Port 8080 busy", "address already in use", "HIGH", "Check port 8080");
        assertEquals(response, DiagnosisGrounding.apply("Port 8080 busy because address already in use", response));
    }
}
