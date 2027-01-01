package com.project.llmservice.health;

/** Non-sensitive aggregate report describing dense vector index readiness against packaged runbooks. */
public record VectorIndexReport(
        VectorIndexStatus status,
        boolean denseReady,
        String storeBackend,
        String expectedModel,
        String expectedDigest,
        int packagedRunbooks,
        int packagedChunks,
        long storedVectors,
        long compatibleVectors,
        long missingMetadataVectors,
        long modelMismatchVectors,
        long digestMismatchVectors,
        long contentMismatchVectors,
        long invalidVectors,
        long outOfScopeVectors,
        String reason
) {
    public static VectorIndexReport empty(
            String storeBackend,
            String expectedModel,
            String expectedDigest,
            int packagedRunbooks,
            int packagedChunks,
            String reason
    ) {
        return new VectorIndexReport(
                VectorIndexStatus.EMPTY,
                false,
                storeBackend,
                expectedModel,
                expectedDigest,
                packagedRunbooks,
                packagedChunks,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                reason
        );
    }

    public static VectorIndexReport unavailable(
            VectorIndexStatus status,
            String storeBackend,
            String expectedModel,
            String expectedDigest,
            int packagedRunbooks,
            int packagedChunks,
            long storedVectors,
            String reason
    ) {
        return new VectorIndexReport(
                status,
                false,
                storeBackend,
                expectedModel,
                expectedDigest,
                packagedRunbooks,
                packagedChunks,
                storedVectors,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                reason
        );
    }

    public static VectorIndexReport classify(
            String storeBackend,
            String expectedModel,
            String expectedDigest,
            int packagedRunbooks,
            int packagedChunks,
            long storedVectors,
            long compatibleVectors,
            long missingMetadataVectors,
            long modelMismatchVectors,
            long digestMismatchVectors,
            long contentMismatchVectors,
            long invalidVectors,
            long outOfScopeVectors,
            long matchedPackaged,
            long invalidPackaged
    ) {
        if (storedVectors == 0) {
            return empty(
                    storeBackend,
                    expectedModel,
                    expectedDigest,
                    packagedRunbooks,
                    packagedChunks,
                    "Vector store contains no rows"
            );
        }
        if (packagedChunks == 0) {
            return new VectorIndexReport(
                    VectorIndexStatus.CONTENT_MISMATCH,
                    false,
                    storeBackend,
                    expectedModel,
                    expectedDigest,
                    packagedRunbooks,
                    packagedChunks,
                    storedVectors,
                    compatibleVectors,
                    missingMetadataVectors,
                    modelMismatchVectors,
                    digestMismatchVectors,
                    contentMismatchVectors,
                    invalidVectors,
                    outOfScopeVectors,
                    "Packaged runbook snapshot is empty while vector store has rows"
            );
        }
        if (compatibleVectors == packagedChunks) {
            return new VectorIndexReport(
                    VectorIndexStatus.COMPATIBLE,
                    true,
                    storeBackend,
                    expectedModel,
                    expectedDigest,
                    packagedRunbooks,
                    packagedChunks,
                    storedVectors,
                    compatibleVectors,
                    missingMetadataVectors,
                    modelMismatchVectors,
                    digestMismatchVectors,
                    contentMismatchVectors,
                    invalidVectors,
                    outOfScopeVectors,
                    "All packaged chunks match identity, vector validity, and exact content"
            );
        }

        VectorIndexStatus status;
        String reason;
        if (compatibleVectors > 0) {
            status = VectorIndexStatus.PARTIAL_SYNC;
            reason = "Only " + compatibleVectors + " of " + packagedChunks + " packaged chunks are compatible";
        } else if (matchedPackaged == 0) {
            status = VectorIndexStatus.CONTENT_MISMATCH;
            reason = "Stored vectors do not contain any packaged chunk IDs";
        } else {
            boolean hasMissing = missingMetadataVectors > 0;
            boolean hasModel = modelMismatchVectors > 0;
            boolean hasDigest = digestMismatchVectors > 0;
            boolean hasContent = contentMismatchVectors > 0;
            int mismatchKinds = (hasMissing ? 1 : 0) + (hasModel ? 1 : 0)
                    + (hasDigest ? 1 : 0) + (hasContent ? 1 : 0);
            if (mismatchKinds > 1) {
                status = VectorIndexStatus.PARTIAL_SYNC;
                reason = "Packaged vectors have mixed compatibility mismatches";
            } else if (hasMissing) {
                status = VectorIndexStatus.MISSING_METADATA;
                reason = "Packaged vectors are missing embeddingModel or embeddingDigest metadata";
            } else if (hasModel) {
                status = VectorIndexStatus.MODEL_MISMATCH;
                reason = "Packaged vectors were created with a different embeddingModel";
            } else if (hasDigest) {
                status = VectorIndexStatus.DIGEST_MISMATCH;
                reason = "Packaged vectors were created with a different embeddingDigest";
            } else if (hasContent) {
                status = VectorIndexStatus.CONTENT_MISMATCH;
                reason = "Packaged vector content differs from canonical packaged chunks";
            } else if (invalidPackaged > 0) {
                status = VectorIndexStatus.CONTENT_MISMATCH;
                reason = "Packaged rows contain invalid embedding vectors";
            } else {
                status = VectorIndexStatus.PARTIAL_SYNC;
                reason = "Packaged vector index is incomplete";
            }
        }

        return new VectorIndexReport(
                status,
                false,
                storeBackend,
                expectedModel,
                expectedDigest,
                packagedRunbooks,
                packagedChunks,
                storedVectors,
                compatibleVectors,
                missingMetadataVectors,
                modelMismatchVectors,
                digestMismatchVectors,
                contentMismatchVectors,
                invalidVectors,
                outOfScopeVectors,
                reason
        );
    }

    public String summary() {
        return "status=" + status
                + " denseReady=" + denseReady
                + " backend=" + storeBackend
                + " packaged=" + packagedRunbooks + "/" + packagedChunks
                + " stored=" + storedVectors
                + " compatible=" + compatibleVectors
                + " missingMeta=" + missingMetadataVectors
                + " modelMismatch=" + modelMismatchVectors
                + " digestMismatch=" + digestMismatchVectors
                + " contentMismatch=" + contentMismatchVectors
                + " invalid=" + invalidVectors
                + " outOfScope=" + outOfScopeVectors;
    }
}
