# Local Models & Provider Setup

Khayalia Studio is designed for **zero vendor lock-in**. Every creative stage runs locally out of the box using built-in fallbacks, scales up automatically when you install local model weights (`sd-cli`, ONNX audio, Whistle/Whisper STT, Ollama), and optionally connects to external BYOK HTTP APIs when desired.

---

## 1. Local Image Generation (`local-sdcpp` & `local-sketch`)

### Built-in Zero-Download Fallback (`local-sketch`)

No setup required. `LocalStoryboardSketchProvider` provides two deterministic Java2D models—`storyboard-cinematic` (`768×448`) and `concept-noir` (`512×512`)—supporting Text-to-Image plus `IMG2IMG`, `INPAINT`, and `INSTRUCTION` edit workflows offline.

### Local Diffusion via `stable-diffusion.cpp` (`local-sdcpp`)

`LocalSdCppImageProvider` invokes the `sd-cli` executable (`sd-cli.exe` on Windows, `sd-cli` on Linux/macOS) and shares the exact Hugging Face cache layout used by `image-gen`.

#### Where Khayalia Looks for `sd-cli` and Weights

1. **Provider settings** configured in **AI & Settings → Model & API Providers** (`providerId = local-sdcpp`):
   - `sdCliPath`: Explicit path to `sd-cli` / `sd-cli.exe` (otherwise discovered on `PATH` or inside the models directory).
   - `modelsDir`: Custom root directory for cached model weights.
   - `timeoutSeconds`: Max render time per image (default `600`).
2. **Default model search roots** (checked automatically in order):
   - `~/.khayalia/models/image`
   - `~/.image-gen/models`

Weights follow the Hugging Face cache layout under `<modelsDir>/hf/<owner>--<repo>/<file>`.

#### Supported Local Image Model Catalog

| Model ID | Display Name | Default Size / Steps | Edit Modes | Approx. Size | License |
|---|---|---|---|---|---|
| `sdxs-512` | SDXS-512 DreamShaper (1 step) | 512×512, 1 step | — | ~0.9 GB | OpenRAIL++ |
| `sd15-lcm` | Stable Diffusion 1.5 + LCM-LoRA | 512×512, 4 steps | `IMG2IMG`, `INPAINT` | ~1.8 GB | CreativeML OpenRAIL-M |
| `sd15` | Stable Diffusion 1.5 (Q8_0) | 512×512, 20 steps (CFG 7.0, neg prompt) | `IMG2IMG`, `INPAINT` | ~1.7 GB | CreativeML OpenRAIL-M |
| `sd-turbo` | SD-Turbo (1–4 steps) | 512×512, 2 steps | — | ~1.9 GB | Stability AI Community |
| `flux2-klein-4b` | FLUX.2 [klein] 4B (Q4_0) | 512×512, 4 steps | `INSTRUCTION` | ~4.9 GB | Apache-2.0 |
| `flux1-schnell` | FLUX.1 [schnell] (Q3_K) | 512×512, 4 steps | — | ~8.1 GB | Apache-2.0 |
| `z-image-turbo` | Z-Image-Turbo (Q3_K) | 512×512, 8 steps | — | ~5.6 GB | Apache-2.0 |

> **Tip**: Start with `sdxs-512` for rapid CPU storyboard iteration, `sd15-lcm` for fast `IMG2IMG`/`INPAINT` edits, or `flux2-klein-4b` for natural-language `INSTRUCTION` editing.

---

## 2. Local Audio, Music & Speech-to-Text (`local-audio`)

### Model Search Directories

`LocalAudioCatalogProvider` scans two cache roots automatically (overridable via JVM system properties `-Dstttts.models=...` and `-Dkhayalia.audio.models=...`):

- `~/.stt-tts/models` (compatible with existing `stt-tts` installations)
- `~/.khayalia/models/audio`

### In-Process ONNX Neural Models

`khayalia-media-audio` integrates **ONNX Runtime** (`com.microsoft.onnxruntime:onnxruntime`) so key local neural models can execute directly inside the server JVM without Python or external daemons when their weights are present:

| Model ID | Task | Expected Cache File(s) | Notes |
|---|---|---|---|
| `kokoro-82m` | TTS | `kokoro-82m/model_quantized.onnx` | 82M English int8 ONNX (~100 MB), 27 stock voices (`af_heart`, `am_adam`, `bf_emma`, …) |
| `supertonic-3` | TTS | `supertonic-3/onnx/vocoder.onnx` | ~99M 31-language ONNX TTS (~400 MB), 10 voices (`F1`–`F5`, `M1`–`M5`) |
| `musicgen-small` | Music | `musicgen-small/onnx/encodec_decode.onnx` | Text-to-music ONNX (~660 MB, 32 kHz, CC-BY-NC-4.0) |

Additional catalog entries detected from the same model roots (usable via installed weights or the optional `stt-tts` MCP bridge):

- **TTS**: `pocket-tts` (`pocket-tts/**/mimi_decoder_int8.onnx`), `piper-en` (`piper/*.onnx`), `tiny-voca-ar` (`tiny-voca-arabic/*.onnx`)
- **Voice Cloning**: `pocket-clone` (`pocket-tts/**/mimi_encoder.onnx`), `chatterbox-clone` (`chatterbox/*.onnx`)
- **Music & SFX**: `stable-audio-music` (`stable-audio-3/music-dit.onnx`), `stable-audio-sfx` (`stable-audio-3/sfx-dit.onnx`)

### Local Speech-to-Text & Dictation (`whistle-stt` & `whisper-cpp`)

Khayalia provides microphone **Dictate** buttons in **Story & Bible** and **Scenes & Shots**, plus full transcription in **Audio Studio → Speech-to-Text**.

1. **Cactus `whistle-stt` (Recommended lightweight local STT, ~16.9 MB)**:
   - Supports 7 languages (`en`, `de`, `fr`, `es`, `it`, `nl`, `pl`) + `auto`.
   - Place the Whistle engine binary and `whistle.cact` under `~/.stt-tts/models/whistle/` or `~/.khayalia/models/audio/whistle/` (or set `whistleEnginePath` / `whistleModelPath` in provider settings).
   - When Dictation is set to **`auto`** (the default in `stt-dictation`), Khayalia automatically prefers an installed local `whistle-stt` binary before falling back.
2. **Local `whisper.cpp` (`whisper-cpp`)**:
   - Install `whisper-cli` / `whisper-cli.exe` and a GGML/GGUF Whisper model (e.g., `ggml-base.en.bin` under `~/.khayalia/models/audio/whisper/` or `~/.stt-tts/models/whisper/`).
   - Optionally specify `whisperCliPath` and `whisperModelPath` in **AI & Settings → Model & API Providers** under `stt-dictation` or `local-audio`.
3. **Optional `stt-tts` Local MCP HTTP Bridge**:
   - If you already run a local `stt-tts` MCP server, set `sttTtsMcpUrl` (and optional `mcpToken`) in `local-audio` or `stt-dictation` settings to delegate TTS, music/SFX, and STT over HTTP.

### Built-in Zero-Download Audio Fallbacks

When weights or binaries are not yet downloaded, every audio workflow still produces valid 16-bit PCM WAV files:

| Model ID | Task | Behavior |
|---|---|---|
| `local-synth-tts` | TTS | Uses Windows `System.Speech` SAPI (when enabled on Windows) or pure-Java 24 kHz formant-prosody synthesis |
| `local-synth-clone` | Voice Clone | Extracts fundamental pitch (F0), spectral brightness, and RMS envelope from a ≥1.0 s reference WAV and synthesizes matched speech |
| `local-synth-music` | Music | Seeded 24 kHz ambient chord-progression generator |
| `local-synth-sfx` | SFX | Seeded 24 kHz procedural sound-effect generator (whoosh, impact, chime, drone) |
| `local-energy-stt` | STT | Energy/VAD speech-segment detector producing timed segment markers |

---

## 3. Local LLMs via Ollama

`AiAssistantService` supports any OpenAI-compatible chat completions endpoint and **auto-discovers a local Ollama server** at `http://127.0.0.1:11434`.

### Setup Steps

1. Install [Ollama](https://ollama.com) and start the local daemon (listens on `http://127.0.0.1:11434` by default).
2. Pull a fast chat model—for example:
   ```powershell
   ollama pull qwen2.5:3b
   ```
   *(Any local Ollama chat model works, such as `llama3.2`, `mistral`, `gemma3`, or `qwen2.5:7b`.)*
3. Open **AI & Settings → AI Co-Director & Proposals** in Khayalia Desktop:
   - If no explicit cloud LLM provider is configured, Khayalia queries Ollama's local model list and auto-selects an available chat model.
   - To pin a specific model or custom local server (e.g., `vLLM`, `llama-server`, `LM Studio`), add an `LLM` provider in **AI & Settings → Model & API Providers** with:
     - **Endpoint URL**: `http://127.0.0.1:11434/v1` (or your OpenAI-compatible base URL)
     - **Default Model**: e.g. `qwen2.5:3b`
     - **API Key**: optional for local servers

If no local or cloud LLM is reachable, `AiAssistantService` degrades cleanly to `local-studio-copilot` so proposal staging still works offline.

---

## 4. External BYOK Cloud APIs

All external API keys are saved server-side in `provider_configs`, never returned in plaintext to clients, and automatically redacted from asset provenance metadata. Configure them in **AI & Settings → Model & API Providers**:

| Provider ID | Category | Supported Endpoints / Models | Required Settings |
|---|---|---|---|
| `external-http-image` | `IMAGE` | OpenAI `/v1/images/generations` & `/v1/images/edits` (`gpt-image-1`, `dall-e-3`) or compatible gateways | `endpointUrl` (default `https://api.openai.com`), `apiKey`, optional `timeoutSeconds` |
| `external-http-audio` | `AUDIO` | OpenAI `/v1/audio/speech` (`gpt-4o-mini-tts`, `tts-1`, `tts-1-hd`), `/v1/audio/transcriptions` (`whisper-1`, `gpt-4o-mini-transcribe`); ElevenLabs `/v1/text-to-speech/{voice}`, `/v1/sound-generation`, `eleven_multilingual_v2`; custom `voiceCloneEndpointUrl` / music endpoints | `endpointUrl`, `apiKey`, optional `ttsEndpointUrl` / `ttsPath` / `responseFormat` |
| Custom LLM provider | `LLM` | Any OpenAI-compatible `/v1/chat/completions` API (OpenAI, Anthropic gateways, OpenRouter, Azure OpenAI, vLLM) | `endpointUrl`, `defaultModel`, `apiKey` |
| `stt-dictation` | `STT` | Selects the active dictation backend for **Story & Bible** and **Scenes & Shots** (`auto`, `whistle-stt`, `whisper-cpp`, `stt-tts` MCP bridge, or `external-http-audio` / `whisper-1`) | `defaultModel`, `settings.sttProvider`, `settings.language`, `settings.replaceSelection` |

---

## 5. FFmpeg Setup (MP4 & WAV Timeline Export)

Khayalia uses `ffmpeg` on `PATH` for `ANIMATIC_MP4`, `MP4_FFMPEG`, and `WAV_MIX` exports (H.264 `libx264` + AAC audio). If `ffmpeg` is absent, exports safely fall back to `OTIO_JSON`.

- **Windows (winget)**:
  ```powershell
  winget install Gyan.FFmpeg
  ```
- **macOS (Homebrew)**:
  ```bash
  brew install ffmpeg
  ```
- **Ubuntu / Debian**:
  ```bash
  sudo apt-get update && sudo apt-get install -y ffmpeg
  ```

Verify availability with `ffmpeg -version` and confirm **FFmpeg available: true** under **AI & Settings → Server Capabilities & Agent MCP**.
