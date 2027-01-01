package com.project.llmservice.embeddings;

public final class EmbeddingChecks {
    private EmbeddingChecks() {}

    public static boolean isUsable(float[] values) {
        if (values == null || values.length == 0) {
            return false;
        }
        boolean nonzero = false;
        for (float value : values) {
            if (!Float.isFinite(value)) {
                return false;
            }
            nonzero |= value != 0f;
        }
        return nonzero;
    }

    public static void requireUsable(float[] values) {
        if (values == null || values.length == 0) {
            throw new IllegalArgumentException("Missing embedding");
        }
        boolean nonzero = false;
        for (float value : values) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite embedding");
            }
            nonzero |= value != 0f;
        }
        if (!nonzero) {
            throw new IllegalArgumentException("Zero embedding has no cosine direction");
        }
    }
}
