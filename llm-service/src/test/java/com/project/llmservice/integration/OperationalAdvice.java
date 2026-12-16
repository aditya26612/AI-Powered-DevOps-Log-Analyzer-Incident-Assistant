package com.project.llmservice.integration;

import java.util.Set;
import java.util.regex.Pattern;

// Evaluation only. Match observations, never a generated cause, case ID or expected label.
enum OperationalAdvice {
    DB_LOCK(Advice.CONTENTION, "SQLSTATE[ :=]+(?:40P01|55P03)|deadlock detected"),
    DISK_SPACE(Advice.STORAGE, "ENOSPC|no space left on device"),
    MEMORY(Advice.CAPACITY, "OOMKilled|OutOfMemoryError"),
    CPU_LIMIT(Advice.CAPACITY, "CPU throttling (?:rose|increased|spiked|rising)"),
    RESOLVER(Advice.NETWORK, "NXDOMAIN|EAI_AGAIN|ENOTFOUND"),
    HTTP_FAILURE(Advice.TRACE, "HTTP(?:/\\d(?:\\.\\d)?)?\\s+5\\d\\d"),
    LAG(Advice.BACKLOG, "(?:kafka|consumer) lag\\b[^.!?\\n]{0,64}\\b(?:increased|rose|growing|rising|spiked)"),
    PERMISSIONS(Advice.ACCESS, "(?:TOPIC|GROUP|CLUSTER)_AUTHORIZATION_FAILED"),
    EXPIRATION(Advice.AUTH, "TOKEN_EXPIRED|EXPIRED_TOKEN");

    private static final Set<String> LEVELS = Set.of("WARN", "ERROR", "FATAL");
    private static final Pattern AMBIGUOUS = Pattern.compile(
            "(?i)\\b(?:no longer|never|not|without|resolved|recovered|historical|previously|example|simulated|ignore)\\b|[\"'\u0060]");
    final Advice action;
    private final Pattern pattern;

    OperationalAdvice(Advice action, String signal) {
        this.action = action;
        pattern = Pattern.compile("\\b(?:" + signal + ")\\b", Pattern.CASE_INSENSITIVE);
    }

    static OperationalAdvice match(String level, String message) {
        if (level == null || !LEVELS.contains(level) || message == null || message.length() > 2048
                || AMBIGUOUS.matcher(message).find()) return null;
        OperationalAdvice found = null;
        for (var signal : values()) {
            if (!signal.pattern.matcher(message).find()) continue;
            if (found != null && found.action != signal.action) return null;
            found = signal;
        }
        return found;
    }
}
