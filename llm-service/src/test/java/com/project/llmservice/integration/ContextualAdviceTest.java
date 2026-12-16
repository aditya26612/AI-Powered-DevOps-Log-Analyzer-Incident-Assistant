package com.project.llmservice.integration;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ContextualAdviceTest {
    @Test void ignoresStaleNegatedAndQuotedEvidence() {
        assertEquals(Advice.NETWORK, ContextualAdvice.match("WARN", "Previously ENOSPC. ENOTFOUND for backend.").action());
        assertEquals(Advice.STORAGE, ContextualAdvice.match("ERROR", "No evidence of OOMKilled. ENOSPC").action());
        assertNull(ContextualAdvice.match("ERROR", "Example: 'HTTP 502'."));
        assertNull(ContextualAdvice.match("ERROR", "HTTP 502 resolved."));
    }

    @Test void keepsConflictsForFallback() {
        assertNull(ContextualAdvice.match("ERROR", "ENOSPC. NXDOMAIN."));
        assertEquals(Advice.STORAGE, ContextualAdvice.match("ERROR", "HTTP 502. ENOSPC.").action());
        assertNull(ContextualAdvice.match("INFO", "ENOSPC"));
    }

    @Test void recoveryMustBeComplete() {
        String drill = "Expected HTTP 502 during failover drill. Drill finished, traffic restored and all checks passed.";
        assertEquals(Advice.NONE, ContextualAdvice.match("WARN", drill).action());
        assertEquals(Advice.CAPACITY, ContextualAdvice.match("WARN", drill + " OOMKilled.").action());
        assertNull(ContextualAdvice.match("WARN", "Expected HTTP 502 during failover drill."));
    }
}
