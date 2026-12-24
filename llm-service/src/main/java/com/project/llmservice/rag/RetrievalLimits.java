package com.project.llmservice.rag;

public final class RetrievalLimits {
    public static final int MAX_TOP_K = 100;

    private RetrievalLimits() {}

    public static void checkTopK(int topK) {
        if (topK > MAX_TOP_K) {
            throw new IllegalArgumentException("topK exceeds " + MAX_TOP_K);
        }
    }
}
