package net.talaatharb.khayalia.application;

import java.time.Instant;
import java.util.*;
import net.talaatharb.khayalia.dto.MediaDtos.*;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.media.audio.AudioMediaFacade;
import net.talaatharb.khayalia.media.audio.AudioOutput;
import net.talaatharb.khayalia.media.image.ImageGenerationOutput;
import net.talaatharb.khayalia.media.image.ImageMediaFacade;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository;

/**
 * Coordinates image & audio generation/editing/cloning/transcription with persistent ProductionJobs,
 * versioned Asset storage, Storyboard panel linking, and configured provider settings/API keys.
 */
public class MediaApplicationService {
    private final JdbcStudioRepository repo;
    private final StudioApplicationService studio;
    private final ImageMediaFacade imageFacade;
    private final AudioMediaFacade audioFacade;

    public MediaApplicationService(JdbcStudioRepository repo, StudioApplicationService studio,
                                   ImageMediaFacade imageFacade, AudioMediaFacade audioFacade) {
        this.repo = repo;
        this.studio = studio;
        this.imageFacade = imageFacade;
        this.audioFacade = audioFacade;
    }

    public List<ImageModelInfo> listImageModels() {
        return imageFacade.listModels();
    }

    public ImageResultDto generateImage(ImageGenerateRequest request) {
        Map<String, String> settings = resolveProviderSettings(request.providerId());
        var job = repo.insertJob(request.projectId(), request.storyboardPanelId(), "IMAGE_GENERATE",
                orDefault(request.providerId(), "local-sketch"), orDefault(request.modelId(), "default"),
                Map.of("prompt", request.prompt(), "width", request.width(), "height", request.height()));
        try {
            ImageGenerationOutput out = imageFacade.generate(request, settings);
            UUID savedAssetId = null;
            UUID savedVersionId = null;
            if (request.saveAsAsset() && request.projectId() != null) {
                String name = orDefault(request.assetName(), "Generated Image");
                AssetCategory cat = request.assetCategory() != null ? request.assetCategory() : AssetCategory.STORYBOARD;
                var asset = repo.findAssetByName(request.projectId(), name)
                        .orElseGet(() -> studio.createAsset(request.projectId(),
                                new CreateAssetRequest(cat, name, request.prompt(), List.of("generated", out.providerId()))));
                var prov = new ProvenanceDto("AI_GENERATED", out.providerId(), out.modelId(), request.prompt(),
                        request.negativePrompt(), out.effectiveSeed(),
                        Map.of("width", out.width(), "height", out.height(), "steps", request.steps(), "guidance", request.guidanceScale()),
                        List.of(), job.id(), "Generated", "owner", Instant.now());
                var ver = studio.storeAssetVersionBytes(request.projectId(), asset.id(),
                        "Gen seed " + out.effectiveSeed(), out.mimeType(),
                        name.replaceAll("[^A-Za-z0-9._-]", "_") + ".png", out.pngBytes(), prov);
                savedAssetId = asset.id();
                savedVersionId = ver.id();
                if (request.storyboardPanelId() != null) {
                    repo.updateStoryboardPanelImage(request.projectId(), request.storyboardPanelId(), savedVersionId);
                }
            }
            repo.completeJob(job.id(), savedVersionId == null ? List.of() : List.of(savedVersionId), out.notes());
            return new ImageResultDto(out.providerId(), out.modelId(), out.mimeType(), out.width(), out.height(),
                    out.effectiveSeed(), out.elapsedMillis(), Base64.getEncoder().encodeToString(out.pngBytes()),
                    savedAssetId, savedVersionId, job.id(), out.notes());
        } catch (RuntimeException e) {
            repo.failJob(job.id(), "IMAGE_GEN_FAILED", e.getMessage());
            throw e;
        }
    }

    public ImageResultDto editImage(ImageEditRequest request) {
        Map<String, String> settings = resolveProviderSettings(request.providerId());
        byte[] inputPng = null;
        if (request.inputImageBase64() != null && !request.inputImageBase64().isBlank()) {
            inputPng = Base64.getDecoder().decode(stripDataUrl(request.inputImageBase64()));
        } else if (request.inputAssetVersionId() != null) {
            inputPng = studio.readAssetVersionBytes(request.inputAssetVersionId());
        }
        byte[] maskPng = (request.maskImageBase64() != null && !request.maskImageBase64().isBlank())
                ? Base64.getDecoder().decode(stripDataUrl(request.maskImageBase64())) : null;

        var job = repo.insertJob(request.projectId(), request.storyboardPanelId(), "IMAGE_EDIT",
                orDefault(request.providerId(), "local-sketch"), orDefault(request.modelId(), "default"),
                Map.of("prompt", request.prompt(), "mode", String.valueOf(request.mode()), "strength", request.strength()));
        try {
            ImageGenerationOutput out = imageFacade.edit(request, inputPng, maskPng, settings);
            UUID savedAssetId = null;
            UUID savedVersionId = null;
            if (request.saveAsAsset() && request.projectId() != null) {
                String name = orDefault(request.assetName(), "Edited Image");
                var asset = repo.findAssetByName(request.projectId(), name)
                        .orElseGet(() -> studio.createAsset(request.projectId(),
                                new CreateAssetRequest(AssetCategory.STORYBOARD, name, request.prompt(), List.of("edited", out.providerId()))));
                var prov = new ProvenanceDto("AI_GENERATED", out.providerId(), out.modelId(), request.prompt(),
                        request.negativePrompt(), out.effectiveSeed(),
                        Map.of("mode", String.valueOf(request.mode()), "strength", request.strength()),
                        request.inputAssetVersionId() == null ? List.of() : List.of(request.inputAssetVersionId()),
                        job.id(), "Edited", "owner", Instant.now());
                var ver = studio.storeAssetVersionBytes(request.projectId(), asset.id(),
                        "Edit " + request.mode(), out.mimeType(),
                        name.replaceAll("[^A-Za-z0-9._-]", "_") + ".png", out.pngBytes(), prov);
                savedAssetId = asset.id();
                savedVersionId = ver.id();
                if (request.storyboardPanelId() != null) {
                    repo.updateStoryboardPanelImage(request.projectId(), request.storyboardPanelId(), savedVersionId);
                }
            }
            repo.completeJob(job.id(), savedVersionId == null ? List.of() : List.of(savedVersionId), out.notes());
            return new ImageResultDto(out.providerId(), out.modelId(), out.mimeType(), out.width(), out.height(),
                    out.effectiveSeed(), out.elapsedMillis(), Base64.getEncoder().encodeToString(out.pngBytes()),
                    savedAssetId, savedVersionId, job.id(), out.notes());
        } catch (RuntimeException e) {
            repo.failJob(job.id(), "IMAGE_EDIT_FAILED", e.getMessage());
            throw e;
        }
    }

    public List<AudioModelInfo> listAudioModels() {
        return audioFacade.listModels();
    }

    public AudioResultDto synthesizeSpeech(TtsRequest request) {
        Map<String, String> settings = resolveProviderSettings(request.providerId());
        var job = repo.insertJob(request.projectId(), null, "AUDIO_TTS",
                orDefault(request.providerId(), "local-audio"), orDefault(request.modelId(), "default"),
                Map.of("voiceId", orDefault(request.voiceId(), "default"), "language", orDefault(request.language(), "en")));
        try {
            AudioOutput out = audioFacade.synthesizeSpeech(request, settings);
            return finalizeAudioResult(request.projectId(), request.saveAsAsset(), request.assetName(),
                    request.text(), List.of(), job.id(), out);
        } catch (RuntimeException e) {
            repo.failJob(job.id(), "AUDIO_TTS_FAILED", e.getMessage());
            throw e;
        }
    }

    public AudioResultDto cloneVoice(VoiceCloneRequest request) {
        Map<String, String> settings = resolveProviderSettings(request.providerId());
        byte[] refBytes = null;
        if (request.referenceAudioBase64() != null && !request.referenceAudioBase64().isBlank()) {
            refBytes = Base64.getDecoder().decode(stripDataUrl(request.referenceAudioBase64()));
        } else if (request.referenceAssetVersionId() != null) {
            refBytes = studio.readAssetVersionBytes(request.referenceAssetVersionId());
        }
        var job = repo.insertJob(request.projectId(), null, "AUDIO_VOICE_CLONE",
                orDefault(request.providerId(), "local-audio"), orDefault(request.modelId(), "default"),
                Map.of("exaggeration", request.exaggeration(), "language", orDefault(request.language(), "en")));
        try {
            AudioOutput out = audioFacade.cloneVoice(request, refBytes, settings);
            List<UUID> inputs = request.referenceAssetVersionId() == null ? List.of() : List.of(request.referenceAssetVersionId());
            return finalizeAudioResult(request.projectId(), request.saveAsAsset(), request.assetName(),
                    request.text(), inputs, job.id(), out);
        } catch (RuntimeException e) {
            repo.failJob(job.id(), "AUDIO_CLONE_FAILED", e.getMessage());
            throw e;
        }
    }

    public AudioResultDto generateMusicOrSfx(MusicGenerateRequest request) {
        Map<String, String> settings = resolveProviderSettings(request.providerId());
        var job = repo.insertJob(request.projectId(), null, "AUDIO_" + (request.taskType() == null ? "MUSIC" : request.taskType()),
                orDefault(request.providerId(), "local-audio"), orDefault(request.modelId(), "default"),
                Map.of("prompt", request.prompt(), "durationSeconds", request.durationSeconds(), "seed", request.seed()));
        try {
            AudioOutput out = audioFacade.generateMusicOrSfx(request, settings);
            return finalizeAudioResult(request.projectId(), request.saveAsAsset(), request.assetName(),
                    request.prompt(), List.of(), job.id(), out);
        } catch (RuntimeException e) {
            repo.failJob(job.id(), "AUDIO_MUSIC_FAILED", e.getMessage());
            throw e;
        }
    }

    public SttResultDto transcribeAudio(SttRequest request) {
        String requestedProvider = request.providerId();
        String requestedModel = request.modelId();
        String requestedLanguage = request.language();
        Map<String, String> mergedSettings = new LinkedHashMap<>();

        // When using the shared dictation profile (or omitting providerId), resolve grouped STT settings first.
        if (requestedProvider == null || requestedProvider.isBlank() || "stt-dictation".equalsIgnoreCase(requestedProvider)) {
            var sttCfgOpt = repo.findProviderConfig("stt-dictation");
            if (sttCfgOpt.isPresent()) {
                var sttCfg = sttCfgOpt.get();
                Map<String, String> sttMap = sttCfg.dto().settings() != null ? sttCfg.dto().settings() : Map.of();
                String backendProvider = sttMap.getOrDefault("sttProvider", "local-audio");
                requestedProvider = (backendProvider == null || backendProvider.isBlank()) ? "local-audio" : backendProvider.trim();
                if (requestedModel == null || requestedModel.isBlank()) {
                    requestedModel = sttCfg.dto().defaultModel();
                }
                if (requestedLanguage == null || requestedLanguage.isBlank()) {
                    requestedLanguage = sttMap.get("language");
                }
                mergedSettings.putAll(resolveProviderSettings(requestedProvider));
                mergedSettings.putAll(sttMap);
                if (sttCfg.dto().endpointUrl() != null && !sttCfg.dto().endpointUrl().isBlank()) {
                    mergedSettings.put("endpointUrl", sttCfg.dto().endpointUrl());
                }
                if (sttCfg.apiKey() != null && !sttCfg.apiKey().isBlank()) {
                    mergedSettings.put("apiKey", sttCfg.apiKey());
                }
            } else {
                requestedProvider = "local-audio";
                mergedSettings.putAll(resolveProviderSettings(requestedProvider));
            }
        } else {
            mergedSettings.putAll(resolveProviderSettings(requestedProvider));
        }

        SttRequest effectiveRequest = new SttRequest(
                request.projectId(),
                requestedProvider,
                requestedModel,
                request.audioBase64(),
                request.assetVersionId(),
                requestedLanguage,
                request.wordTimestamps());

        byte[] audioBytes = null;
        if (effectiveRequest.audioBase64() != null && !effectiveRequest.audioBase64().isBlank()) {
            audioBytes = Base64.getDecoder().decode(stripDataUrl(effectiveRequest.audioBase64()));
        } else if (effectiveRequest.assetVersionId() != null) {
            audioBytes = studio.readAssetVersionBytes(effectiveRequest.assetVersionId());
        }
        return audioFacade.transcribe(effectiveRequest, audioBytes, mergedSettings);
    }

    private AudioResultDto finalizeAudioResult(UUID projectId, boolean saveAsAsset, String assetName, String promptOrText,
                                               List<UUID> inputVersions, UUID jobId, AudioOutput out) {
        UUID savedAssetId = null;
        UUID savedVersionId = null;
        if (saveAsAsset && projectId != null) {
            String name = orDefault(assetName, out.taskType().name() + " Clip");
            var asset = repo.findAssetByName(projectId, name)
                    .orElseGet(() -> studio.createAsset(projectId,
                            new CreateAssetRequest(AssetCategory.AUDIO, name, promptOrText,
                                    List.of("audio", out.taskType().name().toLowerCase(Locale.ROOT)))));
            var prov = new ProvenanceDto("AI_GENERATED", out.providerId(), out.modelId(), promptOrText, "", null,
                    Map.of("sampleRate", out.sampleRate(), "durationSeconds", out.durationSeconds(), "taskType", out.taskType().name()),
                    inputVersions, jobId, "Generated", "owner", Instant.now());
            var ver = studio.storeAssetVersionBytes(projectId, asset.id(), out.taskType().name(), out.mimeType(),
                    name.replaceAll("[^A-Za-z0-9._-]", "_") + ".wav", out.wavBytes(), prov);
            savedAssetId = asset.id();
            savedVersionId = ver.id();
        }
        repo.completeJob(jobId, savedVersionId == null ? List.of() : List.of(savedVersionId), out.notes());
        return new AudioResultDto(out.providerId(), out.modelId(), out.taskType(), out.mimeType(),
                out.sampleRate(), out.durationSeconds(), out.elapsedMillis(),
                Base64.getEncoder().encodeToString(out.wavBytes()), savedAssetId, savedVersionId, jobId, out.notes());
    }

    private Map<String, String> resolveProviderSettings(String providerId) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (providerId != null && !providerId.isBlank()) {
            repo.findProviderConfig(providerId).ifPresent(cfg -> {
                if (cfg.dto().settings() != null) merged.putAll(cfg.dto().settings());
                if (cfg.dto().endpointUrl() != null && !cfg.dto().endpointUrl().isBlank()) {
                    merged.put("endpointUrl", cfg.dto().endpointUrl());
                }
                if (cfg.dto().defaultModel() != null && !cfg.dto().defaultModel().isBlank()) {
                    merged.put("defaultModel", cfg.dto().defaultModel());
                }
                if (cfg.apiKey() != null && !cfg.apiKey().isBlank()) {
                    merged.put("apiKey", cfg.apiKey());
                }
            });
        }
        return merged;
    }

    private static String stripDataUrl(String s) {
        int comma = s.indexOf(',');
        return (s.startsWith("data:") && comma >= 0) ? s.substring(comma + 1) : s;
    }

    private static String orDefault(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s;
    }
}
