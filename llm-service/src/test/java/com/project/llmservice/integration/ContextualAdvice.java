package com.project.llmservice.integration;

import java.util.Locale;
import java.util.Set;

// Experimental selector. Only use the observed message, never the generated diagnosis.
record ContextualAdvice(Advice action, String rule) {
    private static final Set<String> LEVELS = Set.of("WARN", "ERROR", "FATAL");

    static ContextualAdvice match(String level, String message) {
        if (level == null || !LEVELS.contains(level) || message == null || message.length() > 2048) return null;
        String text = message.strip().toLowerCase(Locale.ROOT);
        // Suppress only complete expected outcomes. Extra incident text invalidates the match.
        if (text.matches("negative (?:permission|access|authorization) test passed: "
                + "(?:group|topic|cluster)_authorization_failed was the (?:required|expected) outcome\\."
                + "(?: no (?:customer|production) traffic was involved\\.)?"))
            return new ContextualAdvice(Advice.NONE, "expected_denial");
        if (text.matches("expected http 5\\d\\d during (?:the )?(?:scheduled )?(?:fault|failover) drill\\. "
                + "drill (?:complete|finished), traffic restored and all checks (?:green|passed)\\.?"))
            return new ContextualAdvice(Advice.NONE, "completed_drill");

        ContextualAdvice found = null;
        OperationalAdvice symptom = null;
        boolean mixedSymptoms = false;
        for (String part : text.split("(?<=[.!?;])\\s+|,\\s+but\\s+")) {
            String clause = part.replaceAll("'[^']*'|\"[^\"]*\"", " ").strip();
            if (clause.matches(".*\\b(?:no evidence of|ruled out|old incident|historical|last night|yesterday|"
                    + "previously|resolved|recovered|no longer|simulated|example|drill|test|expected|not|never)\\b.*"))
                continue;
            var signal = OperationalAdvice.match(level, clause);
            if (signal == null && clause.matches(".*\\bexpired (?:access )?(?:credential|token)s?\\b.*"))
                signal = OperationalAdvice.EXPIRATION;
            if (signal == null) continue;
            if (signal == OperationalAdvice.HTTP_FAILURE || signal == OperationalAdvice.LAG) {
                mixedSymptoms |= symptom != null && symptom != signal;
                symptom = signal;
                continue;
            }
            if (found != null && found.action != signal.action) return null;
            found = new ContextualAdvice(signal.action, "active_" + signal.name());
        }
        if (found != null) return found;
        if (mixedSymptoms || symptom == null) return null;
        return new ContextualAdvice(symptom.action, symptom.name());
    }
}
