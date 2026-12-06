package net.talaatharb.khayalia.media.image;

import java.util.List;
import java.util.Map;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;

public interface ImageProvider {
    String LOCAL = "LOCAL";
    String EXTERNAL = "EXTERNAL";

    String providerId();

    String displayName();

    String locality();

    List<ImageModelInfo> listModels();

    ImageGenerationOutput generate(ImageGenerateRequest request, Map<String, String> providerSettings);

    ImageGenerationOutput edit(
            ImageEditRequest request,
            byte[] inputImagePng,
            byte[] maskImagePng,
            Map<String, String> providerSettings
    );
}
