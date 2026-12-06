package net.talaatharb.khayalia.media.image;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;
import net.talaatharb.khayalia.media.image.ImageRequestValidator.ValidatedEditParams;
import net.talaatharb.khayalia.media.image.ImageRequestValidator.ValidatedGenerateParams;

/**
 * External OpenAI-compatible Images API provider supporting {@code /v1/images/generations} and
 * {@code /v1/images/edits} (OpenAI, Stability-compatible gateways, or custom compatible endpoints).
 */
public class ExternalHttpImageProvider implements ImageProvider {
    public static final String PROVIDER_ID = "external-http-image";
    public static final String SETTING_ENDPOINT_URL = "endpointUrl";
    public static final String SETTING_API_KEY = "apiKey";
    public static final String SETTING_TIMEOUT_SECONDS = "timeoutSeconds";
    public static final String DEFAULT_ENDPOINT = "https://api.openai.com";

    private static final long DEFAULT_TIMEOUT_SECONDS = 120;

    private static final List<ImageModelInfo> CATALOG = List.of(
            new ImageModelInfo(
                    "gpt-image-1",
                    "OpenAI GPT Image 1",
                    PROVIDER_ID,
                    EXTERNAL,
                    1024, 1024, 1, 1.0,
                    false,
                    List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT, ImageEditMode.INSTRUCTION),
                    false,
                    "Proprietary (OpenAI API)",
                    "OpenAI multimodal image generation and editing via /v1/images/generations and /v1/images/edits."
            ),
            new ImageModelInfo(
                    "dall-e-3",
                    "OpenAI DALL-E 3",
                    PROVIDER_ID,
                    EXTERNAL,
                    1024, 1024, 1, 1.0,
                    false,
                    List.of(),
                    false,
                    "Proprietary (OpenAI API)",
                    "High-detail OpenAI text-to-image model via /v1/images/generations."
            )
    );

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public ExternalHttpImageProvider() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build(), new ObjectMapper());
    }

    public ExternalHttpImageProvider(HttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String displayName() {
        return "External HTTP Image API (OpenAI-compatible)";
    }

    @Override
    public String locality() {
        return EXTERNAL;
    }

    @Override
    public List<ImageModelInfo> listModels() {
        return CATALOG;
    }

    @Override
    public ImageGenerationOutput generate(ImageGenerateRequest request, Map<String, String> providerSettings) {
        long started = System.nanoTime();
        String modelId = (request.modelId() == null || request.modelId().isBlank())
                ? "gpt-image-1"
                : request.modelId().strip();
        ImageModelInfo spec = findCatalogModel(modelId);
        ValidatedGenerateParams params = ImageRequestValidator.validateGenerate(
                request,
                spec != null ? spec.defaultWidth() : 1024,
                spec != null ? spec.defaultHeight() : 1024,
                spec != null ? spec.defaultSteps() : 1,
                spec != null ? spec.defaultGuidance() : 1.0
        );

        String apiKey = requireApiKey(providerSettings);
        URI endpoint = resolveEndpointUri(providerSettings, "/v1/images/generations");
        long timeoutSeconds = parseTimeout(providerSettings);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", modelId);
        payload.put("prompt", params.prompt());
        payload.put("n", 1);
        payload.put("size", params.width() + "x" + params.height());
        payload.put("response_format", "b64_json");

        try {
            String jsonBody = objectMapper.writeValueAsString(payload);
            HttpRequest httpRequest = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            byte[] pngBytes = extractPngFromApiResponse(response, timeoutSeconds);
            BufferedImage decoded = ImageUtils.decodeImage(pngBytes, "External API output image");
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

            return new ImageGenerationOutput(
                    PROVIDER_ID,
                    modelId,
                    "image/png",
                    decoded.getWidth(),
                    decoded.getHeight(),
                    params.effectiveSeed(),
                    elapsedMillis,
                    ImageUtils.encodePng(decoded),
                    "Generated via external HTTP API (" + endpoint + ")"
            );
        } catch (IOException e) {
            throw new IllegalStateException("External image API request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("External image API request interrupted", e);
        }
    }

    @Override
    public ImageGenerationOutput edit(
            ImageEditRequest request,
            byte[] inputImagePng,
            byte[] maskImagePng,
            Map<String, String> providerSettings
    ) {
        long started = System.nanoTime();
        String modelId = (request.modelId() == null || request.modelId().isBlank())
                ? "gpt-image-1"
                : request.modelId().strip();
        ImageModelInfo spec = findCatalogModel(modelId);
        ValidatedEditParams params = ImageRequestValidator.validateEdit(
                request,
                inputImagePng,
                maskImagePng,
                spec != null ? spec.defaultWidth() : 1024,
                spec != null ? spec.defaultHeight() : 1024,
                spec != null ? spec.defaultSteps() : 1,
                spec != null ? spec.defaultGuidance() : 1.0
        );

        String apiKey = requireApiKey(providerSettings);
        URI endpoint = resolveEndpointUri(providerSettings, "/v1/images/edits");
        long timeoutSeconds = parseTimeout(providerSettings);

        String boundary = "----KhayaliaBoundary" + UUID.randomUUID().toString().replace("-", "");
        try {
            byte[] multipartBody = buildMultipartEditBody(
                    boundary,
                    modelId,
                    params,
                    inputImagePng,
                    maskImagePng
            );
            HttpRequest httpRequest = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            byte[] pngBytes = extractPngFromApiResponse(response, timeoutSeconds);
            BufferedImage decoded = ImageUtils.decodeImage(pngBytes, "External API edited image");
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

            return new ImageGenerationOutput(
                    PROVIDER_ID,
                    modelId,
                    "image/png",
                    decoded.getWidth(),
                    decoded.getHeight(),
                    params.effectiveSeed(),
                    elapsedMillis,
                    ImageUtils.encodePng(decoded),
                    "Edited via external HTTP API (" + endpoint + ", mode=" + params.mode() + ")"
            );
        } catch (IOException e) {
            throw new IllegalStateException("External image edit API request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("External image edit API request interrupted", e);
        }
    }

    private byte[] extractPngFromApiResponse(HttpResponse<String> response, long timeoutSeconds)
            throws IOException, InterruptedException {
        int status = response.statusCode();
        String body = response.body() == null ? "" : response.body();
        if (status < 200 || status >= 300) {
            String detail = extractErrorMessage(body);
            throw new IllegalStateException(
                    "External image API returned HTTP " + status + (detail.isBlank() ? "" : ": " + detail));
        }

        JsonNode root = objectMapper.readTree(body);
        JsonNode data = root.path("data");
        if (!data.isArray() || data.isEmpty()) {
            throw new IllegalStateException("External image API response did not contain a 'data' array");
        }
        JsonNode first = data.get(0);
        String b64 = first.path("b64_json").asText("");
        if (!b64.isBlank()) {
            return Base64.getDecoder().decode(b64.strip());
        }
        String url = first.path("url").asText("");
        if (!url.isBlank()) {
            HttpRequest fetchReq = HttpRequest.newBuilder(URI.create(url.strip()))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .GET()
                    .build();
            HttpResponse<byte[]> imageResp = httpClient.send(fetchReq, HttpResponse.BodyHandlers.ofByteArray());
            if (imageResp.statusCode() < 200 || imageResp.statusCode() >= 300) {
                throw new IllegalStateException(
                        "Failed to download image from returned URL (HTTP " + imageResp.statusCode() + ")");
            }
            return imageResp.body();
        }
        throw new IllegalStateException("External image API response item contained neither 'b64_json' nor 'url'");
    }

    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode msg = root.path("error").path("message");
            if (msg.isTextual() && !msg.asText().isBlank()) {
                return msg.asText();
            }
            if (root.path("message").isTextual()) {
                return root.path("message").asText();
            }
        } catch (IOException ignored) {
            // Fall through to plain body snippet
        }
        return body.length() > 300 ? body.substring(0, 300) : body;
    }

    private static byte[] buildMultipartEditBody(
            String boundary,
            String modelId,
            ValidatedEditParams params,
            byte[] inputImagePng,
            byte[] maskImagePng
    ) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeTextPart(out, boundary, "model", modelId);
        writeTextPart(out, boundary, "prompt", params.prompt());
        writeTextPart(out, boundary, "size", params.width() + "x" + params.height());
        writeTextPart(out, boundary, "n", "1");
        writeTextPart(out, boundary, "response_format", "b64_json");
        writeFilePart(out, boundary, "image", "image.png", "image/png", inputImagePng);
        if (maskImagePng != null && maskImagePng.length > 0) {
            writeFilePart(out, boundary, "mask", "mask.png", "image/png", maskImagePng);
        }
        out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void writeTextPart(ByteArrayOutputStream out, String boundary, String name, String value)
            throws IOException {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static void writeFilePart(
            ByteArrayOutputStream out,
            String boundary,
            String fieldName,
            String filename,
            String contentType,
            byte[] content
    ) throws IOException {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + filename + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(content);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static String requireApiKey(Map<String, String> settings) {
        if (settings != null) {
            String key = settings.get(SETTING_API_KEY);
            if (key == null || key.isBlank()) {
                key = settings.get("api_key");
            }
            if (key != null && !key.isBlank()) {
                return key.strip();
            }
        }
        throw new IllegalArgumentException(
                "External image provider '" + PROVIDER_ID + "' requires a non-blank '" + SETTING_API_KEY
                        + "' in providerSettings");
    }

    static URI resolveEndpointUri(Map<String, String> settings, String targetPath) {
        String base = settings == null ? null : settings.get(SETTING_ENDPOINT_URL);
        if (base == null || base.isBlank()) {
            base = DEFAULT_ENDPOINT;
        }
        String normalized = base.strip();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("External image provider '" + SETTING_ENDPOINT_URL + "' is blank");
        }
        if (normalized.endsWith(targetPath)) {
            return URI.create(normalized);
        }
        if (normalized.endsWith("/v1") && targetPath.startsWith("/v1/")) {
            return URI.create(normalized + targetPath.substring(3));
        }
        return URI.create(normalized + targetPath);
    }

    private static long parseTimeout(Map<String, String> settings) {
        if (settings == null) {
            return DEFAULT_TIMEOUT_SECONDS;
        }
        String raw = settings.get(SETTING_TIMEOUT_SECONDS);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_TIMEOUT_SECONDS;
        }
        try {
            long parsed = Long.parseLong(raw.strip());
            return parsed > 0 ? parsed : DEFAULT_TIMEOUT_SECONDS;
        } catch (NumberFormatException e) {
            return DEFAULT_TIMEOUT_SECONDS;
        }
    }

    private static ImageModelInfo findCatalogModel(String modelId) {
        for (ImageModelInfo info : CATALOG) {
            if (info.id().equals(modelId)) {
                return info;
            }
        }
        return null;
    }
}
