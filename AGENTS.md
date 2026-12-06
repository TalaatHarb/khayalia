# AGENTS.md — Khayalia Studio Engineering & UI/UX Guidelines

This document provides persistent instructions for human contributors and AI coding agents working on **Khayalia Studio**.

## 1. Architecture & Module Boundaries

Khayalia uses a strict **client-server Maven reactor** (`net.talaatharb:khayalia`) modeled after `expanse-design`:

- **`khayalia-dto`**: Shared REST/client/MCP DTO records (no Spring/DB/UI dependencies).
- **`khayalia-domain`**: Pure domain invariants (shot lifecycle, artifact/version immutability, review permissions).
- **`khayalia-api`**: Shared `/api/v1/**` Spring MVC REST contract (`StudioApi`).
- **`khayalia-media-image`**: Local (`image-gen`-style `sd-cli` + offline Java2D `local-sketch`) and external OpenAI-compatible image generation & editing (`IMG2IMG`, `INPAINT`, `INSTRUCTION`).
- **`khayalia-media-audio`**: Local (`stt-tts`-style catalog with in-process ONNX Runtime inference for Kokoro-82M/Supertonic-3/MusicGen-Small, Cactus Whistle / `whisper.cpp` CLI STT, optional `stt-tts` MCP bridge, and pure-Java PCM WAV synth/VAD fallback) and external OpenAI/ElevenLabs TTS, Voice Cloning, Music/SFX, and STT.
- **`khayalia-persistence`**: Portable H2 + PostgreSQL Flyway migrations (`V1__initial_schema.sql`), `JdbcStudioRepository`, and `LocalMediaStorage`.
- **`khayalia-application`**: Studio workflow orchestration, sample project seeder (*The Golden Lantern*), Technical QC, FFmpeg/OTIO export, `McpHubService` (external MCP client hub), and `AiAssistantService` (with local Ollama auto-discovery and OpenAI-compatible LLM support).
- **`khayalia-api-web`**: Spring MVC controllers implementing `StudioApi` and uniform error mapping.
- **`khayalia-connector`**: OpenFeign `StudioClient`, bearer auth, and HTTPS-for-remote enforcement.
- **`khayalia-server`**: Spring Boot server (`127.0.0.1:8780` by default, Actuator, OpenAPI/Swagger UI).
- **`khayalia-mcp`**: First-class stdio MCP server exposing the studio API to external AI agents with `McpPolicy` gating.
- **`khayalia-desktop`**: JavaFX + FXML desktop client that auto-manages the local server by default (`LocalServer`).

### Strict Client-Boundary Rule
- `khayalia-desktop` and `khayalia-mcp` MUST talk to `khayalia-server` **only** through `khayalia-connector` (`/api/v1/**`).
- Never add dependencies on `khayalia-domain`, `khayalia-persistence`, `khayalia-application`, `khayalia-api-web`, `khayalia-server`, media modules, H2, or PostgreSQL to `khayalia-desktop` or `khayalia-mcp`. This is enforced by `maven-enforcer-plugin`.

## 2. Build, Local Run & Persistence Rules

- **Always run `mvn install` after changing shared modules** (`khayalia-dto`, `khayalia-api`, `khayalia-connector`, `khayalia-server`) before launching `mvn -pl khayalia-desktop javafx:run`. Running `javafx:run` on a single module resolves snapshot dependencies from `~/.m2/repository`, so `mvn package` alone can leave stale jars in `~/.m2`.
  ```powershell
  mvn clean install -Pbundle-local-server
  mvn -pl khayalia-desktop javafx:run
  ```
- **Keep database and media storage directory unified**: Both H2 (`spring.datasource.url`) and `LocalMediaStorage` MUST read the same `${khayalia.data-dir}` property (default `${KHAYALIA_DATA_DIR:${user.home}/.khayalia}`). Never point H2 to one directory and media files to another, or stored asset paths will drift from database rows.
- **Surefire on Java 25+**: Root `pom.xml` passes `-XX:+EnableDynamicAgentLoading -Dnet.bytebuddy.experimental=true` to `maven-surefire-plugin` so Spring Boot Test / Mockito listeners initialize cleanly on newer JDKs.
- **Keep MCP stdout pure JSON-RPC**: In `khayalia-mcp`, all logging (`logback.xml`) MUST go to `System.err`, never `System.out`.

## 3. AI & MCP First-Class Design

- **Agent-accessible studio (`khayalia-mcp`)**: Whenever new core capabilities are added to `StudioApi`, consider exposing corresponding read/write tools in `StudioMcpTools` with strict JSON schemas and `McpPolicy` enforcement.
- **Direct MCP Hub without AI (`McpHubService` / `McpHubTab`)**: Users must be able to register external MCP servers (`STDIO`, `STREAMABLE_HTTP`, `SSE`), inspect tool schemas, fill auto-generated or raw JSON inputs, and trigger tools directly without AI involvement.
- **Reviewable AI edits**: In-app AI assistance stages draft proposals (`AiProposalDto`) that users explicitly Accept or Reject before mutating approved studio artifacts.

## 4. UI / UX & JavaFX Styling Guidelines

- **Identity palette (used with restraint)**:
  - Midnight Navy: `#07152F`
  - Luminous Gold: `#E9B66D`
  - Keep main workspace forms, tables, and editors clean using default Windows/Modena surface colors. Reserve Midnight Navy and Luminous Gold for branding, top header, left stage navigation rail, active indicators, and primary action buttons.
- **Strict Foreground Contrast Rule (Mandatory)**:
  - Whenever Midnight Navy (`#07152F`, `#10254D`, `#132C5C`, or any dark navy) is used as a background, foreground text MUST have high light contrast (`#FFFFFF`, `#EEF2F7`, or `#E9B66D`) — **never black or dark text**.
  - Whenever Luminous Gold (`#E9B66D`) or light Windows surfaces (`#FFFFFF`, `#EDF1F7`, `#E3E9F2`) are used as a background, foreground text MUST be dark high-contrast (`#07152F` or `#1E293B`).
  - **Never leak dark container CSS selectors into nested controls**: Do not use broad descendant selectors like `.dark-container .tab` that bleed into nested JavaFX `TabPane`s inside stage views. Always scope nested `TabPane` styles with child combinators (`>`) or explicit style classes so inner horizontal tabs retain readable high-contrast labels.
- **Vertical Navigation Tabs**:
  - Primary left-side vertical stage tabs MUST render **horizontal upright text** with the **icon positioned underneath the text** (`VBox(label, icon)`, centered) — never rotated vertical text.
  - Keep tab selection single-active (cannot toggle off the active stage) with a clear Luminous Gold (`#E9B66D`) left active border indicator.
- **Window Startup & Layout**:
  - The main desktop stage MUST start **maximized by default** (`stage.setMaximized(true)`) with sensible minimum dimensions (`1080x700`).
  - Use FXML for all shell and stage layouts (`MainShell.fxml`, `tabs/*.fxml`), keeping controllers cleanly separated and implementing `StudioTabController`.
- **Responsiveness & Graceful Error Handling**:
  - Never perform HTTP, filesystem, or media generation work on the JavaFX Application Thread; always use `StudioContext.runAsync(...)`.
  - Optional preview loading (e.g., selecting a storyboard panel whose linked asset file is missing on disk) should degrade gracefully inline inside the preview area with actionable guidance instead of popping up repetitive blocking modal error alerts.
- **Dictation / Speech-to-Text (STT)**:
  - Paragraph-style creative inputs in Story & Bible (`StoryTab.fxml`) and Scenes & Shots (`ScenesShotsTab.fxml`) expose reusable `DictationControl` microphone buttons backed by `DesktopAudioRecorder` (16 kHz mono WAV) and `/api/v1/media/audio/stt`.
  - Keep STT integration settings grouped with other model/provider settings inside `AiSettingsTab` (**Model & API Providers** sub-tab) stored under provider ID `stt-dictation`. Default to `auto` (automatically preferring installed local `whistle-stt`, with support for `whisper-cpp`, `stt-tts` MCP bridge, and external OpenAI Whisper API).

## 5. CI/CD Build & Release Workflows

- **CI (`.github/workflows/build.yml`)**: Runs `mvn verify` across `ubuntu-latest` and `windows-latest` on Java 21 & 25, builds and smoke-tests the Windows portable `jpackage` zip (`.github/scripts/package-windows-portable.ps1`), and builds + smoke-tests `khayalia-server/Dockerfile` (`.github/scripts/smoke-test-server-image.sh`).
- **Release (`.github/workflows/release.yml`)**: Triggered by `v*` tags; publishes server & MCP jars, CycloneDX SBOM (`khayalia-sbom`), third-party license notices, per-OS executable desktop jars (bundling `khayalia-server.jar` inside `/local-server/`), Windows portable zip, multi-arch GHCR Docker image, and `SHA256SUMS.txt`.

## 6. Documentation

Project documentation lives in `docs/`:
- [`docs/README.md`](docs/README.md) — Studio overview, quick start, and documentation index.
- [`docs/architecture.md`](docs/architecture.md) — Maven reactor graph, strict client boundary, persistence, domain invariants, MCP/AI architecture, and security/packaging.
- [`docs/features.md`](docs/features.md) — Practical user guide for all 8 vertical stages in Khayalia Desktop.
- [`docs/local-models.md`](docs/local-models.md) — Setup guide for local `sd-cli` image models, in-process ONNX audio & Whistle/Whisper STT, Ollama LLMs, external BYOK APIs, and FFmpeg.
- [`docs/roadmap.md`](docs/roadmap.md) — Phase 1 (completed v0.1) through Phase 4 (collaboration & multi-format publishing).

Whenever you add or modify desktop stages, REST endpoints, MCP tools, media providers, or local model integrations, update the corresponding files in `docs/` alongside your code changes.

