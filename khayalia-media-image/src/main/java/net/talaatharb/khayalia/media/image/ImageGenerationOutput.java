package net.talaatharb.khayalia.media.image;

import java.util.Objects;

public record ImageGenerationOutput(
        String providerId,
        String modelId,
        String mimeType,
        int width,
        int height,
        long effectiveSeed,
        long elapsedMillis,
        byte[] pngBytes,
        String notes
) {
    public ImageGenerationOutput {
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(modelId, "modelId");
        Objects.requireNonNull(mimeType, "mimeType");
        Objects.requireNonNull(pngBytes, "pngBytes");
    }
}
