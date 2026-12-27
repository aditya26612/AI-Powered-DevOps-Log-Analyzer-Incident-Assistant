package com.project.llmservice.rag;

import com.project.llmservice.embeddings.EmbeddingService;
import com.project.llmservice.properties.RagProperties;
import com.project.llmservice.vectorstore.VectorStore;
import com.project.llmservice.vectorstore.VectorStoreService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VectorRetrieverTest {
    private final VectorStoreService store = mock(VectorStoreService.class);
    private final RagProperties properties = new RagProperties();
    private final PackagedRunbooks runbooks = mock(PackagedRunbooks.class);
    private final VectorRetriever retriever = new VectorRetriever(store, properties, runbooks);

    private static RetrievalResult hit(String id, double score) {
        return RetrievalResult.builder()
                .document(KnowledgeDocument.builder().id(id).content(id).build())
                .score(score).build();
    }

    @Test
    void invalidSearchDoesNotReachStore() {
        assertTrue(retriever.retrieve(null, 3).isEmpty());
        assertTrue(retriever.retrieve("  ", 3).isEmpty());
        assertTrue(retriever.retrieve("timeout", 0).isEmpty());
        assertTrue(retriever.retrieve("timeout", -1).isEmpty());
        verifyNoInteractions(store);
    }

    @Test
    void includesExactCutoffAndPreservesRankedHitsWithoutRefilling() {
        properties.setSimilarityThreshold(0.65);
        var first = hit("a", 0.87);
        var boundary = hit("b", 0.65);
        when(store.searchPackaged("HTTP 504", 3, runbooks)).thenReturn(
                List.of(first, boundary, hit("c", Math.nextDown(0.65))));

        assertEquals(List.of(first, boundary), retriever.retrieve("HTTP 504", 3));
        verify(store).searchPackaged("HTTP 504", 3, runbooks);
        verifyNoMoreInteractions(store);
    }

    @Test
    void appliesConfiguredCutoffEvenWhenItRemovesEveryCandidate() {
        properties.setSimilarityThreshold(0.75);
        when(store.searchPackaged("gateway", 2, runbooks)).thenReturn(List.of(hit("a", 0.74), hit("b", 0.66)));
        assertTrue(retriever.retrieve("gateway", 2).isEmpty());
    }

    @Test
    void emptyStoreReturnsNoResults() {
        when(store.searchPackaged("timeout", 3, runbooks)).thenReturn(List.of());
        assertTrue(retriever.retrieve("timeout", 3).isEmpty());
    }

    @Test
    void passesFailuresToHybridFallbackWithoutTreatingThemAsEmptySearches() {
        var failure = new IllegalStateException("unavailable");
        when(store.searchPackaged("timeout", 3, runbooks)).thenThrow(failure);
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> retriever.retrieve("timeout", 3)));
    }

    @Test
    void oversizedDepthIsRejectedBeforeEmbedding() {
        var embeddings = mock(EmbeddingService.class);
        var vectors = mock(VectorStore.class);
        var dense = new VectorRetriever(new VectorStoreService(embeddings, vectors), properties, runbooks);

        assertThrows(IllegalArgumentException.class,
                () -> dense.retrieve("timeout", RetrievalLimits.MAX_TOP_K + 1));
        verifyNoInteractions(embeddings, vectors);
    }
}
