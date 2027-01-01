package com.project.llmservice.rag;

import com.project.llmservice.rag.splitter.SimpleDocumentSplitter;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CanonicalizationTest {

    private static final String LF_MARKDOWN = """
            # Runbook Title

            Paragraph one with  double spaces and trailing space.\s

            ```bash
              echo "hello"  
              psql -c "SELECT 1;"
            ```

            Paragraph two ends here.
            """.stripTrailing() + "\n";

    @Test
    void lfCrlfLoneCrAndMixedProduceIdenticalCanonicalContentAndChunks() throws Exception {
        String crlf = LF_MARKDOWN.replace("\n", "\r\n");
        String loneCr = LF_MARKDOWN.replace("\n", "\r");
        String mixed = LF_MARKDOWN
                .replace("Title\n\n", "Title\r\n\r")
                .replace("```bash\n", "```bash\r\n")
                .replace("echo \"hello\"  \n", "echo \"hello\"  \r")
                .replace("here.\n", "here.\r\n");

        var splitter = new SimpleDocumentSplitter(80, 15);
        List<KnowledgeDocument> baselineChunks = null;

        for (String variant : List.of(LF_MARKDOWN, crlf, loneCr, mixed)) {
            var loaded = ResourceDocumentLoader.loadResources(resource("sample.md", variant));
            assertEquals(1, loaded.size());
            assertEquals("sample.md", loaded.getFirst().getId());
            assertEquals(LF_MARKDOWN, loaded.getFirst().getContent());
            assertEquals(-1, loaded.getFirst().getContent().indexOf('\r'));

            var chunksFromLoader = splitter.split(loaded.getFirst());
            var rawDoc = KnowledgeDocument.builder()
                    .id("sample.md")
                    .content(variant)
                    .metadata(Map.of("source", "sample.md"))
                    .build();
            var chunksFromRaw = splitter.split(rawDoc);

            assertChunkListsIdentical(chunksFromLoader, chunksFromRaw);
            if (baselineChunks == null) {
                baselineChunks = chunksFromLoader;
            } else {
                assertChunkListsIdentical(baselineChunks, chunksFromLoader);
            }
        }
    }

    @Test
    void deterministicOrderingAndStableSourceIdsRegardlessOfResourceOrder() throws Exception {
        var r1 = resource("alpha.md", "Alpha\r\ncontent\r\n");
        var r2 = resource("beta.md", "Beta\rcontent\n");
        var r3 = resource("gamma.md", "Gamma\ncontent\r\n");

        var orderA = ResourceDocumentLoader.loadResources(r3, r1, r2);
        var orderB = ResourceDocumentLoader.loadResources(r2, r3, r1);

        assertEquals(List.of("alpha.md", "beta.md", "gamma.md"),
                orderA.stream().map(KnowledgeDocument::getId).toList());
        assertChunkListsIdentical(orderA, orderB);
    }

    @Test
    void packagedRunbooksCanonicalizeSnapshotButKeepStrictExactContentMatch() {
        var crlfDoc = KnowledgeDocument.builder()
                .id("runbook.md")
                .content("Line one\r\nLine two\rLine three\n")
                .metadata(Map.of("source", "runbook.md"))
                .build();
        var canonicalDoc = KnowledgeDocument.builder()
                .id("runbook.md-chunk-0")
                .content("Line one\nLine two\nLine three\n")
                .metadata(Map.of("source", "runbook.md", "sourceDocumentId", "runbook.md", "chunkIndex", "0"))
                .build();
        var corpus = new PackagedRunbooks(() -> List.of(crlfDoc), new SimpleDocumentSplitter());

        assertEquals(1, corpus.sourceCount());
        assertTrue(corpus.matches(canonicalDoc));

        // Raw CRLF stored row must NOT match canonical LF snapshot (exact-match gate preserved).
        var rawCrlfChunk = KnowledgeDocument.builder()
                .id("runbook.md-chunk-0")
                .content("Line one\r\nLine two\nLine three\n")
                .metadata(Map.of("source", "runbook.md", "sourceDocumentId", "runbook.md", "chunkIndex", "0"))
                .build();
        assertFalse(corpus.matches(rawCrlfChunk));

        // Genuine content change must be rejected.
        var editedChunk = KnowledgeDocument.builder()
                .id("runbook.md-chunk-0")
                .content("Line one\nLine two modified\nLine three\n")
                .metadata(Map.of("source", "runbook.md", "sourceDocumentId", "runbook.md", "chunkIndex", "0"))
                .build();
        assertFalse(corpus.matches(editedChunk));

        var extraSpaceChunk = KnowledgeDocument.builder()
                .id("runbook.md-chunk-0")
                .content("Line one\nLine two\nLine three\n ")
                .metadata(Map.of("source", "runbook.md", "sourceDocumentId", "runbook.md", "chunkIndex", "0"))
                .build();
        assertFalse(corpus.matches(extraSpaceChunk));
    }

    @Test
    void packagedCorpusLoadsDeterministicallyWithZeroCarriageReturns() {
        var loader = new ResourceDocumentLoader();
        var splitter = new SimpleDocumentSplitter();
        var first = new PackagedRunbooks(loader, splitter);
        var second = new PackagedRunbooks(loader, splitter);

        assertEquals(21, first.sourceCount());
        assertEquals(first.sourceIds(), second.sourceIds());
        assertEquals(first.contents(), second.contents());
        assertTrue(first.contents().size() > 0);
        first.contents().forEach((id, body) -> {
            assertFalse(id.isBlank());
            assertEquals(-1, body.indexOf('\r'), "Unexpected CR in chunk " + id);
            assertNotNull(first.chunk(id));
            assertEquals(body, first.chunk(id).getContent());
            assertTrue(first.sourceIds().contains(first.chunk(id).getMetadata().get("sourceDocumentId")));
        });
    }

    private static void assertChunkListsIdentical(List<KnowledgeDocument> expected, List<KnowledgeDocument> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i).getId(), actual.get(i).getId());
            assertEquals(expected.get(i).getContent(), actual.get(i).getContent());
            assertEquals(expected.get(i).getMetadata(), actual.get(i).getMetadata());
        }
    }

    private static Resource resource(String id, String text) throws IOException {
        var resource = mock(Resource.class);
        when(resource.getFilename()).thenReturn(id);
        when(resource.getInputStream()).thenAnswer(call ->
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return resource;
    }
}
