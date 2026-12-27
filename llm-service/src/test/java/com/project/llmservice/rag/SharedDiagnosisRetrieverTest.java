package com.project.llmservice.rag;

import com.project.llmservice.rag.splitter.DocumentSplitter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class SharedDiagnosisRetrieverTest {
    @Test
    void matchesPackagedChunkByBothIdentifierAndContent() {
        ResourceDocumentLoader loader = mock(ResourceDocumentLoader.class);
        DocumentSplitter splitter = mock(DocumentSplitter.class);
        Retriever hybrid = mock(Retriever.class);
        KnowledgeDocument source = doc("runbook.md", "Shared instructions");
        KnowledgeDocument approved = doc("runbook.md-chunk-0", "Shared instructions");
        when(loader.load()).thenReturn(List.of(source));
        when(splitter.split(source)).thenReturn(List.of(approved));
        when(hybrid.retrieveForDiagnosis("query", 3)).thenReturn(new DiagnosisRetrieval(List.of(
                item(doc("private.md-chunk-0", "Private text")),
                item(doc("runbook.md-chunk-0", "Unverified text")),
                item(approved)), java.util.Set.of(), 0));

        assertEquals(List.of(approved), new SharedDiagnosisRetriever(hybrid, new PackagedRunbooks(loader, splitter))
                .retrieve("query", 3).stream().map(RetrievalResult::getDocument).toList());
    }

    @Test
    void finalGuardRejectsNullsUnknownIdsAndAlteredTextEvenAfterRanking() {
        var approved = doc("a", "Exact body");
        var packaged = new PackagedRunbooks(() -> List.of(approved), List::of);
        Retriever hybrid = (query, k) -> java.util.Arrays.asList(null, item(null),
                item(doc("a", "Exact body ")), item(doc("unknown", "Exact body")));
        var result = new SharedDiagnosisRetriever(hybrid, packaged).retrieveForDiagnosis("query", 4);
        assertEquals(List.of(), result.results());
        assertEquals(4, result.rejected());
        assertEquals(DiagnosisRetrieval.Mode.LOG_ONLY_REJECTED, result.mode());
    }

    @Test
    void duplicateChunkIdsFailWithoutDisclosingContent() {
        var chunk = doc("same", "private body");
        var error = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> new PackagedRunbooks(() -> List.of(chunk), d -> List.of(d, d)));
        assertEquals("Duplicate packaged chunk ID: same", error.getMessage());
    }

    private KnowledgeDocument doc(String id, String text) {
        return KnowledgeDocument.builder().id(id).content(text).build();
    }

    private RetrievalResult item(KnowledgeDocument doc) {
        return RetrievalResult.builder().document(doc).score(0.8).build();
    }
}
