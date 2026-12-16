package com.project.llmservice.integration;

// One generic, read-only action per code. Never render model-supplied prose.
enum Advice {
    TRACE("Inspect related logs and traces for the reported operation and error code."),
    HEALTH("Check the health of affected service instances and their dependencies."),
    LATENCY("Compare upstream latency with timeout and recovery metrics."),
    CONNECTIONS("Inspect connection availability, pool wait times and active sessions."),
    CONTENTION("Inspect lock waits and transaction ordering for contention."),
    CAPACITY("Compare resource usage and throttling with configured limits."),
    STORAGE("Check free space and inode usage on the affected filesystem."),
    NETWORK("Verify name resolution and connectivity from the calling service."),
    TRUST("Inspect the peer certificate chain and validity dates."),
    ACCESS("Check the caller identity and permissions on the target resource."),
    AUTH("Check credential validity and the approved renewal procedure."),
    TIME("Compare clock synchronization and timestamps at both endpoints."),
    BACKLOG("Compare incoming and processing rates for the affected queue or partition."),
    CHANGE("Review recent configuration changes for the affected component."),
    NONE("No corrective action is required.");

    final String text;

    Advice(String text) {
        this.text = text;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper()
                    .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

    static Advice parse(String raw) {
        if (raw == null) return null;
        try {
            var node = JSON.readTree(raw);
            if (node == null || !node.isObject() || node.size() != 1 || !node.path("code").isTextual()) {
                return null;
            }
            return valueOf(node.get("code").textValue());
        } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException invalid) {
            return null;
        }
    }
}
