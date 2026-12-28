package com.project.llmservice.service.impl;

import com.project.llmservice.dto.request.LlmAnalysisRequest;
import com.project.llmservice.dto.response.LlmAnalysisResponse;
import com.project.llmservice.exception.RetrievalException;
import com.project.llmservice.mapper.RequestMapper;
import com.project.llmservice.parser.ResponseParser;
import com.project.llmservice.prompt.PromptBuilder;
import com.project.llmservice.prompt.PromptContext;
import com.project.llmservice.prompt.PromptType;
import com.project.llmservice.provider.LlmProvider;
import com.project.llmservice.provider.ProviderFactory;
import com.project.llmservice.provider.impl.OllamaProviderImpl;
import com.project.llmservice.rag.DiagnosisRetrieval;
import com.project.llmservice.rag.Retriever;
import com.project.llmservice.service.LlmAnalysisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class LlmAnalysisServiceImpl implements LlmAnalysisService {

    private static final Logger logger =
            LoggerFactory.getLogger(LlmAnalysisServiceImpl.class);

    private final PromptBuilder promptBuilder;
    private final ProviderFactory providerFactory;
    private final ResponseParser responseParser;
    private final RequestMapper requestMapper;
    private final Retriever retriever;

    public LlmAnalysisServiceImpl(
            PromptBuilder promptBuilder,
            ProviderFactory providerFactory,
            ResponseParser responseParser,
            RequestMapper requestMapper,
            @Qualifier("sharedDiagnosisRetriever") Retriever retriever
    ) {
        this.promptBuilder = promptBuilder;
        this.providerFactory = providerFactory;
        this.responseParser = responseParser;
        this.requestMapper = requestMapper;
        this.retriever = retriever;
    }

    @Override
    public LlmAnalysisResponse analyze(LlmAnalysisRequest request) {
        long startTime = System.currentTimeMillis();
        LlmProvider provider = providerFactory.getProvider();

        if (provider instanceof OllamaProviderImpl ollama) {
            return analyzeSplit(request, ollama, startTime);
        }

        PromptContext context = requestMapper.toPromptContext(request);
        String query = request.getLevel() + " " + request.getServiceName() + " " + request.getMessage();
        DiagnosisRetrieval retrieval = safeRetrieve(query);
        var results = retrieval.results();
        String retrievedContext = results.isEmpty()
                ? "LOG_ONLY: No approved runbook evidence available. Use only the log for facts."
                : results.stream().map(hit -> hit.getDocument().getContent())
                        .collect(Collectors.joining("\n\n"));

        PromptContext enrichedContext = PromptContext.builder()
                .timestamp(context.getTimestamp())
                .level(context.getLevel())
                .serviceName(context.getServiceName())
                .message(context.getMessage())
                .prediction(context.getPrediction())
                .predictionLabel(context.getPredictionLabel())
                .decisionScore(context.getDecisionScore())
                .modelVersion(context.getModelVersion())
                .retrievedContext(retrievedContext)
                .build();

        String prompt = promptBuilder.build(PromptType.ROOT_CAUSE_ANALYSIS, enrichedContext);
        String rawResponse = provider.generate(prompt);
        LlmAnalysisResponse response = responseParser.parse(rawResponse);
        logger.info("LLM analysis completed successfully in {} ms", System.currentTimeMillis() - startTime);
        return DiagnosisGrounding.apply(context.getMessage(), response);
    }

    private LlmAnalysisResponse analyzeSplit(LlmAnalysisRequest request, OllamaProviderImpl ollama, long startTime) {
        String rawMessage = request.getMessage();
        String observableMessage = SemanticReview.observable(rawMessage);
        var auditRow = new LinkedHashMap<String, Object>();

        // 1. Evidence-based diagnosis WITHOUT runbooks (cannot import unrelated runbook facts).
        String diagnosisRaw = ollama.generateDiagnosis(SemanticReview.diagnosisPrompt(request, observableMessage));
        var diagnosis = SemanticReview.strictObject(diagnosisRaw, 4);

        // 2. Hybrid RRF retrieval + terminology-overlap relevance filtering.
        String query = request.getLevel() + " " + request.getServiceName() + " " + observableMessage;
        DiagnosisRetrieval retrieval = safeRetrieve(query);
        var keptRunbooks = SemanticReview.selectRunbooks(observableMessage, retrieval.results());

        // 3. Independent read-only recommendation WITHOUT draft diagnosis.
        String adviceRaw = ollama.generateRecommendation(SemanticReview.advicePrompt(observableMessage, keptRunbooks));
        var adviceObject = SemanticReview.strictObject(adviceRaw, 1);

        // 4. Strict envelope unwrap, parse, deterministic grounding, safe abstention, and impact-rule severity.
        String unwrapped = SemanticReview.unwrapEvidence(diagnosis, adviceObject.get("recommendation"), observableMessage, auditRow);
        LlmAnalysisResponse parsed = responseParser.parse(unwrapped);
        LlmAnalysisResponse validated = SemanticReview.validate(request.getLevel(), rawMessage, observableMessage, parsed, auditRow);

        logger.info(
                "Split diagnosis completed in {} ms decision={} rawSeverity={} ruleSeverity={} extractive={} keptRunbooks={}",
                System.currentTimeMillis() - startTime,
                auditRow.get("decision"),
                auditRow.get("rawSeverity"),
                auditRow.get("ruleSeverity"),
                Boolean.TRUE.equals(auditRow.get("extractive")),
                keptRunbooks.keySet());
        return validated;
    }

    private DiagnosisRetrieval safeRetrieve(String query) {
        DiagnosisRetrieval retrieval;
        try {
            retrieval = retriever.retrieveForDiagnosis(query, 3);
        } catch (RetrievalException unavailable) {
            retrieval = new DiagnosisRetrieval(List.of(), Set.of(DiagnosisRetrieval.Branch.PIPELINE), 0);
        }
        var ids = retrieval.results().stream().map(hit -> hit.getDocument().getId()).toList();
        logger.info("Diagnosis mode={} failed={} rejected={} approvedChunks={}",
                retrieval.mode(), retrieval.failed(), retrieval.rejected(), ids);
        if (!retrieval.failed().isEmpty()) {
            logger.warn("Diagnosis retrieval degraded mode={} failed={}", retrieval.mode(), retrieval.failed());
        }
        return retrieval;
    }
}
