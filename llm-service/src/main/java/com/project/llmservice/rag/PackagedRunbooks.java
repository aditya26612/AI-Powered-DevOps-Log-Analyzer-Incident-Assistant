package com.project.llmservice.rag;

import com.project.llmservice.rag.splitter.DocumentSplitter;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** One immutable release snapshot shared by dense search and the final prompt guard. */
@Component
public final class PackagedRunbooks {
    private final Map<String, KnowledgeDocument> chunks;
    private final Map<String, String> contents;
    private final Set<String> sourceIds;

    public PackagedRunbooks(DocumentLoader loader, DocumentSplitter splitter) {
        var byId = new HashMap<String, KnowledgeDocument>();
        var text = new HashMap<String, String>();
        var sources = new LinkedHashSet<String>();
        for (var source : loader.load()) {
            var canonicalSource = source == null ? null : source.canonicalizeContent();
            for (var chunk : splitter.split(canonicalSource)) {
                var canonicalChunk = chunk.canonicalizeContent();
                if (byId.putIfAbsent(canonicalChunk.getId(), canonicalChunk) != null) {
                    throw new IllegalStateException("Duplicate packaged chunk ID: " + canonicalChunk.getId());
                }
                text.put(canonicalChunk.getId(), canonicalChunk.getContent());
                String sourceId = canonicalChunk.getMetadata().get("sourceDocumentId");
                if (sourceId != null && !sourceId.isBlank()) {
                    sources.add(sourceId);
                } else if (canonicalSource != null && canonicalSource.getId() != null
                        && !canonicalSource.getId().isBlank()) {
                    sources.add(canonicalSource.getId());
                }
            }
        }
        chunks = Map.copyOf(byId);
        contents = Map.copyOf(text);
        sourceIds = Set.copyOf(sources);
    }

    public Map<String, String> contents() {
        return contents;
    }

    public int sourceCount() {
        return sourceIds.size();
    }

    public Set<String> sourceIds() {
        return sourceIds;
    }

    public KnowledgeDocument chunk(String id) {
        return chunks.get(id);
    }

    public boolean matches(KnowledgeDocument doc) {
        return doc != null && doc.getId() != null && doc.getContent() != null
                && doc.getContent().equals(contents.get(doc.getId()));
    }
}
