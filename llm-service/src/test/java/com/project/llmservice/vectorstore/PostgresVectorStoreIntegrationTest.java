package com.project.llmservice.vectorstore;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.llmservice.embeddings.EmbeddingIdentity;
import com.project.llmservice.rag.KnowledgeDocument;
import com.project.llmservice.rag.PackagedRunbooks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Opt-in loopback fixture, dedicated phase48 database/role with pgvector installed.
 * Every test gets a fresh connection and a session-local table. No application datasource.
 */
@EnabledIfEnvironmentVariable(named = "DI_PG_TEST_PORT", matches = "[0-9]{1,5}")
class PostgresVectorStoreIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Transactions {}

    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;
    private PostgresVectorStore store;

    @BeforeEach
    void setup() {
        String url = "jdbc:postgresql://127.0.0.1:" + System.getenv("DI_PG_TEST_PORT")
                + "/phase48?connectTimeout=3&socketTimeout=10";
        dataSource = new SingleConnectionDataSource(url, "phase48", System.getenv("DI_PG_TEST_PASSWORD"), true);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TEMP TABLE knowledge_chunks (
                    document_id varchar(255) NOT NULL UNIQUE,
                    content text NOT NULL, metadata jsonb, embedding vector(768) NOT NULL,
                    created_at timestamptz DEFAULT CURRENT_TIMESTAMP,
                    updated_at timestamptz DEFAULT CURRENT_TIMESTAMP
                )
                """);
        var identity = mock(EmbeddingIdentity.class);
        when(identity.model()).thenReturn("test-model");
        when(identity.digest()).thenReturn("test-digest");
        when(identity.stamp(anyMap())).thenAnswer(call -> call.getArgument(0));
        TestPropertyValues.of("rag.vector-store=postgres").applyTo(context);
        context.register(Transactions.class);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(dataSource));
        context.registerBean(PostgresVectorStore.class,
                () -> new PostgresVectorStore(jdbc, new ObjectMapper(), identity));
        context.refresh();
        store = context.getBean(PostgresVectorStore.class);
    }

    @AfterEach
    void close() {
        context.close();
        if (dataSource != null) dataSource.destroy();
    }

    private EmbeddedDocument chunk(String source, String id, String content) {
        float[] vector = new float[768];
        vector[0] = 1f;
        return new EmbeddedDocument(KnowledgeDocument.builder().id(id).content(content)
                .metadata(source == null ? Map.of() : Map.of("sourceDocumentId", source)).build(), vector);
    }

    private void add(EmbeddedDocument row) {
        store.add(row.document(), row.embedding());
    }

    private List<Map<String, Object>> snapshot() {
        return jdbc.queryForList("""
                SELECT document_id, content, metadata::text, embedding::text, created_at, updated_at
                FROM knowledge_chunks ORDER BY document_id
                """);
    }

    @Test
    void eligibilityPrecedesDistanceAndLimitEvenWithForeignRowsAndStaleVectors() {
        for (String id : List.of("unrelated", "removed", "obsolete", "edited", "wrong-model", "wrong-digest")) {
            add(chunk("foreign", id, "same"));
        }
        var approved = new java.util.ArrayList<KnowledgeDocument>();
        for (String id : List.of("a", "b", "c")) {
            var row = chunk("misleading", id, "same");
            var vector = row.embedding();
            vector[1] = 0.5f;
            store.add(row.document(), vector);
            approved.add(chunk(id, id, "same").document());
        }
        approved.add(chunk("edited", "edited", "same ").document());
        approved.add(chunk("wrong-model", "wrong-model", "same").document());
        approved.add(chunk("wrong-digest", "wrong-digest", "same").document());
        jdbc.update("""
                UPDATE knowledge_chunks SET metadata = metadata || jsonb_build_object(
                    'embeddingModel', CASE WHEN document_id='wrong-model' THEN 'other' ELSE 'test-model' END,
                    'embeddingDigest', CASE WHEN document_id='wrong-digest' THEN 'other' ELSE 'test-digest' END)
                """);
        var before = snapshot();
        var query = chunk("q", "q", "query").embedding();
        var corpus = new PackagedRunbooks(() -> approved, List::of);
        assertTrue(store.search(query, 3).stream().allMatch(hit -> hit.getScore() > 0.99));
        var hits = store.searchPackaged(query, 3, corpus);
        assertEquals(List.of("a", "b", "c"), hits.stream()
                .map(hit -> hit.getDocument().getMetadata().get("sourceDocumentId")).toList());
        assertTrue(hits.stream().allMatch(hit -> hit.getScore() < 0.90));
        assertTrue(store.searchPackaged(query, 3, new PackagedRunbooks(List::of, List::of)).isEmpty());
        assertEquals(before, snapshot());
    }

    private Timestamp updated() {
        return jdbc.queryForObject("SELECT updated_at FROM knowledge_chunks", Timestamp.class);
    }

    @Test
    void singleAndBatchUpdatesRefreshModificationTimeAndKeepCreationTime() {
        add(chunk("a", "a-0", "original"));
        var created = jdbc.queryForObject("SELECT created_at FROM knowledge_chunks", Timestamp.class);
        jdbc.update("UPDATE knowledge_chunks SET updated_at = '2000-01-01'");
        var initial = updated();
        add(chunk("a", "a-0", "edited"));
        assertTrue(updated().after(initial));
        jdbc.update("UPDATE knowledge_chunks SET updated_at = '2000-01-01'");
        var changed = chunk("a", "a-0", "edited");
        float[] vector = changed.embedding();
        vector[1] = 1;
        var revision = new EmbeddedDocument(changed.document(), vector);
        store.synchronize(List.of(revision), Set.of("a"));
        assertTrue(updated().after(initial));
        var modified = updated();
        store.synchronize(List.of(revision), Set.of("a"));
        assertEquals(modified, updated());
        assertEquals(created, jdbc.queryForObject("SELECT created_at FROM knowledge_chunks", Timestamp.class));
    }

    @Test
    void prunesOnlySupersededChunksOfRepresentedSourcesAndReplayIsStable() {
        add(chunk("a", "a-0", "old"));
        add(chunk("a", "a-1", "obsolete"));
        add(chunk("b", "b-0", "unrelated"));
        add(chunk(null, "legacy", "unowned"));
        var current = List.of(chunk("a", "a-0", "new"), chunk("c", "c-0", "added"));
        store.synchronize(current, Set.of("a", "c"));
        assertEquals(List.of("new", "unrelated", "added", "unowned"),
                jdbc.queryForList("SELECT content FROM knowledge_chunks ORDER BY document_id", String.class));
        var first = snapshot();
        store.synchronize(current, Set.of("a", "c"));
        assertEquals(first, snapshot());
    }

    @Test
    void incompleteScopeCannotRemoveAWholeSource() {
        add(chunk("b", "b-0", "keep"));
        var before = snapshot();
        assertThrows(IllegalArgumentException.class, () -> store.synchronize(
                List.of(chunk("a", "a-0", "new")), Set.of("a", "b")));
        assertEquals(before, snapshot());
    }

    @Test
    void foreignIdConflictRollsBackEarlierBatchWrites() {
        add(chunk("b", "taken", "keep"));
        add(chunk(null, "legacy", "unowned"));
        var before = snapshot();
        assertThrows(IllegalStateException.class, () -> add(chunk("a", "taken", "replacement")));
        assertThrows(IllegalStateException.class, () -> add(chunk("a", "legacy", "replacement")));
        assertThrows(IllegalStateException.class, () -> store.synchronize(
                List.of(chunk("a", "a-0", "new"), chunk("a", "taken", "replacement")), Set.of("a")));
        assertEquals(before, snapshot());
    }

    @Test
    void databaseFailureDuringPruningRollsBackUpdatesInsertsAndTimestamps() {
        add(chunk("a", "a-0", "original"));
        add(chunk("a", "a-1", "obsolete"));
        jdbc.execute("CREATE TEMP TABLE retained (id text REFERENCES pg_temp.knowledge_chunks(document_id))");
        jdbc.update("INSERT INTO retained VALUES ('a-1')");
        var before = snapshot();
        assertThrows(DataIntegrityViolationException.class, () -> store.synchronize(
                List.of(chunk("a", "a-0", "edited"), chunk("a", "a-2", "new")), Set.of("a")));
        assertEquals(before, snapshot());
    }
}
