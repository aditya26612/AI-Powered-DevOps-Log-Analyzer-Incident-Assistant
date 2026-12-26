package com.project.llmservice.rag;

import com.project.llmservice.rag.splitter.DocumentSplitter;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/** One immutable release snapshot shared by dense search and the final prompt guard. */
@Component
public final class PackagedRunbooks {
    private final Map<String, KnowledgeDocument> chunks;
    private final Map<String, String> contents;

    public PackagedRunbooks(DocumentLoader loader, DocumentSplitter splitter) {
        var byId = new HashMap<String, KnowledgeDocument>();
        var text = new HashMap<String, String>();
        for (var source : loader.load()) {
            for (var chunk : splitter.split(source)) {
                if (byId.putIfAbsent(chunk.getId(), chunk) != null) {
                    throw new IllegalStateException("Duplicate packaged chunk ID: " + chunk.getId());
                }
                text.put(chunk.getId(), chunk.getContent());
            }
        }
        chunks = Map.copyOf(byId);
        contents = Map.copyOf(text);
    }

    public Map<String, String> contents() {
        return contents;
    }

    public KnowledgeDocument chunk(String id) {
        return chunks.get(id);
    }

    public boolean matches(KnowledgeDocument doc) {
        return doc != null && doc.getId() != null && doc.getContent() != null
                && doc.getContent().equals(contents.get(doc.getId()));
    }
}
