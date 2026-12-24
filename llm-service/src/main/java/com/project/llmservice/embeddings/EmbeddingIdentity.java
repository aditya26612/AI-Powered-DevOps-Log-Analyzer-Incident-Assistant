package com.project.llmservice.embeddings;

import com.project.llmservice.exception.ProviderException;
import com.project.llmservice.properties.OllamaProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.regex.Pattern;

/** Pin one embedding space for the process lifetime, including the in-memory index. */
@Component
public class EmbeddingIdentity {
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private final RestClient client;
    private final String model;
    private volatile String pinned;

    public EmbeddingIdentity(OllamaProperties properties) {
        String name = properties.getEmbedding().getOptions().getModel();
        model = name.lastIndexOf(':') <= name.lastIndexOf('/') ? name + ":latest" : name;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(2000);
        client = RestClient.builder().baseUrl(properties.getBaseUrl()).requestFactory(factory).build();
    }

    public String model() {
        return model;
    }

    public String digest() {
        if (pinned == null) {
            verify();
        }
        return pinned;
    }

    public void verify() {
        Inventory inventory;
        try {
            inventory = client.get().uri("/api/tags").retrieve().body(Inventory.class);
        } catch (RestClientException e) {
            throw new ProviderException("Embedding model inventory unavailable");
        }
        if (inventory != null && inventory.models() != null) {
            for (Entry entry : inventory.models()) {
                if (entry != null && model.equals(entry.name()) && entry.digest() != null
                        && DIGEST.matcher(entry.digest()).matches()) {
                    pin(entry.digest());
                    return;
                }
            }
        }
        throw new ProviderException("Embedding model digest unavailable");
    }

    private synchronized void pin(String current) {
        if (pinned == null) {
            pinned = current;
        } else if (!pinned.equals(current)) {
            throw new ProviderException("Embedding model changed. Restart and resynchronize the index.");
        }
    }

    public Map<String, String> stamp(Map<String, String> metadata) {
        var stamped = new HashMap<>(metadata);
        stamped.put("embeddingModel", model);
        stamped.put("embeddingDigest", digest());
        return stamped;
    }

    private record Inventory(List<Entry> models) {}
    private record Entry(String name, String digest) {}
}
