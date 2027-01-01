
package com.project.llmservice.rag;

import com.project.llmservice.rag.bm25.BM25Index;
import com.project.llmservice.rag.bm25.BM25Retriever;
import com.project.llmservice.rag.splitter.DocumentSplitter;
import com.project.llmservice.vectorstore.VectorStoreService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class RagIngestionService {

    private final DocumentLoader documentLoader;
    private final DocumentSplitter documentSplitter;
    private final VectorStoreService vectorStoreService;
    private final BM25Retriever bm25Retriever;

    /*
     * Prevent concurrent ingestion executions
     * within this application instance.
     */
    public synchronized void ingest() {
        rebuild(true);
    }

    public synchronized void loadSharedIndex() {
        rebuild(false);
    }

    private void rebuild(boolean synchronizeStorage) {
        log.info("Preparing packaged RAG knowledge");

        // 1. Load source documents.
        List<KnowledgeDocument> documents =
                documentLoader.load();

        if (documents == null || documents.isEmpty()) {
            throw new IllegalStateException(
                    "No knowledge documents were loaded. "
                            + "Aborting synchronization to protect existing data."
            );
        }

        // 2. Validate and canonicalize all source documents before splitting.
        Set<String> managedSourceDocumentIds =
                new LinkedHashSet<>();
        List<KnowledgeDocument> canonicalDocuments =
                new ArrayList<>(documents.size());

        for (KnowledgeDocument document : documents) {

            if (document == null) {
                throw new IllegalArgumentException("Missing knowledge document");
            }
            KnowledgeDocument canonical = document.canonicalizeContent();
            canonical.validateSource();

            if (!managedSourceDocumentIds.add(canonical.getId())) {

                throw new IllegalArgumentException(
                        "Duplicate source document ID: "
                                + canonical.getId()
                );
            }
            canonicalDocuments.add(canonical);
        }

        // 3. Split all validated source documents.
        List<KnowledgeDocument> allChunks =
                new ArrayList<>();

        for (KnowledgeDocument document : canonicalDocuments) {

            List<KnowledgeDocument> chunks =
                    documentSplitter.split(document);

            if (chunks == null || chunks.isEmpty()) {

                throw new IllegalStateException(
                        "Document produced no chunks: "
                                + document.getId()
                );
            }

            for (KnowledgeDocument chunk : chunks) {
                if (chunk == null) {
                    throw new IllegalStateException(
                            "Document produced null chunk: " + document.getId()
                    );
                }
                allChunks.add(chunk.canonicalizeContent());
            }
        }

        log.info(
                "Loaded {} source documents and generated {} chunks",
                managedSourceDocumentIds.size(),
                allChunks.size()
        );

        // 4. Prepare BM25 candidate without publishing it.
        BM25Index.PreparedIndex preparedIndex =
                bm25Retriever.prepareIndex(allChunks);

        if (synchronizeStorage) {
            vectorStoreService.synchronizeDocuments(allChunks, managedSourceDocumentIds);
        }

        bm25Retriever.publishIndex(preparedIndex);

        log.info(
                "Packaged knowledge index ready. "
                        + "Sources: {}, Chunks: {}",
                managedSourceDocumentIds.size(),
                allChunks.size()
        );
    }
}
