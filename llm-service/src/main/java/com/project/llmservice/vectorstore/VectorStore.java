package com.project.llmservice.vectorstore;

import com.project.llmservice.health.VectorIndexReport;
import com.project.llmservice.health.VectorIndexStatus;
import com.project.llmservice.rag.KnowledgeDocument;
import com.project.llmservice.rag.PackagedRunbooks;
import com.project.llmservice.rag.RetrievalResult;

import java.util.List;
import java.util.Set;

public interface VectorStore {

    void add(
            KnowledgeDocument document,
            float[] embedding
    );

    void synchronize(
            List<EmbeddedDocument> documents,
            Set<String> managedSourceDocumentIds
    );

    /** Restrict candidates before ranking. Filtering a limited search result loses eligible hits. */
    List<RetrievalResult> searchPackaged(float[] queryEmbedding, int topK, PackagedRunbooks runbooks);

    /** Lightweight compatibility diagnostic against the packaged corpus without generating embeddings. */
    default VectorIndexReport inspectPackaged(PackagedRunbooks runbooks) {
        int runbookCount = runbooks == null ? 0 : runbooks.sourceCount();
        int chunkCount = runbooks == null ? 0 : runbooks.contents().size();
        return VectorIndexReport.unavailable(
                VectorIndexStatus.PARTIAL_SYNC,
                "unknown",
                null,
                null,
                runbookCount,
                chunkCount,
                0,
                "Vector store implementation does not expose index diagnostics"
        );
    }

    List<RetrievalResult> search(
            float[] queryEmbedding,
            int topK
    );
}