# Travel Planner backend: GenAI observability with OpenTelemetry and Instana

A Spring Boot 3.5 / Java 21 backend that plans a trip with three cooperating agents (Explorer, Organizer, Planner)
built on LangGraph4j and LangChain4j. Every workflow, agent, tool and model call is traced with the
OpenTelemetry GenAI semantic conventions and exported to IBM Instana over OTLP/HTTP. The telemetry is created
explicitly with the plain OpenTelemetry Java SDK.

| Part | Technology |
|---|---|
| Web, WebSocket, JPA | Spring Boot 3.5 on Java 21 |
| Agent workflow | LangGraph4j 1.9 |
| Model access | LangChain4j 1.24, any OpenAI-compatible endpoint (Ollama, Groq, OpenAI) |
| Telemetry | OpenTelemetry Java SDK 1.68, OTLP/HTTP for traces and metrics |
| Storage | PostgreSQL, Redis |

## Run it with Docker Compose

Prerequisites: Docker with Compose, and either a local [Ollama](https://ollama.com) or an API key for another
OpenAI-compatible provider. Neither is needed with `USE_LLM=false` (see below). To see the traces you also need an
Instana tenant.

**1. Create your configuration file from the sample**

```bash
cp docker-compose.env.example docker-compose.env
```

`docker-compose.env` is listed in `.gitignore`, so your keys stay out of git. Only the `.example` file is meant
to be committed. Never put real keys in the sample.

**2. Replace the placeholder values** (the table below explains each one). At a minimum, set the Instana endpoint
and key, or turn the export off (see [Running without Instana](#running-without-instana)).

**3. Start the stack**

```bash
docker compose up -d --build
```

This starts the backend, PostgreSQL and Redis. Pass `--build` whenever you change the code.

**4. Check that it is up**

```bash
curl http://localhost:8000/health        # {"status":"healthy", ...}
```

The API documentation is at http://localhost:8000/api/docs.

**5. Create a plan**

```bash
curl -X POST http://localhost:8000/api/v1/travel-plans \
  -H "Content-Type: application/json" \
  -d '{
        "location": "Ladakh, India",
        "start_date": "2027-01-20",
        "end_date": "2027-01-25",
        "group_size": 2,
        "budget": "mid-range",
        "interests": ["sightseeing", "culture"],
        "pace": "moderate"
      }'
```

`start_date` must be in the future and `end_date` after it. `budget` is `budget`, `mid-range` or `luxury`,
`pace` is `relaxed`, `moderate` or `packed`, and `group_size` is 1 to 50. The call returns `202` with a `plan_id`
at once, and the agents continue in the background. Follow the plan with:

```bash
curl http://localhost:8000/api/v1/travel-plans/<plan_id>/status      # progress while it runs
curl http://localhost:8000/api/v1/travel-plans/<plan_id>/results     # recommendations once it is completed
```

With `USE_LLM=true` a plan takes minutes, because each agent waits on the model. With `USE_LLM=false` it takes a few
seconds.

**6. Look at the trace in Instana**

One plan request is one trace: the `POST` entry span, `travel_plans.create`, `agent_service.execute_workflow`, the
`invoke_agent travel_planner` workflow span, then `explorer.task`, `organizer.task` and `planner.task` with their
`*.tool` and `<provider>.chat` children. The service appears as `travel-planner-backend` (the value of
`OTEL_SERVICE_NAME`). Token and latency metrics are exported every 30 seconds, and are only recorded when a model is
actually called.

## What to put in `docker-compose.env`

| Variable | Sample value | What to do with it |
|---|---|---|
| `USE_LLM` | `true` | `true` calls a real model. `false` uses built-in sample data, so no model, no API key and no metrics. |
| `OPENAI_API_BASE` | `http://host.docker.internal:11434/v1` | Base URL of an OpenAI-compatible API. For Ollama on your machine keep the sample (the backend runs inside Docker, so it must use `host.docker.internal`). For Groq use `https://api.groq.com/openai/v1`, for OpenAI `https://api.openai.com/v1`. The provider name on the spans (`ollama`, `groq`, `openai`) is derived from this URL. |
| `OPENAI_API_KEY` | `ollama` | Ollama ignores it, but the client needs a non-empty value. For Groq or OpenAI put your real key here. |
| `MODEL_NAME` | `llama3.1:8b` | The model to call. For Ollama it must already be pulled (`ollama pull llama3.1:8b`). |
| `LLM_TEMPERATURE` | `0.7` | Sampling temperature. It is recorded on the chat spans. |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `https://otlp-<region>-saas.instana.io:4318` | Your Instana OTLP/HTTP endpoint. Replace `<region>`. The `/v1/traces` and `/v1/metrics` paths are added for you. |
| `OTEL_EXPORTER_OTLP_HEADERS` | `x-instana-key=<your-instana-agent-key>` | Replace the placeholder with your Instana agent key. Keep the `x-instana-key=` prefix. |
| `INSTANA_HOST` | `otlp-<region>-saas.instana.io` | The same host as the endpoint, without scheme and port. Sent as the `x-instana-host` header. |
| `OTEL_SERVICE_NAME` | `travel-planner-backend` | The service name shown in Instana. Change it if you run several copies. |
| `OTEL_RESOURCE_ATTRIBUTES` | `INSTANA_PLUGIN=genai` | Keep as it is. It switches on Instana's GenAI views. Without it the spans arrive, but the GenAI views are not activated. |
| `OTEL_CAPTURE_CONTENT` | `false` | `true` also records prompts, completions, tool arguments and results, and task input and output. They can contain user data and are not truncated, so enable it only in a non-production setup. |
| `GOOGLE_PLACES_API_KEY`, `GOOGLE_MAPS_API_KEY`, `WEATHER_API_KEY` | commented out | Not used today. Leave them commented out. |

The `<region>` and key placeholders are not valid values: replace them, or run without export.

### Values that are fixed in `docker-compose.yml`

`DATABASE_URL`, `REDIS_URL`, `SECRET_KEY` and `CORS_ORIGINS` are set in [`docker-compose.yml`](docker-compose.yml) with
local development values (the database user and password are `traveluser` / `travelpass`, and the `SECRET_KEY` is a
development key). That is fine on your machine. Before you run this anywhere shared, change the credentials and the
`SECRET_KEY`.

## Variations

### Running without Instana

```bash
OTEL_ENABLED=false docker compose up -d --build
```

Nothing is exported. The application and its spans work as before, but there is nowhere to see them.

### Running without a model

Set `USE_LLM=false` in `docker-compose.env`. The agents then use built-in sample data. The whole application still
works and still produces spans, but no model calls happen, so no chat spans and no token metrics. Set
`SIMULATE_TOOL_LATENCY=false` to make the tools answer at once.

### Using a hosted model instead of Ollama

Set `OPENAI_API_BASE`, `OPENAI_API_KEY` and `MODEL_NAME` for the provider, for example Groq or OpenAI as in the
table above, and keep `USE_LLM=true`.

## Run it from source

Requirements: JDK 21, Maven 3.9, PostgreSQL and Redis. The compose file can provide the last two:

```bash
docker compose up -d db redis
```

Then start the application with its environment set. `DATABASE_URL` is required, and the application stops at
start-up without it. Note that when the backend runs on your machine and not inside Docker, Ollama is at
`localhost`, not `host.docker.internal`:

```bash
export DATABASE_URL=postgresql://traveluser:travelpass@localhost:5432/travelplanner
export SECRET_KEY=<a-long-random-string>
export USE_LLM=true
export OPENAI_API_BASE=http://localhost:11434/v1
export OTEL_EXPORTER_OTLP_ENDPOINT=https://otlp-<region>-saas.instana.io:4318
export OTEL_EXPORTER_OTLP_HEADERS=x-instana-key=<your-instana-agent-key>
export INSTANA_HOST=otlp-<region>-saas.instana.io
mvn spring-boot:run
```

Locally the application listens on port `8100` (set `PORT` to change it). The Docker image uses `8000`.

## Do not add other Java instrumentation

Do not run this application with the OpenTelemetry Java agent (`-javaagent`) or with Instana's automatic Java
instrumentation attached. The application builds its own OpenTelemetry SDK and exports its GenAI spans itself. When
another Java instrumentation is active in the same JVM, the GenAI spans might be ignored: they may not be captured,
or may not show up in the trace view.

## Keeping secrets out of git

- Commit `docker-compose.env.example` with placeholders only.
- Keep your real `docker-compose.env` local. It is in `.gitignore`.
- If a real key was ever committed or shared, rotate it in Instana.
