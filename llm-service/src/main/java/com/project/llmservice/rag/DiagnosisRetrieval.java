package com.project.llmservice.rag;

import java.util.List;
import java.util.Set;

/** Request-local retrieval evidence. Empty matches and unavailable branches are distinct. */
public record DiagnosisRetrieval(List<RetrievalResult> results, Set<Branch> failed, int rejected) {
    public enum Branch { DENSE, BM25, PIPELINE }
    public enum Mode { RUNBOOK_ASSISTED, BM25_FALLBACK, DENSE_FALLBACK,
        LOG_ONLY_NO_MATCH, LOG_ONLY_REJECTED, LOG_ONLY_UNAVAILABLE }

    public DiagnosisRetrieval {
        results = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(results));
        failed = Set.copyOf(failed);
    }

    public Mode mode() {
        if (results.isEmpty()) {
            if (rejected > 0) return Mode.LOG_ONLY_REJECTED;
            return failed.isEmpty() ? Mode.LOG_ONLY_NO_MATCH : Mode.LOG_ONLY_UNAVAILABLE;
        }
        if (failed.contains(Branch.DENSE)) return Mode.BM25_FALLBACK;
        if (failed.contains(Branch.BM25)) return Mode.DENSE_FALLBACK;
        return Mode.RUNBOOK_ASSISTED;
    }
}
