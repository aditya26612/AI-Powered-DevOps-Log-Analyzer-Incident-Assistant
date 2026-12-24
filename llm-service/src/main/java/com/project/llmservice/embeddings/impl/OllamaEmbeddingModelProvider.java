package com.project.llmservice.embeddings.impl;

import com.project.llmservice.embeddings.EmbeddingIdentity;
import com.project.llmservice.embeddings.EmbeddingModelProvider;
import com.project.llmservice.exception.ProviderException;
import jakarta.annotation.PreDestroy;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.*;

@Component
public class OllamaEmbeddingModelProvider implements EmbeddingModelProvider {

    private final EmbeddingModel embeddingModel;
    private final EmbeddingIdentity identity;
    private final long timeoutMillis;
    // A non-interruptible provider must not cause unbounded background work.
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), Thread.ofPlatform().daemon().name("ollama-embed-", 0).factory());

    public OllamaEmbeddingModelProvider(EmbeddingModel embeddingModel, EmbeddingIdentity identity,
            @Value("${rag.embedding.timeout:15s}") Duration timeout) {
        this.embeddingModel = embeddingModel;
        this.identity = identity;
        timeoutMillis = timeout.toMillis();
        if (timeoutMillis < 1) {
            throw new IllegalArgumentException("rag.embedding.timeout must be at least 1ms");
        }
    }

    @Override
    public float[] embed(String text) {
        Future<float[]> task;
        try {
            task = workers.submit(() -> {
                identity.digest(); // Pin before the first inference.
                float[] vector = embeddingModel.embed(text);
                identity.verify(); // Discard results after a model change.
                return vector;
            });
        } catch (RejectedExecutionException e) {
            throw new ProviderException("Embedding capacity unavailable");
        }
        try {
            return task.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new ProviderException("Embedding deadline exceeded");
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new ProviderException("Embedding interrupted");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ProviderException failure) {
                throw failure;
            }
            throw new ProviderException("Failed to generate embedding using Ollama");
        }
    }

    @PreDestroy
    public void shutdown() {
        workers.shutdownNow();
    }
}
