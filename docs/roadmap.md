# Khayalia Studio Roadmap

This roadmap is grounded in [`original-plan.md`](../original-plan.md) and tracks Khayalia Studio's evolution from the completed v0.1 end-to-end vertical slice through deep studio workflows, 3D/Blender/AI-video production, and multi-user collaboration.

> **Core architectural invariant across every phase**: A shot must remain producible, reviewable, approvable, and assembleable without caring whether its take came from a human artist, Blender, a local model, or a cloud API.

---

## Phase 1 (Completed — v0.1 Vertical Slice)

The end-to-end local-first creative studio is built, verified on Java 21 & 25 across Windows and Linux, and ships with a playable sample short film (*The Golden Lantern*):

- **Strict client-server architecture**: 12-module Maven reactor with `maven-enforcer-plugin` preventing `khayalia-desktop` and `khayalia-mcp` from bypassing `khayalia-connector` (`/api/v1/**`).
- **Default local-only server**: Automatic bearer-token provisioning (`~/.khayalia/local-api-token`), loopback-bound Spring Boot server (`127.0.0.1:8780`), unified `${khayalia.data-dir}` for H2 + `LocalMediaStorage`, and PostgreSQL profile (`--spring.profiles.active=postgres`) via portable Flyway migrations.
- **8-stage JavaFX desktop workspace**: Story & Bible, Scenes & Shots, Storyboards & Art, Audio Studio, Assets & QC, Timeline & Export, Direct MCP Hub, and AI & Settings.
- **Local + external media pipelines**:
  - Image generation & editing (`IMG2IMG`, `INPAINT`, `INSTRUCTION`) via `sd-cli` (`local-sdcpp`), built-in `local-sketch`, and OpenAI-compatible HTTP APIs.
  - Audio TTS, voice cloning, music/SFX, and STT via in-process ONNX (`kokoro-82m`, `supertonic-3`, `musicgen-small`), Whistle/Whisper CLI dictation (`auto` defaulting to installed `whistle-stt`), optional `stt-tts` MCP bridge, built-in pure-Java PCM synth/VAD, and OpenAI/ElevenLabs HTTP APIs.
  - AI Co-Director with local Ollama auto-discovery, OpenAI-compatible LLM support, and reviewable draft proposals.
- **Production invariants & export**: Shot lifecycle state machine, immutable approved asset versions with redacted provenance, automated Technical QC (duration, provenance, file readability, SHA-256 checksum), FFmpeg MP4/WAV & OpenTimelineIO (`OTIO_JSON`) export, and portable `.zip` project archives.
- **Bidirectional MCP**: 33-tool stdio MCP server (`khayalia-mcp`) with `McpPolicy` gating (`READ_ONLY`, `ALLOW`, `DENY`) plus direct AI-free external `McpHubService` (`STDIO`, `STREAMABLE_HTTP`, `SSE`).
- **CI/CD & supply chain**: GitHub Actions build/verify matrix, Windows `jpackage` portable zip, multi-arch GHCR Docker image, CycloneDX SBOM, third-party license notices, and `SHA256SUMS.txt`.

---

## Phase 2 (Next — v0.2 Studio Workflow Depth)

Deepen day-to-day creative control, continuity tracking, and local model usability without sacrificing simplicity:

- **Continuity snapshots & dependency impact graph**:
  - Snapshot approved Story Bible entries, linked character/location/prop asset versions, and lighting/wardrobe notes per scene and shot.
  - Track downstream dependencies so updating a character sheet or screenplay revision highlights affected shots and takes as *stale/review-needed* without mutating approved artifacts.
- **Interactive inpainting mask brush canvas**:
  - Built-in JavaFX drawing overlay in **Storyboards & Art** to paint, erase, feather, and preview inpaint masks directly over the source image before calling `INPAINT`.
- **Audio waveform & interactive multi-track timeline**:
  - Render real PCM waveform previews in **Audio Studio** and on `A1`/`A2` timeline tracks.
  - Direct timeline playhead scrubbing, drag-and-drop clip reordering/trimming, snap-to-grid, and live animatic preview playback inside the desktop client.
- **In-app local model manager & downloader**:
  - Browse `image-gen` (`sd-cli` / GGUF) and `stt-tts` (ONNX / Whistle / Whisper) model catalogs directly inside **AI & Settings** with disk-size estimates, license notices, SHA-256 verification, and resumable downloads into `~/.khayalia/models`.
- **Richer structured AI proposals**:
  - Expand `AiAssistantService` proposals from single-item drafts to structured multi-shot scene breakdowns, screenplay-to-storyboard batch proposals, and advisory AI continuity checks with side-by-side diffs before acceptance.
- **Portable project import & restore**:
  - Complement `.zip` export with validated package import, checksum verification, and missing-asset repair prompts.

---

## Phase 3 (v0.3 — 3D, Blender & AI Video)

Deliver the full **3D scene-to-AI reference-video** workflow specified in `original-plan.md` Chapter 20 while keeping 3D tools and video providers completely pluggable:

- **Blender headless render & blocking bridge**:
  - Manage linked `.blend` scenes as versioned project assets (`MODEL_3D`), launch Blender for visual blocking, and execute controlled headless playblast/camera renders with deterministic frame ranges, lens metadata, and auxiliary passes (depth, normal, masks).
- **Versioned `ShotReferencePackage` pipeline (3D blockout → reference render → AI video)**:
  - Bundle a 3D motion-reference video, semantically labeled visual anchors (`character`, `character_sheet`, `location`, `prop`, `composition`, `style`, `lighting`), optional audio references, and camera metadata into an immutable versioned input package.
  - Submit reference packages to local or cloud AI video providers while preserving the Blender render itself as a valid take or hybrid base.
- **Procedural 3D & mesh provider adapters**:
  - Pluggable adapters for procedural 3D / Forma-Pipe workflows, image-to-3D / text-to-3D mesh generators, and external 3D MCP tools with tool-capability discovery.
- **Asynchronous cancellable worker queue with GPU VRAM budgets**:
  - Persistent background `ProductionJob` runner supporting progress streaming, cancellation, retries, local GPU VRAM detection/queuing (avoiding concurrent OOM across `sd-cli`, ONNX, Ollama, and Blender), and optional remote worker delegation.

---

## Phase 4 (v0.4 — Remote Server, Collaboration & Multi-Format Publishing)

Scale Khayalia from single-creator local studios to shared team servers and multi-format visual storytelling:

- **S3-compatible object storage**:
  - Pluggable storage backend alongside `LocalMediaStorage` so remote deployments store large video/audio/3D binaries in S3/MinIO/R2 with stable object IDs and checksums, keeping raw credentials strictly server-side.
- **OAuth2 / OIDC & scoped token management**:
  - Multi-user authentication via OIDC alongside revocable, project-scoped bearer tokens for remote desktop clients and MCP agents.
- **Multi-user workspaces, roles & review threads**:
  - Shared projects, role-based access control (owner, director, artist, reviewer, read-only), threaded frame-accurate review comments, optimistic concurrency warnings on stale revisions, and audit timelines.
- **Multi-format storytelling & publishing targets** (`original-plan.md` Chapter 21):
  - Reuse the same Story Bible, characters, 2D/3D assets, and scene structure across independent output pipelines:
    - **Graphic novels & comics**: Page/panel layouts, speech bubbles, lettering layers, and print/CBZ/PDF export.
    - **Illustrated books & visual novels**: Branching narrative nodes, portrait/background staging, and structured JSON/EPUB/web bundle exports.
