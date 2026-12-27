package com.project.llmservice.vectorstore;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.llmservice.embeddings.EmbeddingIdentity;
import com.project.llmservice.embeddings.EmbeddingService;
import com.project.llmservice.rag.HybridRetriever;
import com.project.llmservice.rag.KnowledgeDocument;
import com.project.llmservice.rag.VectorRetriever;
import com.project.llmservice.rag.bm25.BM25Retriever;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VectorSafetyTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EmbeddingIdentity identity = mock(EmbeddingIdentity.class);
    private final PostgresVectorStore postgres = new PostgresVectorStore(jdbc, new ObjectMapper(), identity);
    private final KnowledgeDocument doc = KnowledgeDocument.builder().id("a-0").content("failure")
            .metadata(Map.of("sourceDocumentId", "a")).build();

    @Test
    void bothBackendsRejectZeroForAddSyncAndSearch() {
        float[] zero = new float[768];
        zero[0] = -0.0f;
        for (VectorStore store : List.of(postgres, new InMemoryVectorStore())) {
            assertThrows(IllegalArgumentException.class, () -> store.add(doc, zero));
            assertThrows(IllegalArgumentException.class, () -> store.synchronize(
                    List.of(new EmbeddedDocument(doc, zero)), Set.of("a")));
            assertThrows(IllegalArgumentException.class, () -> store.search(zero, 3));
            assertThrows(IllegalArgumentException.class, () -> store.search(zero, Integer.MAX_VALUE));
        }
        verifyNoInteractions(jdbc, identity);
    }

    @Test
    void excessiveTopKIsRejectedBeforeEitherRetrieverOrEmbedding() {
        var service = mock(EmbeddingService.class);
        var vectors = new VectorStoreService(service, postgres);
        var dense = mock(VectorRetriever.class);
        var sparse = mock(BM25Retriever.class);
        var hybrid = new HybridRetriever(dense, sparse);
        assertThrows(IllegalArgumentException.class, () -> hybrid.retrieve("query", 101));
        assertThrows(IllegalArgumentException.class, () -> vectors.search("query", 101));
        verifyNoInteractions(jdbc, service, dense, sparse);
    }

    @Test
    void rejectsInvalidProviderOutputButAllowsSmallNonzeroValues() {
        var service = new EmbeddingService(text -> new float[]{0, -0f});
        assertThrows(IllegalArgumentException.class, () -> service.embed("query"));
        var good = new EmbeddingService(text -> new float[]{Float.MIN_VALUE});
        assertEquals(Float.MIN_VALUE, good.embed("query")[0]);
    }

    @Test
    void postgresScopesCandidatesByBothIdentityFieldsBeforeRanking() {
        when(identity.model()).thenReturn("model:latest");
        when(identity.digest()).thenReturn("a".repeat(64));
        float[] query = new float[768];
        query[1] = 1;
        postgres.search(query, 100);
        verify(jdbc).query(argThat((String sql) -> sql.contains("WHERE metadata->>'embeddingModel' = ?")
                        && sql.contains("AND metadata->>'embeddingDigest' = ?")
                        && sql.indexOf("embeddingDigest") < sql.indexOf("ORDER BY")),
                any(RowMapper.class), anyString(), eq("model:latest"), eq("a".repeat(64)), anyString(), eq(100));
    }
}
