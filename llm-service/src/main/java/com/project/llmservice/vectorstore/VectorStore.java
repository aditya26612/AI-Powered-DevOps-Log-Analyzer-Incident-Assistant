package com.project.llmservice.vectorstore;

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

    List<RetrievalResult> search(
            float[] queryEmbedding,
            int topK
    );
}