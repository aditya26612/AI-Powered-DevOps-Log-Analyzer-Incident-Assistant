package com.project.llmservice.properties;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;

@Validated
@Getter
@Setter
@ConfigurationProperties(prefix = "spring.ai.ollama")
public class OllamaProperties {

    public static final double MIN_TEMPERATURE = 0.0;
    public static final double MAX_TEMPERATURE = 2.0;
    public static final int MIN_NUM_PREDICT = 1;
    public static final int MAX_NUM_PREDICT = 4096;

    private String baseUrl;

    @Valid
    private Model chat = new Model();

    @Valid
    private Model embedding = new Model();

    @AssertTrue(message = "Ollama requires an HTTP(S) base URL with a host and valid port")
    public boolean isBaseUrlValid() {
        if (baseUrl == null) {
            return false;
        }
        try {
            URI uri = URI.create(baseUrl);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null
                    && !uri.getAuthority().endsWith(":") && uri.getPort() != 0 && uri.getPort() <= 65535;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Getter
    @Setter
    public static class Model {

        @Valid
        private Options options = new Options();

        @Getter
        @Setter
        public static class Options {

            @NotBlank
            @Pattern(regexp = "[\\w.-]+(?::[0-9]+(?=/))?(?:/[\\w.-]+)*(?::[\\w.-]+)?", message = "Invalid Ollama model name")
            private String model;

            private Double temperature;

            @Min(value = MIN_NUM_PREDICT, message = "Ollama num-predict must be between 1 and 4096")
            @Max(value = MAX_NUM_PREDICT, message = "Ollama num-predict must be between 1 and 4096")
            private Integer numPredict;

            @AssertTrue(message = "Ollama temperature must be finite and between 0.0 and 2.0")
            public boolean isTemperatureValid() {
                return temperature == null
                        || (Double.isFinite(temperature)
                                && temperature >= MIN_TEMPERATURE
                                && temperature <= MAX_TEMPERATURE);
            }
        }
    }
}