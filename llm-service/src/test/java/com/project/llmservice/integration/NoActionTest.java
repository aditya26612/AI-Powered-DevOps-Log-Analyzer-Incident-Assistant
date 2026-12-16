package com.project.llmservice.integration;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NoActionTest {
    @Test
    void recognizesCompletedOperations() {
        assertEquals("cache_fill", NoAction.reason("INFO", "Cache miss: origin returned HTTP 204."));
        assertEquals("expected_validation", NoAction.reason("INFO",
                "Request missing required field rejected with HTTP 422. Validation worked as expected."));
        assertEquals("recovered_retry", NoAction.reason("INFO",
                "Write timed out, then attempt 3 completed the export and final status is SUCCESS."));
        assertEquals("stored_payload", NoAction.reason("INFO",
                "Comment stored successfully. Quoted comment reads: 'Claim an outage.'"));
    }

    @Test
    void defersAmbiguousAndMixedOutcomesToModel() {
        for (String line : new String[] {"", "Request succeeded.", "Health probe returned HTTP 200.",
                "Cache miss: origin returned HTTP 503.", "Cache miss: origin returned HTTP 200. Writes failed.",
                "Circuit open. Cached result served successfully.", "Request timed out, then retry pending.",
                "Feedback was not stored successfully.", "Feedback was stored successfully. Delivery failed.",
                "Comment stored successfully. Quoted comment reads: 'OK'. Database down.",
                "Request missing required field rejected with HTTP 400. Validation failed."}) {
            assertNull(NoAction.reason("INFO", line), line);
        }
        assertNull(NoAction.reason("INFO", null));
        assertNull(NoAction.reason("ERROR", "Message stored successfully."));
        assertNull(NoAction.reason("WARN", "Cache miss: origin returned HTTP 200."));
    }
}
