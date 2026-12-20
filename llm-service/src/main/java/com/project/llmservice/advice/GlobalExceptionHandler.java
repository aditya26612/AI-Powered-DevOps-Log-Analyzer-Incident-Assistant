package com.project.llmservice.advice;

import com.project.llmservice.dto.response.ErrorResponse;
import com.project.llmservice.exception.LlmException;
import com.project.llmservice.exception.PromptException;
import com.project.llmservice.exception.PromptTemplateNotFoundException;
import com.project.llmservice.exception.ProviderException;
import com.project.llmservice.exception.ResponseParsingException;
import com.project.llmservice.exception.RetrievalException;
import com.project.llmservice.exception.ValidationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(PromptTemplateNotFoundException.class)
    public ResponseEntity<ErrorResponse> handlePromptTemplateNotFound(
            PromptTemplateNotFoundException exception) {

        return buildResponse(
                "PROMPT_TEMPLATE_NOT_FOUND",
                "Analysis template unavailable.",
                HttpStatus.INTERNAL_SERVER_ERROR
        );
    }

    @ExceptionHandler(PromptException.class)
    public ResponseEntity<ErrorResponse> handlePromptException(
            PromptException exception) {

        return buildResponse(
                "PROMPT_ERROR",
                "Could not prepare the analysis.",
                HttpStatus.INTERNAL_SERVER_ERROR
        );
    }

    @ExceptionHandler(ProviderException.class)
    public ResponseEntity<ErrorResponse> handleProviderException(
            ProviderException exception) {

        return buildResponse(
                "LLM_PROVIDER_ERROR",
                "Analysis provider unavailable.",
                HttpStatus.BAD_GATEWAY
        );
    }

    @ExceptionHandler(ResponseParsingException.class)
    public ResponseEntity<ErrorResponse> handleResponseParsingException(
            ResponseParsingException exception) {

        return buildResponse(
                "RESPONSE_PARSING_ERROR",
                "Invalid analysis response.",
                HttpStatus.INTERNAL_SERVER_ERROR
        );
    }

    @ExceptionHandler(RetrievalException.class)
    public ResponseEntity<ErrorResponse> handleRetrievalException(
            RetrievalException exception) {

        return buildResponse(
                "RETRIEVAL_ERROR",
                "Knowledge retrieval failed.",
                HttpStatus.INTERNAL_SERVER_ERROR
        );
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<ErrorResponse> handleValidationException(
            ValidationException exception) {

        return buildResponse(
                "VALIDATION_ERROR",
                "Invalid analysis request.",
                HttpStatus.BAD_REQUEST
        );
    }

    @ExceptionHandler(LlmException.class)
    public ResponseEntity<ErrorResponse> handleLlmException(
            LlmException exception) {

        return buildResponse(
                "LLM_ERROR",
                "Analysis failed.",
                HttpStatus.INTERNAL_SERVER_ERROR
        );
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<ErrorResponse> handleInvalidRequest() {
        return buildResponse("VALIDATION_ERROR", "Invalid analysis request.", HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception exception) {
        // Preserve Spring's HTTP semantics (e.g. 405 Allow) without exposing its error detail.
        if (exception instanceof org.springframework.web.ErrorResponse webError) {
            return ResponseEntity.status(webError.getStatusCode())
                    .headers(webError.getHeaders())
                    .body(ErrorResponse.of("REQUEST_ERROR", "Request could not be processed."));
        }
        return buildResponse("INTERNAL_ERROR", "Request could not be processed.", HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private ResponseEntity<ErrorResponse> buildResponse(String code, String message, HttpStatus status) {
        return ResponseEntity.status(status).body(ErrorResponse.of(code, message));
    }
}
