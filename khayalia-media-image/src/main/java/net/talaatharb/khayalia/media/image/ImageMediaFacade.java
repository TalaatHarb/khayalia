package net.talaatharb.khayalia.media.image;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;

/**
 * Facade aggregating all registered {@link ImageProvider} implementations and routing generation/editing requests.
 * Defaults gracefully to {@code local-sketch} when {@code providerId} is blank/null (or resolves by {@code modelId}).
 */
public class ImageMediaFacade {
    private final Map<String, ImageProvider> providers;

    public ImageMediaFacade() {
        this(List.of(
                new LocalStoryboardSketchProvider(),
                new LocalSdCppImageProvider(),
                new ExternalHttpImageProvider()
        ));
    }

    public ImageMediaFacade(List<ImageProvider> providers) {
        Objects.requireNonNull(providers, "providers");
        if (providers.isEmpty()) {
            throw new IllegalArgumentException("At least one ImageProvider must be registered");
        }
        Map<String, ImageProvider> map = new LinkedHashMap<>();
        for (ImageProvider provider : providers) {
            Objects.requireNonNull(provider, "provider");
            map.put(provider.providerId(), provider);
        }
        this.providers = Collections.unmodifiableMap(map);
    }

    public List<ImageProvider> listProviders() {
        return List.copyOf(providers.values());
    }

    public Optional<ImageProvider> findProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(providers.get(providerId.strip()));
    }

    public List<ImageModelInfo> listModels() {
        List<ImageModelInfo> models = new ArrayList<>();
        for (ImageProvider provider : providers.values()) {
            models.addAll(provider.listModels());
        }
        return List.copyOf(models);
    }

    public ImageGenerationOutput generate(ImageGenerateRequest request, Map<String, String> providerSettings) {
        Objects.requireNonNull(request, "Image generation request is required");
        Map<String, String> safeSettings = providerSettings == null ? Map.of() : providerSettings;
        ImageProvider provider = resolveProvider(request.providerId(), request.modelId());
        return provider.generate(request, safeSettings);
    }

    public ImageGenerationOutput edit(
            ImageEditRequest request,
            byte[] inputImagePng,
            byte[] maskImagePng,
            Map<String, String> providerSettings
    ) {
        Objects.requireNonNull(request, "Image edit request is required");
        Map<String, String> safeSettings = providerSettings == null ? Map.of() : providerSettings;
        ImageProvider provider = resolveProvider(request.providerId(), request.modelId());
        return provider.edit(request, inputImagePng, maskImagePng, safeSettings);
    }

    private ImageProvider resolveProvider(String requestedProviderId, String requestedModelId) {
        if (requestedProviderId != null && !requestedProviderId.isBlank()) {
            return findProvider(requestedProviderId).orElseThrow(() ->
                    new IllegalArgumentException("Unknown image provider: " + requestedProviderId));
        }

        if (requestedModelId != null && !requestedModelId.isBlank()) {
            String trimmedModel = requestedModelId.strip();
            for (ImageProvider provider : providers.values()) {
                for (ImageModelInfo info : provider.listModels()) {
                    if (info.id().equals(trimmedModel)) {
                        return provider;
                    }
                }
            }
            throw new IllegalArgumentException("Unknown image model: " + requestedModelId);
        }

        ImageProvider sketch = providers.get(LocalStoryboardSketchProvider.PROVIDER_ID);
        if (sketch != null) {
            return sketch;
        }
        return providers.values().iterator().next();
    }
}
