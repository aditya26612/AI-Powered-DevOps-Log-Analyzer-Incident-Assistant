package com.project.llmservice.integration;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

// Test-only lexical gate. No case ID, action labels or retrieval rank in the decision.
final class AdviceRelevance {
    private static final Set<String> STOP = Set.of(
            "the", "and", "for", "but", "are", "was", "were", "not", "from", "with", "without",
            "that", "this", "then", "has", "have", "had", "all", "one", "only", "after", "before",
            "when", "while", "during", "into", "out", "its", "new", "error", "errors", "failed",
            "failure", "reported", "reports", "service", "request", "status", "code", "returned");

    private static Set<String> terms(String text) {
        var result = new TreeSet<String>();
        for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.length() < 3 || STOP.contains(word) || word.matches("[0-9]+")) continue;
            if (word.length() > 4 && word.endsWith("s") && !word.endsWith("ss")) {
                word = word.substring(0, word.length() - 1);
            }
            result.add(word);
        }
        return result;
    }

    static List<String> shared(String event, String chunk) {
        var overlap = terms(event);
        overlap.retainAll(terms(chunk));
        return List.copyOf(overlap);
    }

    static boolean keep(List<String> shared) {
        return shared.size() >= 2 || shared.stream().anyMatch(t ->
                t.length() >= 5 && t.matches(".*[a-z].*") && t.matches(".*[0-9].*"));
    }
}
