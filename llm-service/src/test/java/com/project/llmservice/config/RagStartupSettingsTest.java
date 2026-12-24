package com.project.llmservice.config;

import com.project.llmservice.rag.KnowledgeDocument;
import com.project.llmservice.rag.RagIngestionService;
import com.project.llmservice.rag.splitter.SimpleDocumentSplitter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RagStartupSettingsTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(RagIngestionService.class, () -> mock(RagIngestionService.class))
            .withUserConfiguration(RagIngestionRunner.class, SimpleDocumentSplitter.class);

    @Test
    void absentSettingsKeepVectorsAndUseOriginalChunking() {
        runner.run(context -> {
            context.getBean(RagIngestionRunner.class).run(null);
            verify(context.getBean(RagIngestionService.class), only()).loadSharedIndex();
            var source = KnowledgeDocument.builder().id("doc").content("a".repeat(1800)).build();
            assertThat(context.getBean(SimpleDocumentSplitter.class).split(source))
                    .extracting(chunk -> chunk.getContent().length()).containsExactly(1000, 1000);
        });
    }

    @Test
    void explicitOptInAndChunkSettingsAreBound() {
        runner.withPropertyValues("rag.synchronize-on-start=true",
                "rag.chunking.size=5", "rag.chunking.overlap=2").run(context -> {
            context.getBean(RagIngestionRunner.class).run(null);
            verify(context.getBean(RagIngestionService.class), only()).ingest();
            var source = KnowledgeDocument.builder().id("doc").content("abcdefghij").build();
            assertThat(context.getBean(SimpleDocumentSplitter.class).split(source))
                    .extracting(KnowledgeDocument::getContent).containsExactly("abcde", "defgh", "ghij");
        });
    }

    @ParameterizedTest
    @CsvSource({"0,0", "-1,0", "5,-1", "5,5", "5,6"})
    void invalidSettingsFailStartup(int size, int overlap) {
        runner.withPropertyValues("rag.chunking.size=" + size, "rag.chunking.overlap=" + overlap)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalArgumentException.class));
    }

    @Test
    void zeroOverlapAndSingleCharacterSizeAreValid() {
        var source = KnowledgeDocument.builder().id("doc").content("abc").build();
        assertThat(new SimpleDocumentSplitter(1, 0).split(source))
                .extracting(KnowledgeDocument::getContent).containsExactly("a", "b", "c");
    }

    @Test
    void largeOverlapStillAdvancesWhenAnEarlyWordBoundaryExists() {
        var source = KnowledgeDocument.builder().id("doc").content("ab cdef").build();
        assertThat(new SimpleDocumentSplitter(5, 4).split(source))
                .extracting(KnowledgeDocument::getContent).containsExactly("ab cd", "b cde", " cdef");
    }
}
