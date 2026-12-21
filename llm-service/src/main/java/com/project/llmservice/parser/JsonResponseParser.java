package com.project.llmservice.parser;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.project.llmservice.core.enums.Severity;
import com.project.llmservice.dto.response.LlmAnalysisResponse;
import com.project.llmservice.exception.ResponseParsingException;
import org.springframework.stereotype.Component;

@Component
public class JsonResponseParser implements ResponseParser {

    private final ObjectReader reader;

    public JsonResponseParser(ObjectMapper mapper) {
        // Keep strict model-output rules local to this reader.
        reader = mapper.readerFor(JsonNode.class)
                .withoutFeatures(JsonReadFeature.values())
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @Override
    public LlmAnalysisResponse parse(String response) {
        if (response == null || response.isBlank()) {
            throw new ResponseParsingException("Missing LLM response.");
        }

        JsonNode object;
        try {
            object = reader.readValue(response);
        } catch (JsonProcessingException e) {
            // Jackson diagnostics can include fragments of sensitive model output.
            throw new ResponseParsingException("Invalid LLM response JSON.");
        }

        // Four distinct keys plus the required lookups exclude unexpected fields.
        if (object == null || !object.isObject() || object.size() != 4) {
            throw new ResponseParsingException("Invalid LLM response structure.");
        }

        String severity = requiredText(object, "severity");
        try {
            Severity.valueOf(severity);
        } catch (IllegalArgumentException e) {
            throw new ResponseParsingException("Invalid LLM response severity.");
        }

        return LlmAnalysisResponse.builder()
                .summary(requiredText(object, "summary"))
                .rootCause(requiredText(object, "rootCause"))
                .severity(severity)
                .recommendation(requiredText(object, "recommendation"))
                .build();
    }

    private static String requiredText(JsonNode object, String field) {
        String value = object.path(field).textValue();
        if (value == null || value.isBlank()) {
            throw new ResponseParsingException("Expected a nonblank string for " + field + ".");
        }
        return value;
    }
}
