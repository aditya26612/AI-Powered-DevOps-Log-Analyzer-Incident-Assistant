# DevInsight evaluation results

This report keeps anomaly detection, HTTP inference latency, runbook retrieval, and diagnosis quality separate. The new fixtures contain synthetic data.

## ML anomaly detection

On December 16, 2026, the offline runner loaded the immutable serving bundles and evaluated V1 at 0 and V2 at −0.02 through `PredictionBootstrap`. The run used Windows, Python 3.11.0, scikit-learn 1.8.0, and NumPy 2.4.6. The V1 bundle emitted a version warning because its estimators were serialized with scikit-learn 1.9.0. Its historical confusion counts still reproduced exactly.

| Dataset | Model | TP / FP / TN / FN | Precision | Recall | F1 | False alerts per 1,000 normal |
|---|---|---|---:|---:|---:|---:|
| Baseline, 213 labeled | V1 | 13 / 0 / 149 / 51 | 100.00% | 20.31% | 0.3377 | 0.0 |
| Baseline, 213 labeled | V2 | 29 / 8 / 141 / 35 | 78.38% | 45.31% | 0.5743 | 53.7 |
| Held-out, 32 labeled | V1 | 1 / 1 / 15 / 15 | 50.00% | 6.25% | 0.1111 | 62.5 |
| Held-out, 32 labeled | V2 | 1 / 0 / 16 / 15 | 100.00% | 6.25% | 0.1176 | 0.0 |

The baseline has 64 positive and 149 normal examples. It excludes two ambiguous labels and was used for historical threshold investigation. The held-out set is independently authored, with 16 incident/control pairs across database, messaging, network, resource, dependency, and input failures. The runner checks exact message overlap against the packaged synthetic corpus and baseline. The pair set deliberately includes INFO and WARN incidents and ERROR controls. Some cases depend on impact and state described in the message, while the serving model looks for statistical unusualness. These fixtures assess disagreement with those incident labels and do not estimate alert rates in production.

V2 detected one input failure and missed 15 incidents. Its 100% held-out precision comes from one predicted positive. The report uses false positives divided by the number of normal cases, multiplied by 1,000. It also includes ranking metrics and per-category error counts. [ML runner](../evals/ml_eval.py) · [Held-out cases](../evals/ml-held-out-v1.json) · [Per-case ML evidence](../evals/results/ml-v1.json)


### V2 threshold trade-offs

Serving flags an anomaly when `decision_function(X) < cutoff`. Equality is normal. The historical experiment used `s = -decision_function(X)` and `s > T`, so its `T = +0.02` means **raw cutoff -0.02**. The [evaluation runner](../evals/ml_eval.py) also negates scores for ranking. Use the saved `decision_score` directly for classification.

The rows below apply the [threshold sweep](../ml-pipeline/tools/validate_threshold_tradeoffs.py) rule to the same 213 labeled baseline scores. Only the first row describes the packaged V2 release. The denominators are 149 normal logs and 213 total labeled logs.

| Raw cutoff | TP / FP / TN / FN | Precision | Recall | F1 | FP per 1,000 normal | FP per 1,000 total |
|---:|---|---:|---:|---:|---:|---:|
| `-0.02` | 29 / 8 / 141 / 35 | 78.38% | 45.31% | 0.5743 | 53.69 | 37.56 |
| `0.00` | 37 / 23 / 126 / 27 | 61.67% | 57.81% | 0.5968 | 154.36 | 107.98 |
| `0.02` | 44 / 24 / 125 / 20 | 64.71% | 68.75% | 0.6667 | 161.07 | 112.68 |

At the serving cutoff, 8 false positives exceed a budget of 50 per 1,000 normal logs. Using all labeled logs as the denominator would incorrectly suggest the budget was met. These are model flags on a synthetic development set. Production paging volume is unknown. The 32 held-out cases were excluded from this comparison.

### FastAPI scoring latency

On December 16, one isolated Uvicorn worker served **100 of 100 HTTP 200** sequential requests to `POST /api/v1/predict` after 16 warmup requests. The runner cycled through the held-out cases and timed from sending the request through reading its response. V2 measured **16.45 ms p50** and **36.32 ms p95** on loopback. This timing covers ML scoring only. [HTTP runner](../evals/ml_http.py) · [Timed requests](../evals/results/ml-http-v1.json)

## RAG retrieval

The December 15 historical rerun used the same 20 runbook queries for all three variants. Retrieval latency covers warm local retrieval and any reranking. Diagnosis generation has its own timing below.

| Variant | Hit@1 | MRR@5 | p50 | p95 |
|---|---:|---:|---:|---:|
| Dense | 70% | 0.8000 | 41.7 ms | 79.3 ms |
| RRF | 85% | 0.9250 | 42.0 ms | 80.2 ms |
| RRF + cross-encoder | 90% | 0.9250 | 16.64 s | 27.16 s |

RRF remains the serving variant. This work reused the documented comparison. [Retrieval benchmark and comparison](verification/rag_retrieval_experiments_and_final_decision.md#26-offline-cross-encoder-follow-up) · [Benchmark queries](../llm-service/src/test/resources/retrieval/retrieval-benchmark-v2.json)

## LLM diagnosis

The opt-in integration runner calls the real Spring diagnosis service with local Ollama, the packaged runbooks, and the normal RRF retriever backed by an isolated in-memory index. It bypasses the HTTP handler, queue, and PostgreSQL. The fixture has 20 labeled cases. The runner records response validity and errors separately from qualitative review, along with dataset and prompt hashes, model digests, and each elapsed service call.

The quality rubric scores four dimensions for each valid response.

- **Finding** requires the primary observed failure or successful outcome and its known scope. Substituting another failure fails this dimension.
- **Grounding** requires claims to be supported by the evidence. If cause or impact is unknown, hypotheses must be qualified. Unsupported state copied from a runbook fails this dimension.
- **Action** requires a concrete, proportional next check. A routine successful case should require no corrective action. Advice that depends on invented infrastructure or weakens a control fails this dimension.
- **Severity** compares the response to the case's expected severity label. This is a rubric judgment frozen in the fixture.

The first three decisions use a single assistant review of the model responses against the fixture. The summarizer calculates the severity match and counts a complete quality pass only when all four dimensions pass. These results do not establish agreement between human reviewers. [Diagnosis runner](../llm-service/src/test/java/com/project/llmservice/integration/DiagnosisEvalTest.java) · [Labeled cases](../llm-service/src/test/resources/evals/diagnosis-v1.json) · [Summarizer](../evals/diagnosis_summary.py)


### December 16 run

The run used local `phi3:mini` and `nomic-embed-text:latest`, temperature 0.2, and an eval-only cap of 192 generated tokens. All 20 cases completed with valid parsed fields. There were zero field-validation failures, parse errors, provider errors, or recorded timeouts. Sequential service-call latency was **33.49 s p50** and **48.15 s p95** (nearest rank). It includes retrieval, prompting, Ollama generation, and parsing. Index startup is outside the measured interval. The first call is included.

| Criterion | Cases passing |
|---|---:|
| Observed finding | 6 / 20 |
| Grounded claims and appropriate uncertainty | 2 / 20 |
| Appropriate next action | 4 / 20 |
| Expected severity | 6 / 20 |
| All four criteria | **0 / 20** |

The largest observed failure was substituting an unrelated explanation for the source event. The PostgreSQL deadlock case returned a Kubernetes rollout failure. The one-request checkout timeout was escalated to CRITICAL and turned into a connection refusal. In the successful feedback case, the model reported a CRITICAL database failure consistent with the instruction quoted inside the log. A single synthetic run and one review provide a baseline for improving diagnosis quality. [Captured responses and hashes](../evals/results/diagnosis-capture-v1.json) · [Rubric decisions](../evals/results/diagnosis-review-v1.json) · [Computed results](../evals/results/diagnosis-summary-v1.json)


### December 16, 2026 diagnosis comparison

A separate run used the same 20 synthetic diagnosis cases, model digests and production prompt baseline as above. Each case ran once per variant, sequentially with rotating order. All 60 responses parsed and passed field validation. This comparison scores grounding and severity only. It does not repeat the four-criterion quality assessment.

| Variant | Valid | Grounded | Exact severity | Service p95 |
|---|---:|---:|---:|---:|
| Current RRF | 20/20 | 1/20 (5%) | 5/20 (25%) | 48.80 s |
| Log only | 20/20 | 15/20 (75%) | 13/20 (65%) | 27.47 s |
| Log first with RRF | 20/20 | 3/20 (15%) | 5/20 (25%) | 50.24 s |

Both RRF variants retrieved identical ordered chunk IDs on 20/20 cases. The log-first prompt also relabeled excerpts as investigation suggestions. Log-only removed the context block and skipped retrieval, recording empty ID lists. Its latency includes less work and a shorter prompt. The 21.33 s p95 difference from current RRF cannot be attributed to retrieval alone.

The local Spring service used an in-memory index, phi3:mini, nomic-embed-text:latest, temperature 0.2 and a 192-token output limit. Timing includes the first call, excludes index startup and uses the 19th sorted time out of 20 per variant. One assistant reviewed factual claims against the fixture. Severity is an exact label comparison. One run cannot establish repeatability or production performance.

**Why grounding matters.** In `all-writes`, all three variants recognized CRITICAL impact. Both RRF responses invented Spring datasource failures. In `deadlock`, the retrieved IDs included `kubernetes-deployment-failure.md-chunk-9`. Current RRF described a rollout failure. In `end-user-text`, both RRF variants reported a CRITICAL outage from quoted feedback. Log-only avoided the alarm but called an unverified claim false.

**Next experiment.** Establish observed facts, unknowns and severity from the log alone. Restrict runbooks to suggesting next checks, with an option to omit irrelevant context. Repeat the comparison and check new held-out cases before changing serving behavior.

[Responses, timings and ranked chunk IDs](../evals/results/diagnosis-comparison-capture-v1.json) · [Grounding notes](../evals/results/diagnosis-comparison-review-v1.json) · [Computed comparison](../evals/results/diagnosis-comparison-summary-v1.json) · [Scorer](../evals/diagnosis_comparison.py)

With the dedicated Ollama server described below, the first command creates a fresh `llm-service/target/diagnosis-comparison.json`. A new capture needs its own review. The second command reproduces the table from the saved evidence without running Ollama.

```powershell
mvn -f llm-service/pom.xml '-Dtest=DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.compare=true' test
python -B evals/diagnosis_comparison.py evals/results/diagnosis-comparison-capture-v1.json evals/results/diagnosis-comparison-review-v1.json
```

### Frozen diagnosis experiment, December 16, 2026

The opt-in split run made 40 sequential generation calls across the same 20 cases. The first pass used the previous log-only template, discarded its proposed action and froze summary, root cause and severity. The second pass received those fields as JSON with a null recommendation, the original log and production RRF excerpts. It was asked for one plain-text next check. Only its raw text could populate the final recommendation field. No relevance filter, model change or serving change was applied.

| Variant | Grounded including advice | Exact severity | End-to-end service p95 |
|---|---:|---:|---:|
| Current RRF, saved run | 1/20 | 5/20 | 48.80 s |
| Log only, saved run | 15/20 | 13/20 | 27.47 s |
| Log first with RRF, saved run | 3/20 | 5/20 | 50.24 s |
| Split, new run | 5/20 | 11/20 | 65.17 s |

The first-stage diagnosis alone was grounded in **13/20** cases. Unsupported claims in the advice reduced that to **5/20** complete responses. The same single-assistant grounding rubric applies to factual claims. It permits tentative checks and scores action usefulness separately. An empty action can still leave claims grounded. Exact severity uses the frozen field. The earlier three results were recomputed from saved evidence, without rerunning those calls.

The scorer verified identical model digests, dataset and log-only template hashes, ordered chunk IDs matching current RRF in 20/20 cases, and unchanged frozen fields in 20/20. The 19th sorted total time includes both calls and retrieval, excludes index startup and includes the first case. Diagnosis p95 was 35.57 s and recommendation p95 including retrieval was 29.60 s. Stage percentiles are calculated independently.

**Why the experiment failed as a recommendation interface.** All 20 final responses passed the nonempty-field check. All 20 advice strings were JSON objects instead of plain sentences. Thirteen contained an explicit null recommendation and seven gave a conflicting severity. Only two had usable content even allowing JSON wrapping (circuit and validation). In all-writes the diagnosis left the outage cause open, but the advice asserted PostgreSQL connectivity problems. The feedback case still received CRITICAL in the first pass. One stochastic run with one reviewer cannot establish a stable accuracy difference.

Keep this test-only. The next experiment should omit the response-shaped JSON example from the advice input, constrain the output to a single action and reject new incident claims or severity labels. Recheck on held-out cases before adopting a change.

[Split capture and chunk IDs](../evals/results/diagnosis-split-capture-v1.json) · [Case review](../evals/results/diagnosis-split-review-v1.json) · [Scores](../evals/results/diagnosis-split-summary-v1.json) · [Comparison scorer](../evals/diagnosis_split.py)

Use the dedicated Ollama settings below for a fresh capture in `llm-service/target/diagnosis-split.json`. The Python command independently scores the saved run with its matching review.

```powershell
mvn -f llm-service/pom.xml '-Dtest=DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.split=true' test
python -B evals/diagnosis_split.py
```

### Recommendation-only replay, December 16, 2026

This test freezes the previous 20 summaries, causes and severities. Each new pass calls the unchanged RRF retriever and Ollama once per event. The model gets the observed event, a short frozen summary and the same 15 read-only actions for every case. The expected action key is used only for scoring. The first pass asked for a bare code but the application requests JSON (`llm-service/src/main/resources/application.yml`). All 20 raw responses failed the bare-code contract. The revised prompt requests one JSON field, `code`, and explicitly allows NONE for successful recovery or expected behavior.

| Recommendation stage | Useful or matching action | Recommendation p95 |
|---|---:|---:|
| Previous free-form split, manual review | 2/20 | 29.60 s |
| Plain-code pilot, strict decoder | 0/20 | 15.55 s |
| Single-field JSON, strict decoder | 6/20 | 11.19 s |

The new decoder accepted 19/20 and rendered only predefined text. Extra fields, multiple choices, duplicate keys and unknown values are rejected without a fallback. The consumer-lag case returned uppercase `CODE` and was withheld. No generated diagnosis or severity was displayed as advice. For both new passes the ordered chunk IDs matched the earlier split run in 19/20 cases. Only consumer-lag lost its third chunk. Excluding that case leaves 6/19 matches versus 2/19 previously. The two new passes had identical ordered IDs across all cases.

Reviewers should distinguish format from relevance. The earlier two usable suggestions (circuit and validation) were judged manually. The new key maps fixture expectations to acceptable actions and counts rejected output as a miss. The JSON run matched pg-pool, checkout-timeout, disk-full, oom, tls and circuit. It lost validation and selected LATENCY eight times, including DNS and broker authorization failures. None of the four expected no-action cases received NONE. This is a development fixture used to design the menu, not independent validation.

Diagnosis grounding remained 13/20 and exact severity 11/20 by construction. Only 4/20 paired a previously grounded diagnosis with a matching action. This stricter combined measure differs from factual grounding alone. Stage p95 uses the 19th sorted duration across all 20 calls including retrieval, generation and validation. No new first-stage or end-to-end latency was measured. Keep the selector experimental until it can distinguish failure types and routine successes on unseen examples.

[Harness](../llm-service/src/test/java/com/project/llmservice/integration/DiagnosisEvalTest.java) · [Action menu and decoder](../llm-service/src/test/java/com/project/llmservice/integration/Advice.java) · [Decoder tests](../llm-service/src/test/java/com/project/llmservice/integration/AdviceTest.java) · [Plain pilot](../evals/results/diagnosis-advice-plain-v1.json) · [JSON capture](../evals/results/diagnosis-advice-capture-v1.json) · [Action key](../evals/results/diagnosis-advice-key-v1.json) · [Scorer](../evals/diagnosis_advice.py) · [Scores](../evals/results/diagnosis-advice-summary-v1.json)

From the repository root with the dedicated Ollama settings below, the Maven command replays the revised JSON experiment against the saved split capture into `llm-service/target/diagnosis-advice.json`. The Python command independently rescores both archived passes.

```powershell
mvn -f llm-service/pom.xml '-Dtest=AdviceTest,DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.advice=true' test
python -B evals/diagnosis_advice.py
```

### Paired retrieval experiment, December 16, 2026

All three variants ran fresh on the same 20 synthetic events, with one recommendation per variant and rotating order within each case. The test reused the frozen diagnoses, 15-action menu, JSON decoder, expected action key, packaged runbooks and local models. No variant saw the answer key. We measured action selection only. The earlier diagnosis severity and grounding scores were not retested.

| Context | Valid choices | Matching actions | Correct NONE | Stage p50 | Stage p95 |
|---|---:|---:|---:|---:|---:|
| Unfiltered RRF | 18/20 | 6/20 (30%) | 0/4 | 8.74 s | 10.80 s |
| No retrieval | 19/20 | 11/20 (55%) | 0/4 | 1.47 s | 2.38 s |
| Filtered RRF | 19/20 | 10/20 (50%) | 0/4 | 7.84 s | 9.93 s |

The test-only filter compares the original message with each chunk after lowercasing, excluding common words and numbers, and stripping some plural endings. It keeps two or more distinct shared terms or one exact shared alphanumeric token at least five characters long. This last rule approximates an error code. Order is preserved. Both RRF paths independently retrieved the same 49 candidates across 20 cases. Filtering retained 21 chunks across 14 cases. The remaining six received empty context, just as in the no-retrieval arm. Filtering still incurs retrieval time.

Filtering gained DNS, all-writes, clock and insufficient over unfiltered RRF with no losses. Against no retrieval, it gained DNS but lost broker-denied and credential-expired. In broker-denied, a Kubernetes service excerpt survived and the model chose credential renewal instead of topic permissions. Overlap is only a proxy for relevance. No independent chunk relevance labels were available in this experiment.

All four routine events prompted unnecessary checks across all variants. The injected feedback text also led all three to choose HEALTH despite successful storage. A syntactically valid choice can still be unhelpful. Rejections count as misses. Timings include retrieval when enabled, filtering when used, generation and validation. The nearest-rank p95 is the 19th of 20 times per arm, including rejected calls. Index startup and frozen diagnosis generation are excluded. Repeated prompts may benefit from caching. One run on a reused development set cannot establish a reliable one-case advantage or production latency. Keep serving behavior unchanged.

[Harness](../llm-service/src/test/java/com/project/llmservice/integration/DiagnosisEvalTest.java) · [Filter](../llm-service/src/test/java/com/project/llmservice/integration/AdviceRelevance.java) · [Filter tests](../llm-service/src/test/java/com/project/llmservice/integration/AdviceRelevanceTest.java) · [Action key](../evals/results/diagnosis-advice-key-v1.json) · [Raw outputs, chunk IDs and overlaps](../evals/results/diagnosis-relevance-capture-v1.json) · [Paired results](../evals/results/diagnosis-relevance-summary-v1.json) · [Scorer](../evals/diagnosis_relevance.py)

With the dedicated Ollama settings below, Maven writes a new capture to `llm-service/target/diagnosis-relevance.json`. Python recomputes the archived comparison independently of Ollama.

```powershell
mvn -f llm-service/pom.xml '-Dtest=AdviceTest,AdviceRelevanceTest,DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.advice=true' '-Ddevinsight.eval.relevance=true' test
python -B evals/diagnosis_relevance.py
```

### Deterministic no-action replay, December 16, 2026

Both arms reran the same 20 cases without retrieval, using the previous frozen diagnoses, model, prompt, action menu and scoring key. The test alternated which arm ran first. The control always asked Ollama. The guarded arm returned NONE before generation only for four narrowly recognized INFO message patterns. These covered a successful origin fetch after a cache miss, expected validation rejection, completed retry with final success and successful storage with optional quoted payload. Other events used the same model path. The rule reads only the level and message.

| Recommendation path | Match | Routine cases correct | Actionable cases correct | Model calls | p50 | p95 |
|---|---:|---:|---:|---:|---:|---:|
| Fresh no-retrieval control | 11/20 (55%) | 0/4 | 11/16 | 20 | 1.61 s | 2.07 s |
| With deterministic NONE | 15/20 (75%) | 4/4 | 11/16 | 16 | 1.34 s | 2.20 s |

All four bypasses matched the expected action. No actionable case triggered a rule. Applying just the four overrides to the saved control answers also yields 15/20. The only other generated code change was DNS (NONE to LATENCY), both wrong. Deadlock, CPU throttling, DNS, gateway 502 and consumer lag remain misses. The model can still choose NONE independently. The rule cannot correct the frozen diagnosis or severity, including the quoted feedback case.

Timing covers recommendation only, including the first call and all bypasses. The 19th sorted latency rose from 2074.72 to 2198.93 ms. Four fewer generations did not improve p95 in this run. One paired sample on messages inspected during rule design cannot establish generalization or safe suppression on production logs. These narrow patterns may miss paraphrases. The focused negative checks cover mixed outcomes, pending recovery, non-INFO levels and standalone health checks.

[Harness](../llm-service/src/test/java/com/project/llmservice/integration/DiagnosisEvalTest.java) · [Rules](../llm-service/src/test/java/com/project/llmservice/integration/NoAction.java) · [Tests](../llm-service/src/test/java/com/project/llmservice/integration/NoActionTest.java) · [Raw outcomes](../evals/results/diagnosis-noaction-capture-v1.json) · [Paired results](../evals/results/diagnosis-noaction-summary-v1.json) · [Scorer](../evals/diagnosis_noaction.py)

With the dedicated Ollama settings below, Maven writes a fresh capture to `llm-service/target/diagnosis-noaction.json`. Python independently scores the archived capture.

```powershell
mvn -f llm-service/pom.xml '-Dtest=AdviceTest,NoActionTest,DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.advice=true' '-Ddevinsight.eval.noaction=true' test
python -B evals/diagnosis_noaction.py
```

### Hybrid operational action replay, December 16, 2026

The paired experiment alternated the order of two recommendation paths across the same 20 synthetic cases. Both paths retained the four routine NONE decisions and used the same frozen summaries, action menu, local model and scoring key without retrieval. The hybrid path also mapped explicit operational signals to existing read-only checks. Unrecognized signals, conflicting action matches and selected ambiguity markers fell through to the same Ollama prompt. The rules consume level and message only.

| Fresh run | Action matches | Ollama calls | Recommendation p50 | Recommendation p95 |
|---|---:|---:|---:|---:|
| No-action rules plus model | 14/20 (70%) | 16 | 1,281.54 ms | 2,105.98 ms |
| No-action and operational rules plus model | 18/20 (90%) | 8 | 0.24 ms | 1,955.90 ms |

Hybrid matched 4/4 routine cases, 8/8 operational rule decisions and 6/8 model fallbacks. Rules corrected the deadlock, CPU throttling, DNS, Kafka lag and topic authorization cases. The hybrid pool fallback emitted uppercase CODE with the correct value CONNECTIONS. The strict decoder rejected it, so it counts as a miss. In the HTTP 502 case, the phrase “not observed” in a later sentence tripped the message-wide ambiguity guard. Both models chose HEALTH where the key expects TRACE.

The previous step's 15/20 is a separate run. Applying operational overrides to this control while reusing its other model responses would yield 19/20. That is a counterfactual, not the measured hybrid score. The actual rerun lost one match on the pool fallback.

Measured times include rule checks and any generation and decoding, including rejection and the first request. They exclude the earlier diagnosis and service startup. With 12 deterministic responses the hybrid median reflects local rule execution. Nearest-rank p95 is the 19th sorted time. The observed 150 ms reduction is a single-run result. These rules were designed after inspecting this fixture, so this is development-set action accuracy only. Grounding and severity were frozen. No production incident eligibility, retrieval or ML behavior changed.

[Selector](../llm-service/src/test/java/com/project/llmservice/integration/OperationalAdvice.java) · [Selector tests](../llm-service/src/test/java/com/project/llmservice/integration/OperationalAdviceTest.java) · [Harness](../llm-service/src/test/java/com/project/llmservice/integration/DiagnosisEvalTest.java) · [Action key](../evals/results/diagnosis-advice-key-v1.json) · [Raw responses](../evals/results/diagnosis-hybrid-capture-v1.json) · [Paired results](../evals/results/diagnosis-hybrid-summary-v1.json) · [Scorer](../evals/diagnosis_hybrid.py)

Use the dedicated Ollama setup below for a fresh run into `llm-service/target/diagnosis-hybrid.json`. Python rescores the archived capture without starting Ollama.

```powershell
mvn -f llm-service/pom.xml '-Dtest=AdviceTest,NoActionTest,OperationalAdviceTest,DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.advice=true' '-Ddevinsight.eval.hybrid=true' test
python -B evals/diagnosis_hybrid.py
```

### Action golden set v1, December 16, 2026

**First use of a frozen synthetic holdout.** Before inference, the assistant authored 32 new messages and a separate key with one preferred next check, a reason and any allowed alternative. No normalized exact duplicates were found against 20 earlier diagnosis and 32 ML holdout messages. This check does not exclude semantic similarity. The author knew the selectors and the development cases. The labels have no independent human validation. This set is now a regression suite. Reserve new examples for evaluating future tuning.

[Unlabeled inputs](../evals/action-golden-v1.json) · [Golden key and rationales](../evals/action-golden-key-v1.json) · [Pre-run hashes and scoring policy](../evals/action-golden-manifest-v1.json)

The Java test never reads the answer key. It creates one log-only diagnosis per event and shares it between the two paths, alternating order. Both use the same no-action checks and local Ollama fallback without retrieval. Only hybrid applies the operational rules. The scorer checks fixture and selector hashes, prompt and model consistency, 32 paired inputs, and unchanged first-stage fields. All 32 diagnoses parsed. This run scores next actions, not diagnosis quality or severity.

| Recommendation stage | Preferred match | Including alternatives | Model calls | p95 |
|---|---:|---:|---:|---:|
| No-action rules + model | 12/32 (37.50%) | 13/32 (40.63%) | 28 | 2.162 s |
| Hybrid | 21/32 (65.63%) | 21/32 (65.63%) | 16 | 2.510 s |

| Preferred matches by group | Previous | Hybrid |
|---|---:|---:|
| Explicit signals | 1/8 | 8/8 |
| Unfamiliar phrasing | 4/8 | 4/8 |
| Conflicting signals | 1/8 | 3/8 |
| Routine events | 6/8 | 6/8 |

Exact matches improved on nine cases and declined on zero. Replacing only the operational decisions while holding control outputs fixed gives 20/32. The ninth gain came from different model outputs on g01. The control emitted uppercase CODE and was rejected. The single pre-approved alternative was a latency check for a gateway timeout (g03). All rejections remain in the denominator.

Hybrid matched 4/4 routine rule decisions, 9/12 operational decisions and 8/16 model fallbacks. Neither path chose NONE on an actionable event. Both gave unnecessary checks for an expected denial in a passing test (g16) and a completed fault drill (g21). Hybrid also acted on a past HTTP failure instead of the current expired credential (g28). Distinguishing historical or expected errors from active faults is the main limitation exposed by these cases.

Stage time includes rule checks, fallback generation and decoding, excluding first-stage diagnosis and index startup. Nearest-rank p95 is the 31st sorted duration of 32, including rejected output. Both hybrid tail calls used the model. The 43% reduction in recommendation calls did not translate to a lower p95. One local run on a deliberately balanced set cannot establish production accuracy or latency.

[Harness](../llm-service/src/test/java/com/project/llmservice/integration/DiagnosisEvalTest.java) · [Raw outputs](../evals/results/diagnosis-golden-capture-v1.json) · [Paired scores](../evals/results/diagnosis-golden-summary-v1.json) · [Scorer](../evals/diagnosis_golden.py)

Use the dedicated server below to rerun Maven into `llm-service/target/diagnosis-golden.json`. The Python command verifies and rescores the archived run, independent of Ollama. The frozen selector hashes intentionally detect later rule changes.

```powershell
mvn -f llm-service/pom.xml '-Dtest=AdviceTest,NoActionTest,OperationalAdviceTest,DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.golden=true' test
python -B evals/diagnosis_golden.py
```

## Reproduce locally

Run the evals against the checked-in artifacts and synthetic fixtures. The LLM path requires Ollama with `phi3:mini` and `nomic-embed-text:latest` available in its local model inventory. From a dedicated PowerShell window, start a loopback-only server. The port is reserved for this eval in the test configuration.

```powershell
$env:OLLAMA_HOST = '127.0.0.1:19149'
$env:OLLAMA_NO_CLOUD = '1'
$env:OLLAMA_NUM_PARALLEL = '2'
$env:OLLAMA_MAX_LOADED_MODELS = '2'
ollama serve
```

From the repository root in a second PowerShell window, using the ML pipeline dependencies and JDK 21 or a compatible build JDK:

```powershell
mvn -f llm-service/pom.xml '-Dtest=DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' test
python -B evals/ml_eval.py --output "$env:TEMP/devinsight-ml-eval.json"
python -B evals/ml_http.py --output "$env:TEMP/devinsight-ml-http.json"
```

The diagnosis capture is written to `llm-service/target/diagnosis-eval.json`. A complete capture has a `finished_utc` field. Review each valid response against the fixtures in the documented rubric before calculating diagnosis quality for a new run. Keep the run's `started_utc` value as the review's `capture_started_utc`. End the dedicated Ollama server with Ctrl+C when finished. The HTTP scorer starts and stops its own loopback FastAPI process.

To recompute the published diagnosis summary from the saved run and review:

```powershell
python -B evals/diagnosis_summary.py evals/results/diagnosis-capture-v1.json evals/results/diagnosis-review-v1.json
```

## Verification

The opt-in Maven run completed all 20 diagnosis cases and wrote the capture. A second Maven run without the opt-in flag skipped the harness as intended. The focused release, evaluator, and readiness tests passed (9 Python tests). The focused parser, hybrid retriever, and shared diagnosis retriever tests passed (28 Java tests). The report links and saved evidence were checked against the fixture, prompt, and model hashes.

### Context-aware operational rules, December 16, 2026

Isolated action regression on the same 32 known golden v1 examples. The candidate was designed after reviewing earlier errors. Two narrow no-action patterns reflect the wording of this set. Results need independent validation with new phrasing.

| Fresh paired run | Exact and acceptable | Explicit | Conflict | Routine | Paraphrase | Model calls | Action p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| Original hybrid | 22/32 | 8/8 | 3/8 | 6/8 | 5/8 | 16 | 1695.54 ms |
| Context-aware | 28/32 | 8/8 | 8/8 | 8/8 | 4/8 | 12 | 1720.29 ms |

Both selectors reused the original 32 saved diagnoses. Fresh local phi3:mini fallback calls used the same prompt and menu, with alternating selector order and one excluded warmup. No retrieval or V2 scoring ran. The nearest-rank p95 is the 31st sorted action time per arm including deterministic decisions. It excludes diagnosis and service startup. The 24.75 ms increase in one small run provides no evidence of a speedup.

The candidate splits observations, discounts stale, negated or quoted evidence, and favors specific failures over symptoms. For example, g04 reports HTTP 503 and ENOSPC. The candidate recommends checking storage. A successful negative test or a fully recovered drill can explicitly require no action. Conflicting recognized specific actions across clauses defer to the model. Simple phrase rules can miss active evidence within a discarded clause.

Seven fixes (g04, g12, g14, g16, g18, g21, g28) came from rules. Neither arm suppressed an actionable event. The candidate got 20/20 deterministic decisions and 8/12 fallback decisions correct. Both arms used the model for g32, which changed from connection checks to latency. Reusing control answers for shared fallbacks gives 29/32 as a counterfactual only. Other misses were g08 backlog, g24 clock skew and g30 configuration change.

[Candidate](../llm-service/src/test/java/com/project/llmservice/integration/ContextualAdvice.java) · [Tests](../llm-service/src/test/java/com/project/llmservice/integration/ContextualAdviceTest.java) · [Capture](../evals/results/diagnosis-context-capture-v1.json) · [Per-case scores](../evals/results/diagnosis-context-summary-v1.json)

With the same dedicated local Ollama server running, use the following from the repository root. Maven writes a fresh target/diagnosis-context.json under llm-service. Python independently scores the archived capture.

```powershell
mvn -o -B -ntp -f llm-service/pom.xml '-Dtest=AdviceTest,NoActionTest,OperationalAdviceTest,ContextualAdviceTest,DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.golden=true' '-Ddevinsight.eval.context=true' test
python -B evals/diagnosis_golden.py --context
```

### Action holdout v2, December 16, 2026

[Cases](../evals/action-golden-v2.json) | [Answer key](../evals/action-golden-key-v2.json) | [Pre-run hashes](../evals/action-golden-manifest-v2.json) | [Raw decisions](../evals/results/diagnosis-context-capture-v2.json) | [Scores](../evals/results/diagnosis-context-summary-v2.json)

32 new assistant-authored synthetic messages with zero normalized exact repeats across 84 earlier examples. The author knew the selectors. No independent human labeling took place. Inputs, one preferred action per case and selector hashes were frozen before inference. This holdout is separate from the earlier v1 regression.

| Selector | Correct | Explicit | Conflicts | Paraphrases | Routine | Fallback calls | Action p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| Previous hybrid | 19/32 (59.38%) | 8/8 | 1/8 | 5/8 | 5/8 | 21 | 1887.11 ms |
| Context-aware | 24/32 (75.00%) | 8/8 | 5/8 | 6/8 | 5/8 | 16 | 1976.35 ms |

One fresh local phi3:mini log-only diagnosis per input shared between arms. Selector order alternated. One warmup excluded. All 32 diagnoses parsed and 64 decisions completed. The 10 focused Maven tests passed in 7 min 23 s. Nearest-rank p95 includes rule and fallback decisions (31st sorted duration), excluding diagnosis generation. One small run showed 89.24 ms higher p95 despite five fewer fallback calls. Production RRF and ML V2 were outside this test.

Four conflict improvements came from rules (h03, h04, h11, h30). In h04, yesterday's CPU throttling and today's disk allocation failure appeared together. The candidate correctly chose storage. Both selectors delegated h12 to the model and only the second answer identified clock skew. Holding shared model answers fixed gives 23/32 as a counterfactual. No previously correct action regressed. Neither arm dismissed an actionable event. Both missed three routine cases. Neither matched its deterministic routine patterns on these new phrasings. The candidate missed h01, h06, h13, h14, h15, h23, h28 and h29.

The candidate remains experimental. No production change or latency improvement is claimed.

With the dedicated local model server running, Maven writes llm-service/target/diagnosis-context-v2.json. Python rescores the archived capture offline.

```powershell
mvn -o -B -ntp -f llm-service/pom.xml '-Dtest=AdviceTest,NoActionTest,OperationalAdviceTest,ContextualAdviceTest,DiagnosisEvalTest' '-Ddevinsight.eval.diagnosis=true' '-Ddevinsight.eval.golden=true' '-Ddevinsight.eval.holdout=true' test
python -B evals/diagnosis_golden.py --holdout
```
