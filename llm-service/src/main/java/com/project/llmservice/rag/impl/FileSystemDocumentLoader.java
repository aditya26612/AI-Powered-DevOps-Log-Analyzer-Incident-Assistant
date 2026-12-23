package com.project.llmservice.rag.impl;

import com.project.llmservice.rag.DocumentLoader;
import com.project.llmservice.rag.KnowledgeDocument;
import com.project.llmservice.rag.ResourceDocumentLoader;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

// Legacy fixed classpath list. Only ResourceDocumentLoader is registered with Spring.
public class FileSystemDocumentLoader implements DocumentLoader {

    @Override
    public List<KnowledgeDocument> load() {
        try {
            return ResourceDocumentLoader.loadResources(
                    new ClassPathResource("knowledge/kubernetes.md"),
                    new ClassPathResource("knowledge/docker.md"),
                    new ClassPathResource("knowledge/spring-boot.md"),
                    new ClassPathResource("knowledge/database.md"));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load knowledge documents", e);
        }
    }
}
