# Khayalia Studio Features & User Guide

Khayalia Desktop organizes creative production into **8 vertical stages** along the left navigation rail (with upright labels and icons underneath) plus a persistent top project bar for switching projects, creating new projects, seeding the sample short film (*The Golden Lantern*), refreshing state, and exporting portable `.zip` archives.

Every network request, media render, and audio capture runs off the JavaFX UI thread so the workspace stays responsive.

---

## Stage 1: Story & Bible

Define the canonical world of your production and write versioned screenplays.

- **Story Bible (left pane)**:
  - Manage structured entries across five categories: `CHARACTER`, `LOCATION`, `PROP`, `WORLD_RULE`, and `STYLE_NOTE`.
  - Filter entries by category, tag them, attach free-form `key=value` attributes (e.g., `costume=midnight-navy cloak`, `voice=warm alto`), and link primary visual/audio asset versions.
  - Built-in **Dictate** button + live audio level meter on the *Details* editor for hands-free voice-to-text capture.
- **Screenplay Editor — Fountain Format (right pane)**:
  - Monospace Fountain screenplay editor with revision history dropdown and status badges (`DRAFT`, `APPROVED`).
  - Every save creates an immutable numbered revision (`rev 1`, `rev 2`, …) with a change summary and optional **Approve Revision** checkbox.
  - **Export `.fountain`**: Saves standard Fountain text to disk.
  - **Auto-Parse Scenes to Production**: Parses Fountain scene headings (`INT.` / `EXT.`) directly into structured Scenes in Stage 2.
  - Built-in **Dictate** button + level meter on the screenplay canvas.

---

## Stage 2: Scenes & Shots

Break your story into producible scenes and detailed shot briefs with strict lifecycle tracking.

- **Scenes (left column)**:
  - View, create, or delete numbered scenes with Fountain heading, location, time of day (`DAY`, `NIGHT`, `DUSK`, …), character list, and synopsis (with microphone **Dictate** support).
- **Shots (center column)**:
  - Filter shots by the selected scene or toggle **Show all scenes**.
  - Create shots with canonical codes (e.g., `SC01-SH01`), titles, and target durations.
- **Shot Brief & Lifecycle (right column)**:
  - **Lifecycle transitions**: Advance shots through the enforced state machine (`DRAFT` → `BRIEF_READY` → `WAITING_FOR_ASSETS` / `READY_TO_PRODUCE` → `PRODUCING` → `CANDIDATE_REVIEW` → `APPROVED` → `READY_FOR_ASSEMBLY`) with a recorded rationale.
  - **Structured Shot Brief**: Capture framing, camera angle, camera movement, duration, aspect ratio, narrative purpose, visual requirements, and continuity notes—with **Dictate** controls on all three paragraph fields.
  - **Create Storyboard Panel**: One-click handoff that turns the active shot brief into a linked panel in Stage 3.

---

## Stage 3: Storyboards & Art

Plan visual framing panel-by-panel and generate or edit concept art locally or via cloud APIs.

- **Storyboard Panels (left column)**:
  - Browse, create, and reorder storyboard panels linked to scenes, shots, and image asset versions. Selecting a panel pre-fills the prompt and loads its preview inline (degrading gracefully if an older file is missing on disk).
- **Image Studio (center column)**:
  - **Providers & Models**:
    - `local-sketch` (always available, zero downloads): `storyboard-cinematic` and `concept-noir` Java2D concept renderers supporting both generation and editing.
    - `local-sdcpp` (`stable-diffusion.cpp` `sd-cli`): `sdxs-512`, `sd15-lcm`, `sd15`, `sd-turbo`, `flux2-klein-4b`, `flux1-schnell`, and `z-image-turbo`.
    - `external-http-image`: OpenAI-compatible `/v1/images/generations` and `/v1/images/edits` (`gpt-image-1`, `dall-e-3`, or custom endpoints).
  - **Generate (Text-to-Image)**: Configure prompt, negative prompt, width/height, steps, guidance scale, seed (`-1` for random), asset category, and asset name.
  - **Edit (`IMG2IMG` / `INPAINT` / `INSTRUCTION`)**:
    - Pick an input PNG from disk or click **Use Current Preview as Input**.
    - Adjust edit strength (`0.05`–`1.0`) and optionally load an inpaint mask PNG.
  - Optionally save outputs directly as versioned project assets and attach them to the selected storyboard panel.
- **Preview & Metadata (right column)**:
  - High-resolution image preview, effective seed/dimensions/latency metadata, and **Save PNG to Disk**.

---

## Stage 4: Audio Studio

Produce voiceover, character dialogue, cloned voices, music cues, sound effects, and speech transcripts—with a persistent bottom WAV player (**Play**, **Stop**, **Save WAV to Disk**).

- **Text-to-Speech (TTS)**:
  - Local models: in-process ONNX `kokoro-82m` (27 voices), `supertonic-3` (31 languages), plus `pocket-tts`, `piper-en`, `tiny-voca-ar`, optional `stt-tts` MCP bridge, Windows `System.Speech` SAPI toggle, and always-available pure-Java formant speech synthesis (`local-synth-tts`).
  - External APIs: OpenAI `gpt-4o-mini-tts`, `tts-1`, `tts-1-hd`, or ElevenLabs-compatible endpoints.
  - Controls for voice ID, language, speed (`0.50x`–`2.00x`), and direct saving as a project audio asset.
- **Voice Cloning**:
  - Zero-shot voice cloning from a reference WAV (minimum 1.0 s) picked from existing project audio assets or disk.
  - Supports local `pocket-clone`, `chatterbox-clone`, built-in spectral/pitch-matched `local-synth-clone`, and external ElevenLabs/custom voice-clone endpoints with exaggeration control.
- **Music & SFX**:
  - Generate `MUSIC` or `SFX` cues (1–30 s, seeded) via local ONNX `musicgen-small`, `stable-audio-music` / `stable-audio-sfx`, built-in procedural 24 kHz synths (`local-synth-music`, `local-synth-sfx`), or external HTTP music/SFX APIs.
- **Speech-to-Text (STT)**:
  - Transcribe a project audio asset, a WAV file from disk, the last generated WAV, or live microphone recordings (16 kHz mono WAV via `DesktopAudioRecorder`).
  - Supports local Cactus `whistle-stt`, `whisper-cpp`, built-in energy/VAD segmentation (`local-energy-stt`), `stt-tts` MCP bridge, and external OpenAI `whisper-1` / `gpt-4o-mini-transcribe` with word/segment timing output.

---

## Stage 5: Assets & QC

Manage immutable media versions, inspect provenance, assemble shot takes, run automated Technical QC, and issue explicit human approvals.

- **Assets & Provenance sub-tab**:
  - Browse project assets filtered by category (`CHARACTER`, `LOCATION`, `PROP`, `AUDIO`, `VIDEO`, `STORYBOARD`, `MODEL_3D`, `GENERAL`).
  - Create new assets and import local files as immutable numbered versions (`v1`, `v2`, …) with SHA-256 checksums and byte sizes.
  - Inspect full provenance JSON (provider, model, prompt, seed, license, author, timestamp — with secrets automatically redacted).
  - Preview image versions inline, play WAV audio versions directly, and click **Approve Version** or **Reject Version**.
- **Takes, Technical QC & Approvals sub-tab**:
  - Create numbered takes per shot linked to an asset version and production method (`IMAGE_GEN`, `VIDEO_GEN`, `BLENDER`, `HYBRID`, etc.).
  - **Run Technical QC**: Verifies duration `> 0`, provenance completeness, media file readability on disk, and SHA-256 integrity against the stored digest.
  - Issue human review decisions (**Approve**, **Needs Revision**, **Reject**) with comments; approving a take promotes its shot to `READY_FOR_ASSEMBLY`.

---

## Stage 6: Timeline & Export

Assemble approved shots, audio tracks, and subtitles onto a visual multi-track timeline and render deliverables.

- **Visual Multi-Track Timeline Canvas**:
  - Interactive color-coded track canvas (`V1` video/frames, `A1`/`A2` audio/music, `S1` subtitles) where clicking any block selects it in the clip table.
- **Clip Editor & Auto-Assembly**:
  - Add, remove, or edit clips with track, media type, linked shot, linked asset version, start time, duration, and subtitle/transition notes.
  - **Auto-Assemble from Approved Takes & Audio**: Automatically lays out approved takes and project audio assets onto the timeline in shot order.
  - Configure project FPS, output width, and output height.
- **Export Formats**:
  - `OTIO_JSON` — OpenTimelineIO-compatible JSON manifest (`Timeline.1` schema) for handoff to external NLEs (DaVinci Resolve, Premiere, Blender VSE, Kdenlive).
  - `ANIMATIC_MP4` / `MP4_FFMPEG` — H.264 (`libx264`, `yuv420p`) MP4 rendered via FFmpeg with letterbox padding in Midnight Navy (`#07152F`) and AAC audio muxing (falls back cleanly to `OTIO_JSON` if `ffmpeg` is not installed).
  - `WAV_MIX` — Audio track mix export.
  - **Export Portable ZIP**: Packages `manifest.json` plus all referenced project asset files into `khayalia-project-<uuid>.zip` with SHA-256 verification.

---

## Stage 7: MCP Hub

Connect external MCP servers and **run their tools directly—no AI model required**.

- **Configured MCP Servers (left column)**:
  - Register external servers using `STDIO` (command, args, environment variables), `STREAMABLE_HTTP`, or `SSE` (endpoint URL, headers, optional write-only bearer token).
  - Includes a **Preset: Khayalia Built-in MCP** button to test against Khayalia's own MCP bridge.
  - Click **Test & Discover Tools** to initialize the MCP session and query available tools.
- **Discovered Tools & Schema (center column)**:
  - Filter tools by name or description and inspect each tool's read-only input JSON Schema.
- **Direct Tool Runner & Output (right column)**:
  - Auto-generates structured JavaFX input controls from the tool's JSON Schema, with a **Raw JSON Arguments** toggle and two-way form/JSON sync.
  - Click **Run Tool Directly (No AI)** to execute the tool, view text responses or inline returned images, and optionally **Save binary output (image/audio) to active project as asset** with full `MCP_TOOL` provenance.

---

## Stage 8: AI & Settings

Central hub for AI assistance, model/provider configuration, dictation STT settings, and server/MCP diagnostics.

- **AI Co-Director & Proposals sub-tab**:
  - Chat with a local Ollama LLM (auto-discovered at `http://127.0.0.1:11434`), any configured OpenAI-compatible LLM endpoint, or the built-in offline studio copilot.
  - Grounded automatically in the active project's context (Story Bible count, scenes, shots, assets, takes, timeline duration).
  - Check **Stage Draft Proposal** to create reviewable `PENDING` proposals (`STORY_BIBLE_ENTRY`, `SCREENPLAY_REVISION`, `SHOT_BREAKDOWN`, `STORYBOARD_PROMPT`, `CONTINUITY_NOTE`, `TIMELINE_SUGGESTION`) that you explicitly **Accept** or **Reject**.
- **Model & API Providers sub-tab**:
  - Configure local paths and BYOK credentials for `LLM`, `IMAGE`, `AUDIO`, and `STT` providers—including the unified **Dictation / Speech-to-Text** profile (`providerId = stt-dictation`, defaulting to `auto` which prefers installed local `whistle-stt`, with options for `whisper-cpp`, `stt-tts` MCP bridge, or OpenAI Whisper).
  - API keys are stored server-side and never echoed back in plaintext.
- **Server Capabilities & Agent MCP sub-tab**:
  - Displays live `/api/v1/capabilities` status (deployment mode, FFmpeg/sd-cli/model availability, API version) and ready-to-copy stdio configuration snippets for connecting external AI agents to `khayalia-mcp`.
