package com.project.llmservice.rag;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KnowledgeDocumentTest {

    @Test
    void shouldBuildKnowledgeDocumentSuccessfully() {

        Map<String, String> metadata = Map.of(
                "source", "runbook",
                "service", "payment-service"
        );

        KnowledgeDocument document =
                KnowledgeDocument.builder()
                        .id("doc-001")
                        .content("Database connection troubleshooting")
                        .metadata(metadata)
                        .build();

        assertEquals("doc-001", document.getId());
        assertEquals(
                "Database connection troubleshooting",
                document.getContent()
        );
        assertEquals(metadata, document.getMetadata());
    }

    @Test
    void snapshotsMetadataAndPreventsMutation() {
        var metadata = new HashMap<>(Map.of("source", "first.md"));
        var doc = KnowledgeDocument.builder().id("first.md").content("text").metadata(metadata).build();
        metadata.clear();
        assertEquals("first.md", doc.getMetadata().get("source"));
        assertThrows(UnsupportedOperationException.class, () -> doc.getMetadata().clear());
    }
}
