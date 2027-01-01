package com.project.llmservice.rag;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Component
public class ResourceDocumentLoader implements DocumentLoader {

    private static final String KNOWLEDGE_PATH = "classpath*:knowledge/**/*.md";
    static final int MAX_DOCUMENTS = 512;
    static final int MAX_DOCUMENT_BYTES = 1024 * 1024;
    static final int MAX_TOTAL_BYTES = 8 * MAX_DOCUMENT_BYTES;

    private final PathMatchingResourcePatternResolver resolver =
            new PathMatchingResourcePatternResolver();

    @Override
    public List<KnowledgeDocument> load() {
        try {
            return loadResources(resolver.getResources(KNOWLEDGE_PATH));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load knowledge documents", e);
        }
    }

    public static List<KnowledgeDocument> loadResources(Resource... resources) throws IOException {
        if (resources.length == 0 || resources.length > MAX_DOCUMENTS) {
            throw new IllegalStateException("Invalid knowledge document count");
        }

        // Filenames are persisted source IDs. Reject collisions before opening any streams.
        var ordered = new TreeMap<String, Resource>();
        for (Resource resource : resources) {
            String id = resource == null ? null : resource.getFilename();
            KnowledgeDocument.validateSourceId(id);
            if (ordered.putIfAbsent(id, resource) != null) {
                throw new IllegalArgumentException("Duplicate knowledge document ID: " + id);
            }
        }

        var documents = new ArrayList<KnowledgeDocument>(ordered.size());
        int remaining = MAX_TOTAL_BYTES;
        for (var entry : ordered.entrySet()) {
            String id = entry.getKey();
            int limit = Math.min(MAX_DOCUMENT_BYTES, remaining);
            byte[] bytes;
            try (var stream = entry.getValue().getInputStream()) {
                // Count actual bytes, including for resources without a reliable content length.
                bytes = stream.readNBytes(limit + 1);
            }
            if (bytes.length > limit) {
                throw new IllegalStateException("Knowledge size limit exceeded at " + id);
            }
            remaining -= bytes.length;
            String content = KnowledgeDocument.normalizeLineEndings(
                    StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            KnowledgeDocument document = KnowledgeDocument.builder()
                    .id(id).content(content).metadata(Map.of("source", id)).build();
            document.validateSource();
            documents.add(document);
        }
        return List.copyOf(documents);
    }
}
