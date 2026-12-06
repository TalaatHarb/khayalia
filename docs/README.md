# Khayalia Studio Documentation

**Khayalia Studio** is an open-source, **local-first, AI-assisted creative production studio** for developing stories and bringing them to life through film, animation, and graphic storytelling.

It combines a strict client-server Java 21+ / Spring Boot backend, an 8-stage JavaFX desktop workspace, immutable versioned media assets with full provenance, local-first image/audio/LLM execution (with optional BYOK cloud APIs), and first-class Model Context Protocol (MCP) support in both directions—an MCP server exposing Khayalia to AI agents and an AI-free MCP Hub for calling external tools directly.

---

## Documentation Index

| Document | Audience | Contents |
|---|---|---|
| [**Architecture**](architecture.md) | Developers & contributors | 12-module Maven reactor, client-boundary enforcement, persistence & unified `data-dir`, domain invariants & shot state machine, MCP & AI architecture, security & packaging |
| [**Features & User Guide**](features.md) | Creators & studio users | Practical walkthrough of all 8 vertical desktop stages—from Story & Bible through Timeline Export, Direct MCP Hub, and AI Co-Director |
| [**Local Models & Providers**](local-models.md) | Creators & operators | Zero-lock-in setup for local `sd-cli` diffusion weights, in-process ONNX audio & Whistle/Whisper STT, Ollama LLMs, external BYOK APIs, and FFmpeg |
| [**Roadmap**](roadmap.md) | Contributors & users | Delivery status from the completed v0.1 vertical slice through v0.2 workflow depth, v0.3 3D/Blender/AI video, and v0.4 collaboration & multi-format publishing |

---

## Quick Start

### Prerequisites

- **Java 21+** (CI verifies Java 21 and Java 25)
- **Apache Maven 3.9+**
- **Optional local tools**:
  - `ffmpeg` on `PATH` for MP4 / WAV timeline export
  - `sd-cli` + GGUF/safetensors weights for local Stable Diffusion / FLUX generation
  - [Ollama](https://ollama.com) (`http://127.0.0.1:11434`) for local LLM assistance
  - ONNX weights under `~/.stt-tts/models` or `~/.khayalia/models/audio` for local neural TTS/music/STT

> **Zero-download out-of-the-box experience**: Even without external binaries, cloud keys, or model downloads, Khayalia ships with a built-in deterministic storyboard sketch renderer (`local-sketch`), pure-Java PCM speech/music/SFX/VAD audio engine (`local-audio`), and a seeded sample short film (*The Golden Lantern*) so you can run the full production loop immediately.

### 1. Build, Test & Install Locally

Always run `mvn install` (not just `package`) after changing shared modules so `khayalia-desktop` resolves fresh local snapshots:

```powershell
mvn clean install -Pbundle-local-server
```

The `-Pbundle-local-server` profile embeds `khayalia-server.jar` inside `khayalia-desktop` under `/local-server/` so the desktop jar can auto-manage its local server standalone.

### 2. Run Khayalia Desktop

Launch via Maven:

```powershell
mvn -pl khayalia-desktop javafx:run
```

Or launch the packaged executable jar directly:

```powershell
java -jar khayalia-desktop\target\khayalia-desktop-0.1.0-SNAPSHOT.jar
```

On startup, `LocalServer`:
1. Checks whether a server is already healthy at `http://127.0.0.1:8780/actuator/health`.
2. Auto-provisions a 64-character hex bearer token at `~/.khayalia/local-api-token` if needed.
3. Spawns `khayalia-server` bound strictly to `127.0.0.1:8780` with H2 database and media storage unified under `~/.khayalia` (overridable via `KHAYALIA_DATA_DIR`).
4. Shuts the managed server down cleanly when the desktop window closes.

To connect the desktop client to a remote HTTPS server instead:

```powershell
java -Dkhayalia.server-url=https://studio.example.com `
     -Dkhayalia.api-token=<32+ char token> `
     -jar khayalia-desktop\target\khayalia-desktop-0.1.0-SNAPSHOT.jar
```

### 3. Run Standalone / Headless Server

**Local H2 (default):**

```powershell
$env:KHAYALIA_API_TOKEN = "your-at-least-32-character-secret-token-here"
java -jar khayalia-server\target\khayalia-server-0.1.0-SNAPSHOT.jar
```

Interactive OpenAPI / Swagger UI is exposed at `http://127.0.0.1:8780/swagger-ui.html`.

**PostgreSQL profile:**

```powershell
$env:SPRING_PROFILES_ACTIVE = "postgres"
$env:KHAYALIA_DB_URL = "jdbc:postgresql://localhost:5432/khayalia"
$env:KHAYALIA_DB_USER = "khayalia"
$env:KHAYALIA_DB_PASSWORD = "secret"
$env:KHAYALIA_API_TOKEN = "your-at-least-32-character-secret-token-here"
java -jar khayalia-server\target\khayalia-server-0.1.0-SNAPSHOT.jar
```

**Docker:**

```bash
docker run -p 8780:8780 \
  -e KHAYALIA_API_TOKEN="<32+ char secret token>" \
  -v khayalia-data:/data \
  ghcr.io/<owner>/khayalia-server:<version>
```

### 4. Connect an AI Agent to Khayalia's MCP Server

`khayalia-mcp` is a stdio JSON-RPC MCP server exposing 33 studio tools over `StudioClient` (`/api/v1/**`). Register it in any MCP-compatible client (GitHub Copilot CLI, Claude Desktop, Codex, Cursor, etc.):

```json
{
  "mcpServers": {
    "khayalia-studio": {
      "command": "java",
      "args": ["-jar", "D:\\workspace\\khayalia\\khayalia-mcp\\target\\khayalia-mcp-0.1.0-SNAPSHOT.jar"],
      "env": {
        "KHAYALIA_SERVER_URL": "http://127.0.0.1:8780",
        "KHAYALIA_MCP_READ_ONLY": "false"
      }
    }
  }
}
```

- When pointing at a loopback URL (`127.0.0.1`, `localhost`, `::1`), `khayalia-mcp` automatically reads `~/.khayalia/local-api-token` if `KHAYALIA_API_TOKEN` is omitted.
- Use `KHAYALIA_MCP_READ_ONLY=true`, `KHAYALIA_MCP_ALLOW`, and `KHAYALIA_MCP_DENY` (CSV patterns with `*` prefix wildcards) to restrict which tools an agent can invoke.

---

## Contributing

See [`AGENTS.md`](../AGENTS.md) for architecture boundaries, build commands, UI/UX contrast rules, and engineering conventions.
