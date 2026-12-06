package net.talaatharb.khayalia.media.audio;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import net.talaatharb.khayalia.dto.MediaDtos.AudioModelInfo;
import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;
import net.talaatharb.khayalia.dto.MediaDtos.MusicGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.TtsRequest;
import net.talaatharb.khayalia.dto.MediaDtos.VoiceCloneRequest;

/**
 * Unified facade aggregating all {@link AudioProvider} implementations, listing available models, and routing
 * TTS, voice cloning, music/SFX generation, and speech-to-text requests to the appropriate provider.
 */
public class AudioMediaFacade {

    private final Map<String, AudioProvider> providersById;

    public AudioMediaFacade() {
        this(List.of(new LocalAudioCatalogProvider(), new ExternalHttpAudioProvider()));
    }

    public AudioMediaFacade(List<AudioProvider> providers) {
        Objects.requireNonNull(providers, "providers");
        if (providers.isEmpty()) {
            throw new IllegalArgumentException("At least one AudioProvider must be registered");
        }
        Map<String, AudioProvider> map = new LinkedHashMap<>();
        for (AudioProvider provider : providers) {
            Objects.requireNonNull(provider, "provider");
            map.put(provider.providerId(), provider);
        }
        this.providersById = Collections.unmodifiableMap(map);
    }

    public List<AudioProvider> listProviders() {
        return List.copyOf(providersById.values());
    }

    public Optional<AudioProvider> findProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(providersById.get(providerId.trim()));
    }

    public List<AudioModelInfo> listModels() {
        List<AudioModelInfo> all = new ArrayList<>();
        for (AudioProvider provider : providersById.values()) {
            all.addAll(provider.listModels());
        }
        return Collections.unmodifiableList(all);
    }

    public List<AudioModelInfo> listModels(AudioTaskType taskType) {
        if (taskType == null) {
            return listModels();
        }
        return listModels().stream()
                .filter(m -> m.taskType() == taskType)
                .toList();
    }

    public List<AudioModelInfo> listModelsByProvider(String providerId) {
        AudioProvider provider = providersById.get(providerId);
        if (provider == null) {
            return List.of();
        }
        return provider.listModels();
    }

    public AudioOutput synthesizeSpeech(TtsRequest request) {
        return synthesizeSpeech(request, Map.of());
    }

    public AudioOutput synthesizeSpeech(TtsRequest request, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        AudioProvider provider = resolveProvider(request.providerId(), request.modelId());
        return provider.synthesizeSpeech(request, safeSettings(providerSettings));
    }

    public AudioOutput cloneVoice(VoiceCloneRequest request, byte[] referenceWavBytes) {
        return cloneVoice(request, referenceWavBytes, Map.of());
    }

    public AudioOutput cloneVoice(VoiceCloneRequest request, byte[] referenceWavBytes, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        byte[] effectiveRef = resolveBytes(referenceWavBytes, request.referenceAudioBase64());
        AudioProvider provider = resolveProvider(request.providerId(), request.modelId());
        return provider.cloneVoice(request, effectiveRef, safeSettings(providerSettings));
    }

    public AudioOutput generateMusicOrSfx(MusicGenerateRequest request) {
        return generateMusicOrSfx(request, Map.of());
    }

    public AudioOutput generateMusicOrSfx(MusicGenerateRequest request, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        AudioProvider provider = resolveProvider(request.providerId(), request.modelId());
        return provider.generateMusicOrSfx(request, safeSettings(providerSettings));
    }

    public SttResultDto transcribe(SttRequest request, byte[] audioBytes) {
        return transcribe(request, audioBytes, Map.of());
    }

    public SttResultDto transcribe(SttRequest request, byte[] audioBytes, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "request");
        byte[] effectiveAudio = resolveBytes(audioBytes, request.audioBase64());
        AudioProvider provider = resolveProvider(request.providerId(), request.modelId());
        return provider.transcribe(request, effectiveAudio, safeSettings(providerSettings));
    }

    private AudioProvider resolveProvider(String providerId, String modelId) {
        if (providerId != null && !providerId.isBlank()) {
            AudioProvider explicit = providersById.get(providerId.trim());
            if (explicit == null) {
                throw new IllegalArgumentException("Unknown audio provider: " + providerId);
            }
            return explicit;
        }
        if (modelId != null && !modelId.isBlank()) {
            String trimmedModel = modelId.trim();
            for (AudioProvider provider : providersById.values()) {
                boolean matches = provider.listModels().stream()
                        .anyMatch(m -> m.id().equals(trimmedModel));
                if (matches) {
                    return provider;
                }
            }
        }
        AudioProvider local = providersById.get(LocalAudioCatalogProvider.PROVIDER_ID);
        if (local != null) {
            return local;
        }
        return providersById.values().stream()
                .filter(p -> "LOCAL".equalsIgnoreCase(p.locality()))
                .findFirst()
                .orElseGet(() -> providersById.values().iterator().next());
    }

    private static byte[] resolveBytes(byte[] directBytes, String fallbackBase64) {
        if (directBytes != null && directBytes.length > 0) {
            return directBytes;
        }
        if (fallbackBase64 != null && !fallbackBase64.isBlank()) {
            String trimmed = fallbackBase64.trim();
            int comma = trimmed.indexOf(',');
            if (trimmed.startsWith("data:") && comma > 0) {
                trimmed = trimmed.substring(comma + 1).trim();
            }
            return Base64.getDecoder().decode(trimmed);
        }
        return directBytes;
    }

    private static Map<String, String> safeSettings(Map<String, String> settings) {
        return settings == null ? Map.of() : settings;
    }
}
