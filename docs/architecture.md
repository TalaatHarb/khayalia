# Khayalia Studio Architecture

Khayalia Studio is built as a **strict client-server Maven reactor** (`net.talaatharb:khayalia`, Java 21+, Spring Boot 3.5.8, JavaFX 21). Every client—whether the JavaFX desktop application or the stdio MCP bridge—talks to `khayalia-server` exclusively over the versioned `/api/v1/**` REST contract.

---

## 1. Maven Reactor & Module Graph

```mermaid
graph TB
    subgraph Clients["Clients (Strict HTTP-Only Boundary)"]
        DESKTOP["khayalia-desktop<br/>JavaFX + FXML Client<br/>+ LocalServer manager"]
        MCP["khayalia-mcp<br/>Stdio MCP Server<br/>+ McpPolicy"]
    end

    subgraph SharedContract["Shared Contract & Client Connector"]
        CONN["khayalia-connector<br/>OpenFeign StudioClient<br/>Bearer Auth & HTTPS Guard"]
        API["khayalia-api<br/>StudioApi (/api/v1/**)"]
        DTO["khayalia-dto<br/>Pure Java Records"]
    end

    subgraph Server["Server Runtime (khayalia-server)"]
        SRV["khayalia-server<br/>Spring Boot, Security,<br/>Actuator, OpenAPI/Swagger"]
        WEB["khayalia-api-web<br/>StudioController &<br/>ApiExceptionHandler"]
        APP["khayalia-application<br/>Studio, Media, AI Assistant,<br/>McpHubService, QC, Export"]
        DOM["khayalia-domain<br/>ShotLifecycle, ArtifactInvariants,<br/>FountainParser"]
        PERS["khayalia-persistence<br/>Flyway (H2/Postgres),<br/>JdbcStudioRepository,<br/>LocalMediaStorage"]
        IMG["khayalia-media-image<br/>LocalSdCpp, LocalSketch,<br/>ExternalHttpImage"]
        AUD["khayalia-media-audio<br/>LocalAudioCatalog (ONNX/CLI/Synth),<br/>ExternalHttpAudio"]
    end

    DESKTOP --> CONN
    MCP --> CONN
    CONN --> API
    API --> DTO

    SRV --> WEB
    SRV --> APP
    SRV --> PERS
    SRV --> IMG
    SRV --> AUD
    WEB --> API
    WEB --> APP
    APP --> DOM
    APP --> PERS
    APP --> IMG
    APP --> AUD
    PERS --> DOM
    PERS --> DTO
    DOM --> DTO
    IMG --> DTO
    IMG --> DOM
    AUD --> DTO
    AUD --> DOM
```

### All 12 Modules

| # | Module | Responsibility |
|---|---|---|
| 1 | `khayalia-dto` | Pure Java records and enums shared across REST, Feign client, desktop, and MCP (`ApiDtos`, `StoryDtos`, `ProductionDtos`, `MediaDtos`, `McpDtos`, `AiDtos`). Zero Spring, DB, or UI dependencies. |
| 2 | `khayalia-domain` | Pure domain rules: `ShotLifecycle` state machine, `ArtifactInvariants` (approval immutability, AI auto-approval block, provenance secret redaction), `FountainParser`, and `StudioDomainException`. |
| 3 | `khayalia-api` | Shared Spring MVC `/api/v1/**` REST interface (`StudioApi`) implemented by `StudioController` and consumed by OpenFeign `StudioClient`. |
| 4 | `khayalia-media-image` | `ImageMediaFacade` routing across `LocalSdCppImageProvider` (`sd-cli`), `LocalStoryboardSketchProvider` (offline Java2D), and `ExternalHttpImageProvider` (OpenAI-compatible `/v1/images/generations` & `/v1/images/edits`). |
| 5 | `khayalia-media-audio` | `AudioMediaFacade` routing across `LocalAudioCatalogProvider` (in-process ONNX runtime, Whistle/Whisper CLI, optional `stt-tts` MCP bridge, Windows SAPI, pure-Java 24 kHz PCM synth & VAD) and `ExternalHttpAudioProvider` (OpenAI / ElevenLabs-compatible). |
| 6 | `khayalia-persistence` | Portable Flyway migration (`V1__initial_schema.sql`) supporting both H2 and PostgreSQL, `JdbcStudioRepository`, and content-hashed `LocalMediaStorage`. |
| 7 | `khayalia-application` | `StudioApplicationService` (projects, story bible, screenplay, scenes/shots, storyboards, assets, takes, Technical QC, FFmpeg/OTIO export, *The Golden Lantern* sample seeder), `MediaApplicationService`, `McpHubService`, and `AiAssistantService`. |
| 8 | `khayalia-api-web` | Spring MVC `StudioController` implementing `StudioApi` and `ApiExceptionHandler` mapping domain errors into structured `ApiError` JSON payloads. |
| 9 | `khayalia-connector` | OpenFeign `StudioClient`, `ConnectorConfiguration` (bearer auth header, `Retryer.NEVER_RETRY` for safe non-idempotent mutations, 120 s read timeout, HTTPS-for-remote enforcement), and `ConnectorException`. |
| 10 | `khayalia-server` | Spring Boot executable server (`127.0.0.1:8780` by default), `SecurityConfiguration` (owner & read-only bearer tokens, mutation audit filter), Actuator health probes, and Springdoc Swagger UI. |
| 11 | `khayalia-mcp` | First-class stdio JSON-RPC MCP server (`McpApplication`, `StudioMcpTools`, `McpPolicy`) exposing 33 studio tools to external AI agents. All logging routes to `System.err` to keep stdout pure JSON-RPC. |
| 12 | `khayalia-desktop` | JavaFX 21 + FXML desktop studio with 8 vertical stage tabs, `LocalServer` lifecycle manager, `StudioContext` background executor, and `DesktopAudioRecorder` / `DictationControl` microphone capture. |

---

## 2. Strict Client-Boundary Rule

Both `khayalia-desktop/pom.xml` and `khayalia-mcp/pom.xml` enforce a compile/build-time architectural boundary via `maven-enforcer-plugin` (`bannedDependencies`). Neither client module may depend on:

- `khayalia-domain`, `khayalia-persistence`, `khayalia-application`, `khayalia-api-web`, `khayalia-server`
- `khayalia-media-image`, `khayalia-media-audio`
- `spring-boot-starter-web`, `spring-boot-starter-jdbc`, `com.h2database:*`, or `org.postgresql:*`

This guarantees that local mode and remote-server mode exercise the **exact same REST API, authentication, validation, and serialization path**.

---

## 3. Persistence & Unified `khayalia.data-dir`

### Relational Schema (H2 + PostgreSQL)

Flyway manages schema evolution via portable SQL (`khayalia-persistence/src/main/resources/db/migration/V1__initial_schema.sql`), covering 15 tables:

- `studio_projects`, `story_bible_entries`, `screenplay_revisions`
- `studio_scenes`, `studio_shots`, `storyboard_panels`
- `studio_assets`, `asset_versions`, `production_takes`, `studio_reviews`, `production_jobs`
- `studio_timelines`
- `provider_configs`, `mcp_servers`, `ai_proposals`

**Default local profile (`application.yml`):**
- Embedded H2 file database: `jdbc:h2:file:${khayalia.data-dir}/studio;DB_CLOSE_ON_EXIT=FALSE`
- `khayalia.deployment-mode: LOCAL`

**PostgreSQL profile (`application-postgres.yml`, enabled via `--spring.profiles.active=postgres`):**
- Configurable via `KHAYALIA_DB_URL`, `KHAYALIA_DB_USER`, `KHAYALIA_DB_PASSWORD`
- `khayalia.deployment-mode: REMOTE`

### Unified Storage Directory

Both the H2 database and `LocalMediaStorage` read the same `${khayalia.data-dir}` property (default `${KHAYALIA_DATA_DIR:${user.home}/.khayalia}`):

```text
~/.khayalia/
├── studio.mv.db                      # Embedded H2 database (local mode)
├── local-api-token                   # Auto-provisioned 64-char hex bearer token
├── local-server.log                  # Managed local server log
├── cache/
│   └── khayalia-server.jar           # Extracted embedded server jar (release builds)
├── models/                           # Optional local model weights
│   ├── image/
│   └── audio/
└── projects/
    └── <project-uuid>/
        ├── assets/
        │   └── <asset-uuid>/
        │       └── v<N>-<filename>   # Immutable versioned media binaries
        └── exports/
            ├── <name>.mp4 / .otio.json
            └── khayalia-project-<project-uuid>.zip
```

Keeping database rows and media files under a single root prevents path drift when moving workspaces or running multiple isolated instances with `KHAYALIA_DATA_DIR`. `LocalMediaStorage` also enforces path-traversal checks (`resolveSafe`) and computes SHA-256 digests on every stored asset version and export archive.

---

## 4. Core Domain Invariants

### Shot Lifecycle State Machine

`ShotLifecycle` enforces canonical transitions so shots move cleanly from early planning to timeline-ready assembly while permitting controlled rework:

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> BRIEF_READY

    BRIEF_READY --> WAITING_FOR_ASSETS
    BRIEF_READY --> READY_TO_PRODUCE
    BRIEF_READY --> DRAFT

    WAITING_FOR_ASSETS --> READY_TO_PRODUCE
    WAITING_FOR_ASSETS --> BRIEF_READY

    READY_TO_PRODUCE --> PRODUCING
    READY_TO_PRODUCE --> WAITING_FOR_ASSETS
    READY_TO_PRODUCE --> BRIEF_READY

    PRODUCING --> CANDIDATE_REVIEW
    PRODUCING --> READY_TO_PRODUCE

    CANDIDATE_REVIEW --> APPROVED
    CANDIDATE_REVIEW --> READY_TO_PRODUCE

    APPROVED --> READY_FOR_ASSEMBLY
    APPROVED --> BRIEF_READY

    READY_FOR_ASSEMBLY --> APPROVED
    READY_FOR_ASSEMBLY --> BRIEF_READY
```

Invalid transitions fail with HTTP `409 Conflict` (`INVALID_SHOT_TRANSITION`). Approving a take automatically promotes its parent shot to `READY_FOR_ASSEMBLY` and records the `approvedTakeId`.

### Immutable Artifact Versions & Provenance

Enforced by `ArtifactInvariants`:
- **Approval immutability**: Once an `AssetVersion` or screenplay revision reaches `ApprovalStatus.APPROVED`, in-place mutation is blocked (`APPROVED_ARTIFACT_IMMUTABLE`). Revisions must be created as new numbered versions (`v2`, `v3`, …).
- **Provenance tracking**: Every generated, imported, or MCP-captured version records a `ProvenanceDto` containing `origin`, `providerId`, `modelId`, `prompt`, `negativePrompt`, `seed`, `parameters`, `inputArtifactVersionIds`, `jobId`, `license`, `author`, and `generatedAt`.
- **Automatic secret redaction**: `ArtifactInvariants.sanitizeProvenance(...)` automatically replaces any parameter key containing `key`, `token`, `secret`, `password`, or `authorization` with `[REDACTED]` before persistence.
- **Explicit human approval**: `ReviewType.AI_QC` cannot issue an `APPROVE` decision (`AI_CANNOT_AUTO_APPROVE`, HTTP `403 Forbidden`). Technical QC (`TECHNICAL_QC`) verifies duration, provenance presence, file existence on disk, and SHA-256 checksum integrity, recording findings as advisory review items prior to human approval.

---

## 5. First-Class AI & MCP Architecture

Khayalia treats MCP as a **bidirectional** architecture:

### A. Outbound: Khayalia as an MCP Server (`khayalia-mcp`)

External AI coding/creative agents connect over stdio to `khayalia-mcp`, which delegates every call to `khayalia-server` via `StudioClient`:

- **33 registered tools** across projects, Story Bible, Fountain screenplay, scenes/shots, storyboards, image generation & editing, audio TTS/cloning/music/STT, takes & Technical QC, timeline & export, external MCP hub inspection/invocation, and AI assistant/proposals.
- **Tool annotations & `McpPolicy` gating**: Each tool declares whether it is read-only or mutating. Policy is configured via environment variables:
  - `KHAYALIA_MCP_READ_ONLY=true` — blocks all mutating tools.
  - `KHAYALIA_MCP_ALLOW` — CSV allow-list (supports exact names and trailing `*` prefix wildcards, e.g. `khayalia_list_*,khayalia_get_*`).
  - `KHAYALIA_MCP_DENY` — CSV deny-list evaluated before `ALLOW`.
- **Pure stdio transport**: `khayalia-mcp/src/main/resources/logback.xml` directs all log output to `System.err` so `System.out` carries only JSON-RPC frames.

### B. Inbound: Direct External MCP Hub (`McpHubService` & `McpHubTab`)

Khayalia also acts as an **MCP client** that works **completely without an AI model**:

- Supports all three MCP transports via the official Java MCP SDK (`io.modelcontextprotocol.sdk:mcp`):
  - `STDIO` (`command`, `args`, `env`)
  - `STREAMABLE_HTTP` (`endpointUrl`, `headers`, optional write-only `bearerToken`)
  - `SSE` (`endpointUrl`, `headers`, optional write-only `bearerToken`)
- Connects to registered external MCP servers (e.g., Blender MCP, filesystem, audio/image bridges, or even Khayalia's own MCP server), discovers tools and their JSON Schemas, renders dynamic input forms (or raw JSON), executes tools directly, and optionally saves returned `ImageContent` / `AudioContent` binaries directly into the active project as versioned assets with `origin="MCP_TOOL"` provenance.

### C. In-App AI Co-Director (`AiAssistantService`)

- Connects to configured OpenAI-compatible chat endpoints (`LLM` category providers) or auto-discovers local Ollama chat models (`http://127.0.0.1:11434`), falling back gracefully to a built-in deterministic studio copilot when offline.
- **Reviewable proposals**: When `createProposal=true`, AI suggestions are persisted in `ai_proposals` (`PENDING`) as structured drafts (`STORY_BIBLE_ENTRY`, `SCREENPLAY_REVISION`, `SHOT_BREAKDOWN`, `STORYBOARD_PROMPT`, `CONTINUITY_NOTE`, `TIMELINE_SUGGESTION`). Nothing mutates project artifacts until a user explicitly calls Accept or Reject.

---

## 6. Security & Release Packaging

### Security Model

- **Loopback by default**: `khayalia-server` binds to `127.0.0.1:8780` with stateless bearer-token authentication (`SecurityConfiguration`).
- **Token strength & constant-time comparison**: `KHAYALIA_API_TOKEN` must be at least 32 URL-safe characters (`[A-Za-z0-9._~-]+`) and is compared using `MessageDigest.isEqual`. An optional distinct `KHAYALIA_READ_TOKEN` grants `GET /api/v1/**` read-only access while blocking write endpoints (`403 FORBIDDEN`).
- **Public endpoints**: Only `/actuator/health/**`, `/actuator/info`, `/v3/api-docs/**`, and `/swagger-ui/**` are unauthenticated; every `/api/v1/**` endpoint requires a valid bearer token.
- **Mutation audit logging**: `AuditFilter` logs caller identity, HTTP method, path, and response status for all non-GET requests.
- **HTTPS enforcement for remote servers**: `ConnectorConfiguration` rejects plain `http://` URLs for any non-loopback host (`127.0.0.1`, `localhost`, `[::1]`).

### CI/CD & Distribution Artifacts

- **CI (`.github/workflows/build.yml`)**:
  - `mvn clean verify` matrix across `windows-latest` and `ubuntu-latest` on Java 21 and Java 25.
  - Builds and smoke-tests the Windows portable `jpackage` zip (`.github/scripts/package-windows-portable.ps1`).
  - Builds and smoke-tests the `khayalia-server` Docker image (`.github/scripts/smoke-test-server-image.sh`).
- **Releases (`.github/workflows/release.yml`, triggered on `v*` tags)**:
  - `khayalia-desktop-<version>-<linux|windows|macos>.jar` (client + bundled `/local-server/khayalia-server.jar` with OS-specific JavaFX natives)
  - `khayalia-<version>-windows-portable.zip` (`jpackage` app image with bundled JRE — no Java install required)
  - `khayalia-server-<version>.jar` and multi-arch GHCR Docker image (`linux/amd64`, `linux/arm64`, non-root `khayalia` user, `VOLUME /data`)
  - `khayalia-mcp-<version>.jar` (stdio MCP bridge)
  - Supply-chain artifacts: CycloneDX SBOM (`khayalia-<version>-sbom.cdx.json` & `.xml`), `THIRD-PARTY-NOTICES.txt`, and `SHA256SUMS.txt`
