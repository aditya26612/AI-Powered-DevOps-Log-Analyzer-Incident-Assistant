package com.project.llmservice.vectorstore;

import com.project.llmservice.embeddings.EmbeddingService;
import com.project.llmservice.properties.RagProperties;
import com.project.llmservice.rag.*;
import com.project.llmservice.rag.bm25.BM25Index;
import com.project.llmservice.rag.bm25.BM25Retriever;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PackagedSearchTest {
    private KnowledgeDocument chunk(String id, String body, String source) {
        return KnowledgeDocument.builder().id(id).content(body)
                .metadata(Map.of("sourceDocumentId", source)).build();
    }

    @Test
    void onlyPackagedSourcesReachFusionEvenWhenForeignHitsWouldFillEverySlot() {
        var store = new InMemoryVectorStore();
        var approved = List.of(chunk("a", "alpha", "one"), chunk("b", "beta", "two"),
                chunk("c", "gamma", "three"), chunk("d", "approved", "four"));
        var corpus = new PackagedRunbooks(() -> approved, List::of);
        var query = new float[]{1, 0};
        store.add(chunk("foreign", "alpha", "one"), query);
        store.add(chunk("obsolete", "old", "two"), query);
        store.add(chunk("d", "modified", "four"), query);
        for (var doc : approved.subList(0, 3)) {
            store.add(chunk(doc.getId(), doc.getContent(), "misleading"), new float[]{1, 0.5f});
        }
        var properties = new RagProperties();
        properties.setSimilarityThreshold(0.65);
        var dense = new VectorRetriever(new VectorStoreService(new EmbeddingService(q -> query), store),
                properties, corpus);
        var lexical = new BM25Retriever(new BM25Index());
        lexical.rebuildIndex(approved);
        var hybrid = new HybridRetriever(dense, lexical);
        var shared = new SharedDiagnosisRetriever(hybrid, corpus);
        assertEquals(3, store.search(query, 3).size());
        assertEquals(approved.subList(0, 3), shared.retrieve("timeout", 3).stream()
                .map(RetrievalResult::getDocument).toList());
        assertTrue(store.searchPackaged(query, 3, new PackagedRunbooks(List::of, List::of)).isEmpty());
        assertEquals(6, store.search(query, 6).size());
    }
}
