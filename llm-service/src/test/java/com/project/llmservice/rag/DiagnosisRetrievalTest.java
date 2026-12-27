package com.project.llmservice.rag;

import com.project.llmservice.rag.bm25.BM25Retriever;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static com.project.llmservice.rag.DiagnosisRetrieval.Branch.*;
import static com.project.llmservice.rag.DiagnosisRetrieval.Mode.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DiagnosisRetrievalTest {
    private final VectorRetriever dense = mock(VectorRetriever.class);
    private final BM25Retriever lexical = mock(BM25Retriever.class);
    private final KnowledgeDocument chunk = KnowledgeDocument.builder().id("a").content("approved").build();
    private final List<RetrievalResult> hits = List.of(RetrievalResult.builder().document(chunk).score(0.9).build());
    private final SharedDiagnosisRetriever shared = new SharedDiagnosisRetriever(
            new HybridRetriever(dense, lexical), new PackagedRunbooks(() -> List.of(chunk), List::of));

    @Test
    void bothFailuresAreDistinctFromNoMatchesAndDoNotLeakIntoNextRequest() {
        when(dense.retrieve("q", 3)).thenThrow(new IllegalStateException()).thenReturn(List.of());
        when(lexical.retrieve("q", 3)).thenThrow(new IllegalStateException()).thenReturn(List.of());
        var result = shared.retrieveForDiagnosis("q", 3);
        assertEquals(LOG_ONLY_UNAVAILABLE, result.mode());
        assertEquals(Set.of(DENSE, BM25), result.failed());
        assertTrue(result.results().isEmpty());
        assertEquals(LOG_ONLY_NO_MATCH, shared.retrieveForDiagnosis("q", 3).mode());
    }

    @Test
    void denseFailureKeepsApprovedLexicalEvidence() {
        when(dense.retrieve("q", 3)).thenThrow(new IllegalStateException());
        when(lexical.retrieve("q", 3)).thenReturn(hits);
        var result = shared.retrieveForDiagnosis("q", 3);
        assertEquals(BM25_FALLBACK, result.mode());
        assertEquals(chunk, result.results().getFirst().getDocument());
    }

    @Test
    void lexicalFailureKeepsApprovedDenseEvidence() {
        when(lexical.retrieve("q", 3)).thenThrow(new IllegalStateException());
        when(dense.retrieve("q", 3)).thenReturn(hits);
        var result = shared.retrieveForDiagnosis("q", 3);
        assertEquals(DENSE_FALLBACK, result.mode());
        assertEquals(chunk, result.results().getFirst().getDocument());
    }

    @Test
    void noDenseMatchIsNotAnOutage() {
        when(lexical.retrieve("q", 3)).thenReturn(hits);
        assertEquals(RUNBOOK_ASSISTED, shared.retrieveForDiagnosis("q", 3).mode());
    }
}
