package com.project.llmservice.rag;

import java.util.List;

public interface Retriever {

    default DiagnosisRetrieval retrieveForDiagnosis(String query, int topK) {
        return new DiagnosisRetrieval(retrieve(query, topK), java.util.Set.of(), 0);
    }

    List<RetrievalResult> retrieve(
            String query,
            int topK
    );
}