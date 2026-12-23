package com.project.llmservice.properties;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Getter
@Validated
@Setter
@ConfigurationProperties(prefix = "llm")
public class ApplicationProperties {

    @NotBlank
    @Pattern(regexp = "(?i)OLLAMA", message = "Only Ollama is supported")
    private String provider;
}
