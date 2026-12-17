# DevInsight

DevInsight turns application logs into incidents that engineers can investigate. It groups related errors, scores anomalies, and uses local Ollama models to suggest causes and next steps from operational runbooks. The dashboard connects each incident to its source logs, diagnosis attempts, and Slack delivery history.

[Watch the demo](docs/clean-clone/compose-demo.webm) · [Quick start](#run-locally-with-docker-compose) · [Architecture](#architecture) · [API reference](#api-reference) · [Evaluations](docs/evals.md)

## Demo and replay result

In a [local Docker Compose run](docs/VERIFICATION.md#clean-copy-compose-smoke-and-http-replay), all six application services became healthy. Three synthetic checkout events produced **3 logs, 1 incident, and 1 completed diagnosis**. Replaying the same HTTP v1 batch returned the original log IDs and created no additional logs, incidents, or diagnosis jobs.

[Dashboard capture](docs/clean-clone/compose-demo.png) · [Replay receipt (JSON)](docs/clean-clone/compose-replay-receipt.json)

![DevInsight dashboard showing synthetic checkout telemetry, anomalies, and incident activity](docs/screenshots/overview-synthetic.png)

## Run locally with Docker Compose

This first-time setup uses Windows PowerShell, Docker Desktop, a fresh PostgreSQL volume, and Ollama running on the host. The repository includes both ML models in [ml-pipeline/artifacts](ml-pipeline/artifacts/).

1. Start Docker Desktop and confirm that `ollama list` includes `phi3:mini` and `nomic-embed-text:latest`.
2. Follow the [Compose runbook](system-architecture/CONTAINER_DEPLOYMENT.md#docker-compose) to create a private environment file outside the checkout. Set `$privateEnv` to its path.
3. Create the [host Ollama override](system-architecture/CONTAINER_DEPLOYMENT.md#use-ollama-already-running-on-the-docker-desktop-host) and set `$override` to its path.
4. Confirm that `devinsight-lab` is a new project. Run each command from the repository root and stop if any command fails.

```powershell
$compose = @('--env-file', $privateEnv, '-p', 'devinsight-lab', '-f', 'docker-compose.yml', '-f', $override)
docker compose @compose config --quiet
docker compose @compose up -d --wait postgres
docker compose @compose run --rm migrate-users migrate
docker compose @compose run --rm migrate-logs migrate
docker compose @compose run --rm log-db-role
$env:RAG_SYNCHRONIZE_ON_START = 'true'
docker compose @compose up -d --build --wait --wait-timeout 600 ml-pipeline user-service llm-service log-layer api-gateway frontend
Remove-Item Env:RAG_SYNCHRONIZE_ON_START
```

Open the [dashboard](http://localhost:5173) and check [Gateway health](http://localhost:8080/actuator/health). Set `DEVINSIGHT_FRONTEND_PORT` and `DEVINSIGHT_GATEWAY_PORT` before startup to change ports. Slack and email delivery default to off.

After the first runbook sync, follow the [runbook](system-architecture/CONTAINER_DEPLOYMENT.md#docker-compose) to recreate the LLM container with synchronization disabled. The guide also covers bundled Ollama, existing volumes, and shutdown.

## Architecture

```mermaid
flowchart LR
    C["Java, Python or Node collector"] --> G["API Gateway"]
    X["Grafana Loki streams"] -->|"Log Layer polls"| L
    U["React dashboard"] --> G
    G --> A["User Service"]
    G --> L["Log Layer"]
    L -->|"v1 synchronous"| P["Parse, score and persist"]
    L -->|"Loki pull"| P
    L -->|"v2 optional"| K["Kafka broker"]
    K --> P
    P --> M["FastAPI V2"]
    P --> D["PostgreSQL logs and incidents"]
    D --> J["Durable diagnosis and outbox"]
    J --> O["LLM Service"]
    O --> R["PostgreSQL / pgvector runbooks"]
    O --> I["Ollama inference"]
    J --> S["Slack worker when enabled"]
```

Organization membership and PostgreSQL row-level security scope access to tenant data. The Log Layer combines operational error rules with anomaly scores, correlates events, and queues diagnosis jobs in PostgreSQL. Engineers can review the source logs before acting on a diagnosis.

## API reference

Create an organization and application in the dashboard, then supply the application's ingestion key through the collector's environment. See the [Java Logback](client-integrations/spring-boot/README.md), [Python logging](client-integrations/python/README.md), and [Node.js Winston](client-integrations/nodejs/README.md) guides.

| Endpoint | Success response |
|---|---|
| `POST /api/v1/logs` | `201 Created` after creating a log |
| `POST /api/v1/logs/batch` | `200 OK` with persisted log IDs |
| `POST /api/v2/logs/batch` | `202 Accepted` after Kafka acknowledges the batch. Persistence is asynchronous. |

Reuse the same event IDs when retrying a batch so the writer can recognize duplicates. See [service contracts](system-architecture/EXTERNAL_INTERACTIONS.md) for authentication and request details.

### Pull logs from Grafana Loki

After an operator approves the Loki base URL, the organization owner saves it under **Applications → Organization Loki connection**. Choose a stream selector such as `{app="pull-demo"}` for each application. The Log Layer polls Loki directly, saves a checkpoint in PostgreSQL, and uses the same deduplicating writer as batch ingestion.

Owner-managed endpoints require Log Layer migration **V11**. See the [Loki setup and replay guide](docs/LOKI_LOG_SOURCES.md).

## ML, RAG, and LLM evaluations

These local benchmarks measure different stages. Each p95 covers only the operation named in its row.

| Evaluation | Result |
|---|---|
| V2 anomaly detection | **78.38% precision** and **45.31% recall** on 213 labeled synthetic cases. V2 detected 1 of 16 incidents in a separate 32-case holdout. |
| FastAPI inference | **36.32 ms p95** over 100 sequential requests after warmup. |
| Runbook retrieval (RAG) | Reciprocal rank fusion (RRF) ranked the expected runbook first for **17/20 queries** at **80.2 ms p95**. A cross-encoder reached 18/20 at 27.16 s p95. Both scored 0.9250 MRR@5. DevInsight retains RRF. |
| LLM diagnosis | In a 20-case comparison, **1/20** diagnoses met the grounding criterion with the current RRF prompt and **15/20** with logs alone. Treat generated diagnoses as advisory. |
| Action selection (experimental) | Context-aware rules with LLM fallback matched **24/32** expected actions on a synthetic holdout, up from 19/32. Action p95 rose from 1.89 s to 1.98 s. |

The action selector runs only in the evaluation harness. [Read the full evaluation report](docs/evals.md) for datasets, scoring criteria, per-case results, and reproduction commands.

## Verification

| Local environment | Verified behavior |
|---|---|
| [Windows regression and ingestion benchmark](docs/VERIFICATION.md#prior-stage-10-fixture) | 511 automated tests passed. All 336 distinct Kafka events had persisted V2 scores. The shortest burst peaked at 17.18 persisted events/s. |
| [Loki V11](docs/VERIFICATION.md#local-v11-loki-verification) | Replay skipped one duplicate, preserved log ID 9, and kept the import count at three. |
| [Docker Compose](docs/VERIFICATION.md#local-container-rehearsals) | Bundled Ollama 0.17.1 completed diagnosis with preloaded models. A separate Kafka replay preserved log IDs and ended with zero consumer lag. The registry override used locally tagged images. |
| [Single-node Kubernetes](docs/VERIFICATION.md#kubernetes-cold-pull-and-http-replay) | All six apps became ready. Ollama pulled both models into a fresh volume in 4 min 30 s. PostgreSQL stored 253 runbook chunks. Diagnosis succeeded on the first attempt in 129.3 s. Replay preserved the original IDs and counts. |

Remote application image pulls, multi-node deployments, and production capacity remain unverified.

## Documentation

[Setup and troubleshooting](docs/SETUP_GUIDE.md) · [Service internals](system-architecture/README.md) · [Kubernetes runbook](system-architecture/CONTAINER_DEPLOYMENT.md#kubernetes) · [Model serving and rollback](ml-pipeline/README.md) · [Retrieval experiments](docs/verification/rag_retrieval_experiments_and_final_decision.md) · [Verification and benchmarks](docs/VERIFICATION.md)
