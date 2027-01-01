package com.project.llmservice.rag;

import lombok.Builder;
import lombok.Getter;

import java.util.Map;

@Getter
public class KnowledgeDocument {

    private final String id;

    private final String content;

    private final Map<String, String> metadata;

    @Builder
    private KnowledgeDocument(String id, String content, Map<String, String> metadata) {
        this.id = id;
        this.content = content;
        this.metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public static String normalizeLineEndings(String content) {
        if (content == null || content.indexOf('\r') < 0) {
            return content;
        }
        return content.replace("\r\n", "\n").replace('\r', '\n');
    }

    public KnowledgeDocument canonicalizeContent() {
        String normalized = normalizeLineEndings(content);
        if (normalized == null ? content == null : normalized.equals(content)) {
            return this;
        }
        return KnowledgeDocument.builder()
                .id(id)
                .content(normalized)
                .metadata(metadata)
                .build();
    }

    // This type also represents chunks. Validate whole documents at the source boundary.
    static void validateSourceId(String id) {
        if (id == null || id.isBlank() || !id.equals(id.strip())) {
            throw new IllegalArgumentException("Invalid knowledge document ID");
        }
    }

    void validateSource() {
        validateSourceId(id);
        if (content == null || content.isBlank() || content.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid knowledge document content: " + id);
        }
    }
}
