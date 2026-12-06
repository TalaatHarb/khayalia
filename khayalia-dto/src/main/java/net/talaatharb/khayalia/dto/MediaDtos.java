package net.talaatharb.khayalia.dto;

import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class MediaDtos {
    private MediaDtos() {}

    public enum ImageEditMode {
        NONE, IMG2IMG, INPAINT, INSTRUCTION
    }

    public record ImageModelInfo(
            String id,
            String displayName,
            String providerId,
            String locality, // LOCAL, EXTERNAL
            int defaultWidth,
            int defaultHeight,
            int defaultSteps,
            double defaultGuidance,
            boolean supportsNegativePrompt,
            List<ImageEditMode> supportedEditModes,
            boolean installed,
            String license,
            String notes
    ) {}

    public record ImageGenerateRequest(
            UUID projectId,
            String providerId,
            String modelId,
            @NotBlank String prompt,
            String negativePrompt,
            int width,
            int height,
            int steps,
            double guidanceScale,
            long seed,
            boolean saveAsAsset,
            String assetName,
            ProductionDtos.AssetCategory assetCategory,
            UUID storyboardPanelId
    ) {}

    public record ImageEditRequest(
            UUID projectId,
            String providerId,
            String modelId,
            @NotBlank String prompt,
            String negativePrompt,
            ImageEditMode mode,
            String inputImageBase64,
            UUID inputAssetVersionId,
            String maskImageBase64,
            double strength,
            int width,
            int height,
            int steps,
            double guidanceScale,
            long seed,
            boolean saveAsAsset,
            String assetName,
            UUID storyboardPanelId
    ) {}

    public record ImageResultDto(
            String providerId,
            String modelId,
            String mimeType,
            int width,
            int height,
            long effectiveSeed,
            long elapsedMillis,
            String imageBase64,
            UUID savedAssetId,
            UUID savedAssetVersionId,
            UUID jobId,
            String notes
    ) {}

    public enum AudioTaskType {
        TTS, VOICE_CLONE, MUSIC, SFX, STT
    }

    public record AudioModelInfo(
            String id,
            String displayName,
            String providerId,
            String locality, // LOCAL, EXTERNAL
            AudioTaskType taskType,
            List<String> voices,
            List<String> languages,
            boolean installed,
            String license,
            String notes
    ) {}

    public record TtsRequest(
            UUID projectId,
            String providerId,
            String modelId,
            @NotBlank String text,
            String voiceId,
            String language,
            double speed,
            boolean saveAsAsset,
            String assetName
    ) {}

    public record VoiceCloneRequest(
            UUID projectId,
            String providerId,
            String modelId,
            @NotBlank String text,
            String referenceAudioBase64,
            UUID referenceAssetVersionId,
            double exaggeration,
            String language,
            boolean saveAsAsset,
            String assetName
    ) {}

    public record MusicGenerateRequest(
            UUID projectId,
            String providerId,
            String modelId,
            AudioTaskType taskType, // MUSIC or SFX
            @NotBlank String prompt,
            double durationSeconds,
            long seed,
            boolean saveAsAsset,
            String assetName
    ) {}

    public record SttRequest(
            UUID projectId,
            String providerId,
            String modelId,
            String audioBase64,
            UUID assetVersionId,
            String language,
            boolean wordTimestamps
    ) {}

    public record AudioResultDto(
            String providerId,
            String modelId,
            AudioTaskType taskType,
            String mimeType,
            int sampleRate,
            double durationSeconds,
            long elapsedMillis,
            String audioBase64,
            UUID savedAssetId,
            UUID savedAssetVersionId,
            UUID jobId,
            String notes
    ) {}

    public record SttWordTiming(String word, double startSeconds, double endSeconds, double probability) {}

    public record SttResultDto(
            String providerId,
            String modelId,
            String text,
            String detectedLanguage,
            long elapsedMillis,
            List<SttWordTiming> words
    ) {}

    public record ProviderConfigDto(
            String providerId,
            String displayName,
            String category, // IMAGE, AUDIO, VIDEO, LLM, 3D
            String locality, // LOCAL, EXTERNAL
            String endpointUrl,
            String defaultModel,
            boolean apiKeyConfigured,
            boolean enabled,
            Map<String, String> settings
    ) {}

    public record SaveProviderConfigRequest(
            @NotBlank String providerId,
            String displayName,
            @NotBlank String category,
            @NotBlank String locality,
            String endpointUrl,
            String defaultModel,
            String apiKey, // write-only, never echoed back
            boolean enabled,
            Map<String, String> settings
    ) {}
}
