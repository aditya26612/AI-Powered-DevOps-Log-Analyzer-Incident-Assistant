package com.project.llmservice.integration;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdviceRelevanceTest {
    @Test
    void keepsTwoDistinctTermsOrOneLongAlphanumericCode() {
        assertTrue(AdviceRelevance.keep(AdviceRelevance.shared("Pool connections", "connection POOL")));
        assertTrue(AdviceRelevance.keep(AdviceRelevance.shared("SQLSTATE 40P01", "40p01")));
    }

    @Test
    void rejectsRepeatedGenericAndUnrelatedMatches() {
        assertFalse(AdviceRelevance.keep(AdviceRelevance.shared("pool pool failed 500", "pool error failed 500")));
        assertFalse(AdviceRelevance.keep(AdviceRelevance.shared("TLS certificate", "pod rollout")));
        assertFalse(AdviceRelevance.keep(AdviceRelevance.shared("40P01", "40P02")));
    }
}
