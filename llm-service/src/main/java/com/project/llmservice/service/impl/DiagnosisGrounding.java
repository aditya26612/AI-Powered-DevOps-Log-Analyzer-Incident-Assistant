package com.project.llmservice.service.impl;

import com.project.llmservice.dto.response.LlmAnalysisResponse;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Conservative post-parse checks. A runbook example is never incident evidence. */
final class DiagnosisGrounding {
    static final String UNKNOWN = "The underlying cause is not established by the log.";
    static final String CHECK = "Review the original log and related events before taking action.";
    private static final Pattern SPECIFIC = Pattern.compile(
            "(?i)(?<![a-z0-9_])(?:\\d+(?:\\.\\d+)*(?=(?:ms|s|m|h|mib|gib|mb|gb|kb|b|%|\\b))|[\\w$]+Exception|kubernetes|docker|postgresql|pgbouncer|pgadmin|pgbadger|tomcat|nginx|redis|mysql|kafka|selinux|datasource)\\b");
    private static final Pattern SPECIFIC_UNIT_NUM = Pattern.compile(
            "(?i)(?<![a-z0-9_])(\\d+(?:\\.\\d+)*)(?:ms|s|m|h|mib|gib|mb|gb|kb|b)?(?![a-z0-9_])");
    private static final Pattern TIMEOUT = Pattern.compile("(?i)\\b(?:timeouts?|timed?\\s*out|timing\\s+out|deadline\\s+exceeded)\\b");
    private static final Pattern IMPACT = Pattern.compile("(?i)\\b(?:outage|disruption|data loss|downtime)\\b");
    private static final Pattern UNSAFE_ACTION = Pattern.compile(
            "(?i)\\b(?:kill(?:ing)?|terminat(?:e|ing)|delet(?:e|ing)|disabl(?:e|ing)|drop(?:ping)?|purge|shutdown|restart(?:ing)?|reboot|adjust|increase|decrease|reconfigure|modify|chmod|chown|chcon)\\b");

    private DiagnosisGrounding() {}

    static LlmAnalysisResponse apply(String message, LlmAnalysisResponse parsed) {
        String evidence = message.toLowerCase(Locale.ROOT);
        var facts = new HashSet<String>();
        SPECIFIC.matcher(evidence).results().forEach(m -> facts.add(m.group()));
        SPECIFIC_UNIT_NUM.matcher(evidence).results().forEach(m -> facts.add(m.group(1)));
        String cause = parsed.getRootCause().strip();
        // Require a contiguous log excerpt, without importing new assertions from the model.
        if (cause.length() < 4 || !message.contains(cause)) {
            cause = UNKNOWN;
        }
        String summary = parsed.getSummary();
        if (unsupported(facts, summary)
                || (TIMEOUT.matcher(summary).find() && !TIMEOUT.matcher(message).find())
                || (IMPACT.matcher(summary).find() && !IMPACT.matcher(message).find())) {
            summary = "The reported event requires review against the original log.";
        }
        String advice = parsed.getRecommendation();
        if (unsupported(facts, advice) || UNSAFE_ACTION.matcher(advice).find()) {
            advice = CHECK;
        }
        return LlmAnalysisResponse.builder().summary(summary).rootCause(cause)
                .severity(parsed.getSeverity()).recommendation(advice).build();
    }

    private static boolean unsupported(Set<String> facts, String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        var terms = SPECIFIC.matcher(lower);
        while (terms.find()) {
            if (!facts.contains(terms.group())) {
                return true;
            }
        }
        var nums = SPECIFIC_UNIT_NUM.matcher(lower);
        while (nums.find()) {
            if (!facts.contains(nums.group(1))) {
                return true;
            }
        }
        return false;
    }
}
