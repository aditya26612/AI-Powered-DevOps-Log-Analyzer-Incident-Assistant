package com.project.llmservice.parser;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.llmservice.dto.response.LlmAnalysisResponse;
import com.project.llmservice.exception.ResponseParsingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class JsonResponseParserTest {

    private JsonResponseParser parser;

    @BeforeEach
    void setUp() {
        parser = new JsonResponseParser(new ObjectMapper());
    }

    @Test
    void shouldParseValidJsonResponse() {

        String json = """
                {
                    "summary": "Database connection failed.",
                    "rootCause": "PostgreSQL is unreachable.",
                    "severity": "CRITICAL",
                    "recommendation": "Verify database availability."
                }
                """;

        LlmAnalysisResponse response = parser.parse(json);

        assertNotNull(response);
        assertEquals("Database connection failed.", response.getSummary());
        assertEquals("PostgreSQL is unreachable.", response.getRootCause());
        assertEquals("CRITICAL", response.getSeverity());
        assertEquals(
                "Verify database availability.",
                response.getRecommendation()
        );
    }

    private static final String VALID = """
            {"summary":"timeout","rootCause":"line one\\nline two",
             "severity":"HIGH","recommendation":"Check the database."}
            """;

    @ParameterizedTest
    @ValueSource(strings = {"LOW", "MEDIUM", "HIGH", "CRITICAL"})
    void acceptsExactSeverityAndPreservesMultilineText(String severity) {
        var result = parser.parse(" \n" + VALID.replace("HIGH", severity) + "\t");
        assertEquals(severity, result.getSeverity());
        assertEquals("line one\nline two", result.getRootCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "EXTREME", "high", " HIGH", "HIGH ", "1", "null"})
    void rejectsInvalidSeverity(String severity) {
        reject(VALID.replace("HIGH", severity));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \n\t", "null", "true", "42", "\"text\"", "[]", "{}", "{\"summary\":"})
    void rejectsMissingMalformedOrNonObjectResponses(String input) {
        reject(input);
    }

    @ParameterizedTest
    @ValueSource(strings = {"summary", "rootCause", "severity", "recommendation"})
    void requiresEveryFieldToBeANonblankString(String field) throws Exception {
        var mapper = new ObjectMapper();
        var fields = mapper.readValue(VALID, com.fasterxml.jackson.databind.node.ObjectNode.class);
        fields.remove(field);
        reject(fields.toString());
        fields.put("unexpected", "other");
        reject(fields.toString());
        fields.remove("unexpected");
        for (String value : new String[]{"null", "\"\"", "\" \\t\\n\"", "1", "true", "[]", "{}"}) {
            fields.set(field, mapper.readTree(value));
            reject(fields.toString());
        }
    }

    @Test
    void rejectsExtraOrDuplicateKeysAndTrailingContent() {
        reject(VALID.replace("}", ",\"extra\":\"data\"}"));
        reject(VALID.replace("}", ",\"severity\":\"LOW\"}"));
        reject(VALID + VALID);
        reject(VALID + "null");
        reject(VALID + "extra text");
        reject("```json\n" + VALID + "```");
        reject("[ " + VALID + " ]");
    }

    @Test
    void rejectsJsonExtensionsWithoutChangingTheSharedMapper() throws Exception {
        var mapper = new ObjectMapper().enable(com.fasterxml.jackson.core.JsonParser.Feature.ALLOW_COMMENTS);
        parser = new JsonResponseParser(mapper);
        String commented = "/* comment */" + VALID;
        reject(commented);
        assertTrue(mapper.readTree(commented).isObject());
        reject(VALID.replace("}", ",}"));
        reject(VALID.replace('"', '\''));
    }

    @Test
    void doesNotExposeProviderTextThroughExceptions() {
        var failure = assertThrows(ResponseParsingException.class, () -> parser.parse("privateMarker"));
        assertFalse(failure.getMessage().contains("privateMarker"));
        assertNull(failure.getCause());
    }

    private void reject(String input) {
        assertThrows(ResponseParsingException.class, () -> parser.parse(input));
    }
}
