package com.project.llmservice.rag;

import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.Resource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;

import static com.project.llmservice.rag.ResourceDocumentLoader.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResourceDocumentLoaderTest {

    private final ResourceDocumentLoader loader =
            new ResourceDocumentLoader();

    @Test
    void shouldLoadAllKnowledgeDocuments() {

        List<KnowledgeDocument> documents = loader.load();

        assertEquals(21, documents.size());
        var ids = documents.stream().map(KnowledgeDocument::getId).toList();
        assertEquals(ids.stream().distinct().sorted().toList(), ids);
        documents.forEach(doc -> assertEquals(doc.getId(), doc.getMetadata().get("source")));

        assertTrue(
                documents.stream()
                        .allMatch(document ->
                                document.getContent() != null &&
                                        !document.getContent().isBlank())
        );

        assertTrue(
                documents.stream()
                        .anyMatch(document ->
                                document.getId().startsWith("docker-"))
        );

        assertTrue(
                documents.stream()
                        .anyMatch(document ->
                                document.getId().startsWith("kubernetes-"))
        );

        assertTrue(
                documents.stream()
                        .anyMatch(document ->
                                document.getId().startsWith("spring-boot-"))
        );

        assertTrue(
                documents.stream()
                        .anyMatch(document ->
                                document.getId().startsWith("nginx-"))
        );

        assertTrue(
                documents.stream()
                        .anyMatch(document ->
                                document.getId().startsWith("postgresql-"))
        );
    }

    @Test
    void sortsBySourceIdAndCanonicalizesLineEndingsWhilePreservingText() throws Exception {
        String content = "  \u2603\r\nsecond line\n";
        String expected = "  \u2603\nsecond line\n";
        var a = resource("a.md", content);
        var z = resource("z.md", "end");
        for (Resource[] order : List.of(new Resource[]{z, a}, new Resource[]{a, z})) {
            var docs = loadResources(order);
            assertEquals(List.of("a.md", "z.md"), docs.stream().map(KnowledgeDocument::getId).toList());
            assertEquals(expected, docs.getFirst().getContent());
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " doc.md", "doc.md "})
    void rejectsInvalidIdsBeforeReading(String id) throws Exception {
        var source = resource(id, "text");
        assertThrows(IllegalArgumentException.class, () -> loadResources(source));
        verify(source, never()).getInputStream();
    }

    @Test
    void rejectsDuplicateFilenamesBeforeOpeningStreams() throws Exception {
        var a = resource("same.md", "one");
        var b = resource("same.md", "two");
        assertThrows(IllegalArgumentException.class, () -> loadResources(a, b));
        verify(a, never()).getInputStream();
        verify(b, never()).getInputStream();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " \n\t", "start\0end"})
    void rejectsInvalidContentInsteadOfSilentlySkipping(String content) {
        assertThrows(IllegalArgumentException.class, () -> loadResources(resource("a.md", content)));
    }

    @Test
    void closesStreamsOnSuccessAndOnReadFailure() throws Exception {
        var first = spy(new ByteArrayInputStream(new byte[]{65}));
        var broken = mock(InputStream.class);
        when(broken.readNBytes(anyInt())).thenThrow(new IOException("read failed"));
        var a = resource("a.md", first);
        var b = resource("b.md", broken);
        assertThrows(IOException.class, () -> loadResources(a, b));
        verify(first).close();
        verify(broken).close();
    }

    @Test
    void rejectsMalformedUtf8AndClosesStream() throws Exception {
        var stream = spy(new ByteArrayInputStream(new byte[]{(byte) 0xc3, 40}));
        var source = resource("a.md", stream);
        assertThrows(CharacterCodingException.class, () -> loadResources(source));
        verify(stream).close();
    }

    @Test
    void limitsActualBytesAndStopsAtFirstExcessByte() throws Exception {
        String exact = "\u00e9".repeat(MAX_DOCUMENT_BYTES / 2);
        assertEquals(exact, loadResources(resource("ok.md", exact)).getFirst().getContent());
        var stream = spy(new ByteArrayInputStream((exact + "12").getBytes(StandardCharsets.UTF_8)));
        var source = resource("large.md", stream);
        assertThrows(IllegalStateException.class, () -> loadResources(source));
        assertEquals(1, stream.available());
        verify(stream).close();
    }

    @Test
    void enforcesAggregateBudgetAndDocumentCount() throws Exception {
        assertThrows(IllegalStateException.class, () -> loadResources());
        assertThrows(IllegalStateException.class, () -> loadResources(new Resource[MAX_DOCUMENTS + 1]));
        String full = "a".repeat(MAX_DOCUMENT_BYTES);
        int count = MAX_TOTAL_BYTES / MAX_DOCUMENT_BYTES;
        Resource[] files = new Resource[count + 1];
        for (int i = 0; i < count; i++) {
            files[i] = resource(i + ".md", full);
        }
        assertEquals(count, loadResources(java.util.Arrays.copyOf(files, count)).size());
        files[count] = resource("extra.md", "x");
        assertThrows(IllegalStateException.class, () -> loadResources(files));
    }

    private Resource resource(String id, String text) throws IOException {
        var resource = mock(Resource.class);
        when(resource.getFilename()).thenReturn(id);
        when(resource.getInputStream()).thenAnswer(call ->
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return resource;
    }

    private Resource resource(String id, InputStream stream) throws IOException {
        var resource = mock(Resource.class);
        when(resource.getFilename()).thenReturn(id);
        when(resource.getInputStream()).thenReturn(stream);
        return resource;
    }
}
