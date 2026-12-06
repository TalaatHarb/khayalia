# Khayalia Studio

<p align="center">
  <img src="img/Logo.png" alt="Khayalia Studio Logo" width="120"/>
</p>

An open-source, local-first, AI-assisted creative production studio for developing stories and bringing them to life through film, animation, and future graphic novels.

## Architecture

Khayalia uses a strict **client-server Maven architecture** (modeled after `expanse-design`):

- **Default Local-Only Server (`127.0.0.1:8780`)**: Launching the JavaFX desktop client automatically provisions a local bearer token (`~/.khayalia/local-api-token`), starts `khayalia-server` bound strictly to loopback with an embedded H2 + Flyway database, and shuts it down cleanly on exit. Remote HTTPS deployments (including PostgreSQL via `--spring.profiles.active=postgres`) are supported with the same OpenFeign connector.
- **Strict Client Boundary**: `khayalia-desktop` and `khayalia-mcp` communicate exclusively with `khayalia-server` over `/api/v1/**` via `khayalia-connector` (enforced at build time by `maven-enforcer-plugin`).

### Modules

| Module | Role |
|---|---|
| `khayalia-dto` | Shared REST/client/MCP data transfer records |
| `khayalia-domain` | Shot lifecycle rules & artifact/version invariants |
| `khayalia-api` | Shared `/api/v1/**` HTTP interface (`StudioApi`) |
| `khayalia-media-image` | Local (`image-gen`-style `sd-cli` + offline Java2D storyboard sketch) & external OpenAI-compatible image generation/editing (`IMG2IMG`, `INPAINT`, `INSTRUCTION`) |
| `khayalia-media-audio` | Local (`stt-tts`-style Kokoro/Pocket/Chatterbox/MusicGen/StableAudio/Whistle catalog + pure-Java PCM WAV synth) & external OpenAI/ElevenLabs audio generation, voice cloning, music/SFX, and STT |
| `khayalia-persistence` | Flyway SQL schema (H2 & PostgreSQL) + JDBC repository + local content-addressed media storage |
| `khayalia-application` | Core studio orchestration, sample short film seeder (*The Golden Lantern*), Technical QC, FFmpeg/OTIO export, external MCP Hub client, and first-class AI assistant |
| `khayalia-api-web` | Spring MVC REST controllers & uniform error handling |
| `khayalia-connector` | OpenFeign HTTP client + bearer auth + HTTPS enforcement |
| `khayalia-server` | Spring Boot server (`127.0.0.1:8780`, Actuator, OpenAPI/Swagger UI) |
| `khayalia-mcp` | First-class stdio MCP server exposing the studio API to AI agents (`McpPolicy` read/write & allow/deny gating) |
| `khayalia-desktop` | JavaFX + FXML desktop client with 8 vertical icon tabs |

## Desktop Vertical Tabs

1. **Story & Bible** — Characters, locations, props, lore, style rules, and versioned Fountain screenplay editor.
2. **Scenes & Shots** — Scene breakdown, shot list, continuity tags, shot lifecycle state transitions, and storyboard panel creation.
3. **Storyboards & Art** — Local (`local-sketch`, `local-sdcpp`) and external HTTP text-to-image + `IMG2IMG`/`INPAINT`/`INSTRUCTION` editing, linked directly to storyboard panels and versioned assets.
4. **Audio Studio** — Local (`local-audio`) and external HTTP TTS, Voice Cloning (reference WAV), Music/SFX generation, and Speech-to-Text with built-in WAV playback.
5. **Assets & QC** — Immutable asset version history, provenance viewer, binary preview/playback, Shot Takes, Technical QC checks, and Approve/Revise/Reject review workflow.
6. **Timeline & Export** — Multi-track V1/A1/A2 visual timeline canvas, auto-assembly from takes/audio, and export to OpenTimelineIO JSON (`OTIO_JSON`), FFmpeg MP4 (`MP4_FFMPEG`), WAV mix (`WAV_MIX`), or portable project ZIP.
7. **MCP Hub** — Connect external MCP servers (`STDIO`, `STREAMABLE_HTTP`, `SSE`), discover tools and their JSON schemas, auto-generate input forms, and **trigger MCP tools directly without AI involvement**.
8. **AI & Settings** — AI Studio Assistant with reviewable draft proposals (Accept/Reject), BYOK provider & local model settings, and Khayalia MCP Server setup for external AI agents.

## Quick Start

### Prerequisites
- Java 21+ (tested with Java 25)
- Apache Maven 3.9+
- Optional: `ffmpeg` on `PATH` for MP4/WAV timeline rendering; `sd-cli` + weights for local diffusion (`local-sdcpp`)

### Build, Test & Install Locally
```powershell
mvn clean install -Pbundle-local-server
```

### Run Desktop Client (auto-starts local server on `127.0.0.1:8780`)
```powershell
mvn -pl khayalia-desktop javafx:run
```

### Run Standalone Server (optional)
```powershell
$env:KHAYALIA_API_TOKEN = "your-at-least-32-character-secret-token-here"
java -jar khayalia-server\target\khayalia-server-0.1.0-SNAPSHOT.jar
```
Swagger UI is available at `http://127.0.0.1:8780/swagger-ui.html`.

### Connect an AI Agent to Khayalia's MCP Server
Configure your MCP-compatible client (Copilot CLI, Claude Desktop, Codex, etc.) with stdio command:
```powershell
java -jar D:\workspace\khayalia\khayalia-mcp\target\khayalia-mcp-0.1.0-SNAPSHOT.jar
```
Environment variables:
- `KHAYALIA_SERVER_URL` (default: `http://127.0.0.1:8780`)
- `KHAYALIA_API_TOKEN` (optional in local mode; automatically reads `~/.khayalia/local-api-token`)
- `KHAYALIA_MCP_READ_ONLY=true` (optional safety lock; also supports `KHAYALIA_MCP_ALLOW` and `KHAYALIA_MCP_DENY` CSV patterns)

