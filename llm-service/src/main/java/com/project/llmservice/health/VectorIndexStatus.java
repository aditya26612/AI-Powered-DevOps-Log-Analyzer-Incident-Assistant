package com.project.llmservice.health;

/** Diagnostic state of the packaged dense vector index (non-fatal to app liveness). */
public enum VectorIndexStatus {
    COMPATIBLE,
    EMPTY,
    MISSING_METADATA,
    MODEL_MISMATCH,
    DIGEST_MISMATCH,
    CONTENT_MISMATCH,
    PARTIAL_SYNC,
    DB_UNAVAILABLE,
    EMBEDDING_PROVIDER_UNAVAILABLE
}
