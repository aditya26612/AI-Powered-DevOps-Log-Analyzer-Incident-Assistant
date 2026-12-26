package com.project.llmservice.rag;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.List;

/** Diagnosis currently uses only release-packaged runbooks. */
@Component("sharedDiagnosisRetriever")
public class SharedDiagnosisRetriever implements Retriever {
    private final Retriever hybrid;
    private final PackagedRunbooks runbooks;

    public SharedDiagnosisRetriever(@Qualifier("hybridRetriever") Retriever hybrid,
                                    PackagedRunbooks runbooks) {
        this.hybrid = hybrid;
        this.runbooks = runbooks;
    }

    @Override
    public List<RetrievalResult> retrieve(String query, int topK) {
        return retrieveForDiagnosis(query, topK).results();
    }

    @Override
    public DiagnosisRetrieval retrieveForDiagnosis(String query, int topK) {
        if (topK <= 0) {
            return new DiagnosisRetrieval(List.of(), java.util.Set.of(), 0);
        }
        // Old rows and unrelated sources can remain stored, but neither metadata alone nor a matching ID grants access.
        var ranked = hybrid.retrieveForDiagnosis(query, topK);
        var accepted = ranked.results().stream()
                .filter(result -> result != null && runbooks.matches(result.getDocument()))
                .toList();
        return new DiagnosisRetrieval(accepted, ranked.failed(), ranked.results().size() - accepted.size());
    }
}
