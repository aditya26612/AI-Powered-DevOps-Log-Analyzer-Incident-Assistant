package com.project.llmservice.prompt;

import com.project.llmservice.exception.PromptValidationException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class PromptBuilder {

    private final PromptTemplateLoader promptTemplateLoader;
    private final PromptValidator promptValidator;

    public String build(PromptType promptType, PromptContext context) {
        String template = promptTemplateLoader.load(promptType);
        promptValidator.validateInputs(template, context);

        // Only the original template is scanned. Inserted log and runbook text is literal.
        StringBuilder output = new StringBuilder();
        Set<String> used = new HashSet<>();
        int cursor = 0;
        int start;
        while ((start = template.indexOf("${", cursor)) >= 0) {
            append(output, template, cursor, start);
            int end = template.indexOf('}', start + 2);
            if (end < 0) {
                throw new PromptValidationException("Unclosed prompt variable.");
            }
            String name = template.substring(start + 2, end);
            String value = resolve(name, context);
            used.add(name);
            append(output, value, 0, value.length());
            cursor = end + 1;
        }
        append(output, template, cursor, template.length());
        promptValidator.validateRequiredVariables(used);
        return output.toString();
    }

    private void append(StringBuilder output, String text, int start, int end) {
        promptValidator.checkLength((long) output.length() + (end - start));
        output.append(text, start, end);
    }

    private static String resolve(String name, PromptContext context) {
        return switch (name) {
            case "timestamp" -> context.getTimestamp();
            case "level" -> context.getLevel();
            case "serviceName" -> context.getServiceName();
            case "message" -> context.getMessage();
            case "prediction" -> String.valueOf(context.getPrediction());
            case "predictionLabel" -> String.valueOf(context.getPredictionLabel());
            case "decisionScore" -> String.valueOf(context.getDecisionScore());
            case "modelVersion" -> String.valueOf(context.getModelVersion());
            case "retrievedContext" -> Objects.toString(context.getRetrievedContext(), "");
            default -> throw new PromptValidationException("Invalid prompt variable.");
        };
    }
}
