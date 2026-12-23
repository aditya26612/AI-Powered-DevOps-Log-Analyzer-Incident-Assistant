package com.project.llmservice.health;

import com.project.llmservice.properties.OllamaProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;

@Component
public class ProviderHealthChecker {

    private final String chatModel;
    private final String embeddingModel;
    private final RestClient client;

    public ProviderHealthChecker(OllamaProperties ollama) {
        this.chatModel = ollama.getChat().getOptions().getModel();
        this.embeddingModel = ollama.getEmbedding().getOptions().getModel();
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(700));
        requestFactory.setReadTimeout(Duration.ofMillis(700));
        this.client = RestClient.builder().baseUrl(ollama.getBaseUrl()).requestFactory(requestFactory).build();
    }

    public boolean isHealthy() {
        var installed = models("/api/tags");
        return contains(installed, chatModel) && contains(installed, embeddingModel);
    }

    // Residency is informational. Ollama can load an installed model on demand.
    public boolean isChatModelLoaded() {
        return contains(models("/api/ps"), chatModel);
    }

    private List<OllamaModel> models(String path) {
        try {
            var result = client.get().uri(path).retrieve().toEntity(OllamaModels.class);
            var body = result.getBody();
            if (result.getStatusCode().value() == 200 && body != null && body.models() != null) {
                return body.models();
            }
        } catch (RestClientException ignored) {
            // A failed probe must not expose the provider response.
        }
        return List.of();
    }

    private boolean contains(List<OllamaModel> models, String configured) {
        String name = configured.lastIndexOf(':') <= configured.lastIndexOf('/') ? configured + ":latest" : configured;
        return models.stream().anyMatch(model -> model != null && name.equals(model.name()));
    }

    private record OllamaModels(List<OllamaModel> models) {}
    private record OllamaModel(String name) {}
}
