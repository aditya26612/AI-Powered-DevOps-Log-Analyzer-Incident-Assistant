package com.project.llmservice.properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderStartupTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({ApplicationProperties.class, OllamaProperties.class})
    static class Settings {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Settings.class)
            .withPropertyValues("llm.provider=ollama",
                    "spring.ai.ollama.base-url=http://127.0.0.1:1",
                    "spring.ai.ollama.chat.options.model=phi3:mini",
                    "spring.ai.ollama.embedding.options.model=nomic-embed-text:latest");

    @Test
    void acceptsValidConfigurationWithoutContactingOllama() {
        runner.run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void bindsRelaxedGenerationOptionEnvironmentVariables() {
        runner.withInitializer(context -> org.springframework.boot.test.util.TestPropertyValues
                        .of("SPRING_AI_OLLAMA_CHAT_OPTIONS_NUMPREDICT=256")
                        .applyTo(context.getEnvironment(), org.springframework.boot.test.util.TestPropertyValues.Type.SYSTEM_ENVIRONMENT))
                .withPropertyValues(
                        "spring.ai.ollama.chat.options.temperature=0.0",
                        "spring.ai.ollama.chat.options.num-predict=192")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    OllamaProperties properties = context.getBean(OllamaProperties.class);
                    assertThat(properties.getChat().getOptions().getTemperature()).isEqualTo(0.0);
                    assertThat(properties.getChat().getOptions().getNumPredict()).isEqualTo(256);
                });
        runner.withPropertyValues(
                        "spring.ai.ollama.chat.options.temperature=0.4",
                        "spring.ai.ollama.chat.options.num-predict=384")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    OllamaProperties properties = context.getBean(OllamaProperties.class);
                    assertThat(properties.getChat().getOptions().getTemperature()).isEqualTo(0.4);
                    assertThat(properties.getChat().getOptions().getNumPredict()).isEqualTo(384);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "llm.provider=", "llm.provider=unsupported",
            "spring.ai.ollama.base-url=", "spring.ai.ollama.base-url=file:///tmp",
            "spring.ai.ollama.base-url=http://localhost:99999",
            "spring.ai.ollama.base-url=http://user@localhost",
            "spring.ai.ollama.base-url=http://bad host",
            "spring.ai.ollama.chat.options.model=", "spring.ai.ollama.chat.options.model=phi3:",
            "spring.ai.ollama.chat.options.temperature=-0.1",
            "spring.ai.ollama.chat.options.temperature=2.1",
            "spring.ai.ollama.chat.options.temperature=NaN",
            "spring.ai.ollama.chat.options.temperature=Infinity",
            "spring.ai.ollama.chat.options.num-predict=0",
            "spring.ai.ollama.chat.options.num-predict=-1",
            "spring.ai.ollama.chat.options.num-predict=4097",
            "spring.ai.ollama.embedding.options.model=", "spring.ai.ollama.embedding.options.model=bad name"
    })
    void rejectsInvalidConfigurationDuringBinding(String setting) {
        runner.withPropertyValues(setting).run(context ->
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
    }
}
