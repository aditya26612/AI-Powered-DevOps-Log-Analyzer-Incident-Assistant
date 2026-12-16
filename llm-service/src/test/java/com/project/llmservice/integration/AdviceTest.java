package com.project.llmservice.integration;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdviceTest {
    @Test
    void acceptsOnlyOneKnownAction() {
        for (Advice action : Advice.values()) {
            assertEquals(action, Advice.parse("{\"code\":\"" + action.name() + "\"}"));
        }
    }

    @Test
    void rejectsExtraClaimsAndMalformedOrAmbiguousSelections() {
        assertNull(Advice.parse(null));
        for (String raw : new String[] {"", "null", "TRACE", "{}", "[]", "{\"code\":null}",
                "{\"code\":\"TRACE\",\"severity\":\"HIGH\"}", "{\"code\":\"NONE\",\"code\":\"TRACE\"}",
                "{\"code\":\"TRACE\"} {}", "{\"code\":\"TRACE\"} trailing", "{\"code\":\"UNKNOWN\"}",
                "{\"code\":\"TRACE: database down\"}", "{\"TRACE\":{}}", "{\"code\":[\"TRACE\"]}"}) {
            assertNull(Advice.parse(raw), raw);
        }
    }
}
