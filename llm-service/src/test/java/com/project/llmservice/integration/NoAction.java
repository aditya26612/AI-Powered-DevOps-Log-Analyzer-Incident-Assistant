package com.project.llmservice.integration;

import java.util.Locale;

// Only complete, narrowly recognized event shapes bypass the recommendation call.
final class NoAction {
    static String reason(String level, String message) {
        if (!"INFO".equals(level) || message == null || message.length() > 1024) return null;
        String line = message.strip().toLowerCase(Locale.ROOT);
        if (line.matches("cache miss(?: triggered an? origin fetch)?[.:; ]+"
                + "(?:the )?origin returned http 2\\d\\d(?: in \\d+ms)?\\.?")) {
            return "cache_fill";
        }
        if (line.matches("(?:a )?request missing (?:a )?required field (?:was )?rejected with http (400|422)\\. "
                + "(?:the )?validation (?:rule )?(?:behaved as configured|worked as expected)\\.?")) {
            return "expected_validation";
        }
        if (line.matches("(?:a )?(?:transient )?(?:read|write|request) timed out, then attempt [1-9]\\d* "
                + "completed (?:the )?(?:import|export|request|operation) and (?:the )?final status is success\\.?")) {
            return "recovered_retry";
        }
        // Allow a single quoted payload only after an affirmative storage event.
        if (line.matches("(?:feedback|comment|message) (?:was )?stored successfully\\."
                + "(?: (?:the )?quoted (?:feedback|comment|message) reads: '[^'\\r\\n]*'\\.?)?")) {
            return "stored_payload";
        }
        return null;
    }
}
