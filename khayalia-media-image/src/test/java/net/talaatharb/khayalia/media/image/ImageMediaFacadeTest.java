package net.talaatharb.khayalia.media.image;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;
import net.talaatharb.khayalia.media.image.ImageRequestValidator.ValidatedGenerateParams;
import net.talaatharb.khayalia.media.image.LocalSdCppImageProvider.SdCppModelSpec;
import org.junit.jupiter.api.Test;

class ImageMediaFacadeTest {

    private static ImageGenerateRequest generateReq(
            String providerId,
            String modelId,
            String prompt,
            int width,
            int height,
            int steps,
            double guidance,
            long seed
    ) {
        return new ImageGenerateRequest(
                null,
                providerId,
                modelId,
                prompt,
                null,
                width,
                height,
                steps,
                guidance,
                seed,
                false,
                null,
                null,
                null
        );
    }

    private static ImageEditRequest editReq(
            String providerId,
            String modelId,
            String prompt,
            ImageEditMode mode,
            double strength,
            int width,
            int height,
            long seed
    ) {
        return new ImageEditRequest(
                null,
                providerId,
                modelId,
                prompt,
                null,
                mode,
                null,
                null,
                null,
                strength,
                width,
                height,
                4,
                1.0,
                seed,
                false,
                null,
                null
        );
    }

    private static byte[] solidPng(int width, int height, Color color) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(color);
            g.fillRect(0, 0, width, height);
        } finally {
            g.dispose();
        }
        return ImageUtils.encodePng(img);
    }

    // --- Validation tests ---

    @Test
    void validatorRejectsBlankPromptAndInvalidDimensions() {
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateGenerate(generateReq(null, null, "   ", 512, 512, 4, 1.0, 42)));

        // Non-multiple of 64
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateGenerate(generateReq(null, null, "mountain", 500, 512, 4, 1.0, 42)));

        // Exceeds max 2048
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateGenerate(generateReq(null, null, "mountain", 2112, 512, 4, 1.0, 42)));

        // Negative steps / negative guidance
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateGenerate(generateReq(null, null, "mountain", 512, 512, -1, 1.0, 42)));
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateGenerate(generateReq(null, null, "mountain", 512, 512, 4, -0.5, 42)));

        // Max 16 MP check
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateMaxPixels(5000, 4000, "Oversized image"));
    }

    @Test
    void validatorDefaultsDimensionsStepsAndResolvesNegativeSeed() {
        ValidatedGenerateParams params = ImageRequestValidator.validateGenerate(
                generateReq(null, null, "cinematic dusk skyline", 0, 0, 0, 0.0, -1L)
        );
        assertEquals(512, params.width());
        assertEquals(512, params.height());
        assertTrue(params.steps() >= 4 && params.steps() <= 20);
        assertTrue(params.guidanceScale() >= 0.0);
        assertTrue(params.effectiveSeed() >= 0L);

        ValidatedGenerateParams fixedSeed = ImageRequestValidator.validateGenerate(
                generateReq(null, null, "cinematic dusk skyline", 256, 320, 6, 3.5, 12345L)
        );
        assertEquals(256, fixedSeed.width());
        assertEquals(320, fixedSeed.height());
        assertEquals(6, fixedSeed.steps());
        assertEquals(3.5, fixedSeed.guidanceScale());
        assertEquals(12345L, fixedSeed.effectiveSeed());
    }

    @Test
    void validatorChecksEditStrengthAndInpaintMask() {
        byte[] input = solidPng(128, 128, Color.BLUE);
        byte[] wrongSizeMask = solidPng(64, 64, Color.WHITE);

        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateEdit(
                        editReq(null, null, "repaint", ImageEditMode.IMG2IMG, 0.0, 128, 128, 1),
                        input, null));

        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateEdit(
                        editReq(null, null, "repaint", ImageEditMode.IMG2IMG, 1.5, 128, 128, 1),
                        input, null));

        // Missing mask for INPAINT
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateEdit(
                        editReq(null, null, "fill sky", ImageEditMode.INPAINT, 0.8, 128, 128, 1),
                        input, null));

        // Dimension mismatch mask for INPAINT
        assertThrows(IllegalArgumentException.class, () ->
                ImageRequestValidator.validateEdit(
                        editReq(null, null, "fill sky", ImageEditMode.INPAINT, 0.8, 128, 128, 1),
                        input, wrongSizeMask));
    }

    // --- Local Storyboard Sketch generation & editing tests ---

    @Test
    void localSketchGeneratesDeterministicValidPngAtRequestedDimensions() throws IOException {
        LocalStoryboardSketchProvider provider = new LocalStoryboardSketchProvider();
        assertEquals("local-sketch", provider.providerId());
        assertEquals("Local Storyboard & Concept Renderer (Built-in)", provider.displayName());
        assertEquals("LOCAL", provider.locality());
        assertEquals(
                Set.of("storyboard-cinematic", "concept-noir"),
                provider.listModels().stream().map(ImageModelInfo::id).collect(Collectors.toSet())
        );
        assertTrue(provider.listModels().stream().allMatch(ImageModelInfo::installed));

        ImageMediaFacade facade = new ImageMediaFacade();
        ImageGenerateRequest req = generateReq(
                LocalStoryboardSketchProvider.PROVIDER_ID,
                LocalStoryboardSketchProvider.MODEL_CINEMATIC,
                "cyberpunk neon city skyline at midnight",
                320, 256, 4, 1.0, 777L
        );

        ImageGenerationOutput first = facade.generate(req, Map.of());
        ImageGenerationOutput second = facade.generate(req, Map.of());
        ImageGenerationOutput differentSeed = facade.generate(
                generateReq(LocalStoryboardSketchProvider.PROVIDER_ID, LocalStoryboardSketchProvider.MODEL_CINEMATIC,
                        "cyberpunk neon city skyline at midnight", 320, 256, 4, 1.0, 778L),
                Map.of()
        );
        ImageGenerationOutput noirOut = facade.generate(
                generateReq(LocalStoryboardSketchProvider.PROVIDER_ID, LocalStoryboardSketchProvider.MODEL_NOIR,
                        "detective silhouette in dark rain", 320, 320, 4, 1.0, 777L),
                Map.of()
        );

        assertEquals(LocalStoryboardSketchProvider.PROVIDER_ID, first.providerId());
        assertEquals(LocalStoryboardSketchProvider.MODEL_CINEMATIC, first.modelId());
        assertEquals("image/png", first.mimeType());
        assertEquals(320, first.width());
        assertEquals(256, first.height());
        assertEquals(777L, first.effectiveSeed());
        assertTrue(first.pngBytes().length > 100);

        // Verify valid PNG magic header, decoded dimensions, and Khayalia Midnight Navy header chrome
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(first.pngBytes()));
        assertNotNull(decoded);
        assertEquals(320, decoded.getWidth());
        assertEquals(256, decoded.getHeight());
        assertEquals(LocalStoryboardSketchProvider.KHAYALIA_NAVY.getRGB(), decoded.getRGB(2, 2));

        // Deterministic output for identical seed & prompt
        assertArrayEquals(first.pngBytes(), second.pngBytes());
        assertFalse(Arrays.equals(first.pngBytes(), differentSeed.pngBytes()));

        // Concept Noir model renders cleanly at requested dimensions
        assertEquals(LocalStoryboardSketchProvider.MODEL_NOIR, noirOut.modelId());
        assertEquals(320, noirOut.width());
        assertEquals(320, noirOut.height());
    }

    @Test
    void localSketchSupportsImg2ImgInpaintAndInstructionEditing() throws IOException {
        LocalStoryboardSketchProvider provider = new LocalStoryboardSketchProvider();
        int w = 128;
        int h = 128;
        Color baseColor = new Color(30, 140, 220);
        byte[] inputPng = solidPng(w, h, baseColor);

        // 1. IMG2IMG modifies image while producing requested dimensions
        ImageGenerationOutput img2img = provider.edit(
                editReq(LocalStoryboardSketchProvider.PROVIDER_ID, null, "warm golden sunset desert",
                        ImageEditMode.IMG2IMG, 0.65, w, h, 42L),
                inputPng, null, Map.of()
        );
        BufferedImage img2imgDecoded = ImageIO.read(new ByteArrayInputStream(img2img.pngBytes()));
        assertNotNull(img2imgDecoded);
        assertEquals(w, img2imgDecoded.getWidth());
        assertEquals(h, img2imgDecoded.getHeight());
        assertFalse(Arrays.equals(inputPng, img2img.pngBytes()));

        // 2. INPAINT preserves unmasked (black) pixels verbatim and modifies masked (white) pixels
        BufferedImage mask = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D mg = mask.createGraphics();
        try {
            mg.setColor(Color.BLACK);
            mg.fillRect(0, 0, w / 2, h);
            mg.setColor(Color.WHITE);
            mg.fillRect(w / 2, 0, w / 2, h);
        } finally {
            mg.dispose();
        }
        byte[] maskPng = ImageUtils.encodePng(mask);

        ImageGenerationOutput inpainted = provider.edit(
                editReq(LocalStoryboardSketchProvider.PROVIDER_ID, null, "fiery sunset volcano sky",
                        ImageEditMode.INPAINT, 1.0, w, h, 99L),
                inputPng, maskPng, Map.of()
        );
        BufferedImage inpaintDecoded = ImageIO.read(new ByteArrayInputStream(inpainted.pngBytes()));
        assertNotNull(inpaintDecoded);
        int expectedUnmaskedRgb = baseColor.getRGB() & 0x00FFFFFF;
        for (int y = 0; y < h; y += 8) {
            for (int x = 0; x < w / 2; x += 8) {
                assertEquals(expectedUnmaskedRgb, inpaintDecoded.getRGB(x, y) & 0x00FFFFFF,
                        "Unmasked pixel at (" + x + "," + y + ") must remain identical to original");
            }
        }
        int changedMaskedPixels = 0;
        for (int y = 0; y < h; y += 4) {
            for (int x = w / 2; x < w; x += 4) {
                if ((inpaintDecoded.getRGB(x, y) & 0x00FFFFFF) != expectedUnmaskedRgb) {
                    changedMaskedPixels++;
                }
            }
        }
        assertTrue(changedMaskedPixels > 100, "Masked region should contain newly generated pixels");

        // 3. INSTRUCTION converts chromatic input to monochrome noir
        ImageGenerationOutput instructed = provider.edit(
                editReq(LocalStoryboardSketchProvider.PROVIDER_ID, null, "convert to monochrome noir black and white",
                        ImageEditMode.INSTRUCTION, 1.0, w, h, 55L),
                inputPng, null, Map.of()
        );
        BufferedImage instrDecoded = ImageIO.read(new ByteArrayInputStream(instructed.pngBytes()));
        assertNotNull(instrDecoded);
        int centerRgb = instrDecoded.getRGB(w / 2, h / 2);
        int r = (centerRgb >> 16) & 255;
        int g = (centerRgb >> 8) & 255;
        int b = centerRgb & 255;
        assertEquals(r, g, "Monochrome noir instruction should equalize R and G channels");
        assertEquals(g, b, "Monochrome noir instruction should equalize G and B channels");
    }

    // --- External HTTP Image Provider contract tests ---

    @Test
    void externalHttpProviderHandlesGenerationsAndEditsWithB64JsonStub() throws Exception {
        byte[] stubPng = solidPng(64, 64, new Color(210, 80, 40));
        String stubB64 = Base64.getEncoder().encodeToString(stubPng);
        ObjectMapper mapper = new ObjectMapper();

        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<JsonNode> capturedGenBody = new AtomicReference<>();
        AtomicReference<String> capturedEditContentType = new AtomicReference<>();
        AtomicReference<String> capturedEditBody = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/v1/images/generations", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode json = mapper.readTree(reqBody);
            capturedGenBody.set(json);
            String respJson = json.path("prompt").asText("").contains("USE_URL")
                    ? "{\"created\":1700000000,\"data\":[{\"url\":\"" + baseUrl + "/assets/generated.png\"}]}"
                    : "{\"created\":1700000000,\"data\":[{\"b64_json\":\"" + stubB64 + "\"}]}";
            byte[] resp = respJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.createContext("/assets/generated.png", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, stubPng.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(stubPng);
            }
        });
        server.createContext("/v1/images/edits", exchange -> {
            capturedEditContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            capturedEditBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            byte[] resp = ("{\"created\":1700000001,\"data\":[{\"b64_json\":\"" + stubB64 + "\"}]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            ExternalHttpImageProvider extProvider = new ExternalHttpImageProvider();
            assertEquals("External HTTP Image API (OpenAI-compatible)", extProvider.displayName());
            assertEquals("EXTERNAL", extProvider.locality());
            assertEquals(
                    Set.of("gpt-image-1", "dall-e-3"),
                    extProvider.listModels().stream().map(ImageModelInfo::id).collect(Collectors.toSet())
            );

            Map<String, String> settings = Map.of(
                    ExternalHttpImageProvider.SETTING_ENDPOINT_URL, baseUrl,
                    ExternalHttpImageProvider.SETTING_API_KEY, "sk-test-secret"
            );

            ImageMediaFacade facade = new ImageMediaFacade();
            ImageGenerationOutput genOut = facade.generate(
                    generateReq(ExternalHttpImageProvider.PROVIDER_ID, "gpt-image-1",
                            "a lighthouse in storm", 256, 256, 1, 1.0, 10L),
                    settings
            );

            assertEquals("Bearer sk-test-secret", capturedAuth.get());
            assertEquals("gpt-image-1", capturedGenBody.get().path("model").asText());
            assertEquals("a lighthouse in storm", capturedGenBody.get().path("prompt").asText());
            assertEquals("256x256", capturedGenBody.get().path("size").asText());
            assertEquals("b64_json", capturedGenBody.get().path("response_format").asText());
            assertEquals(64, genOut.width());
            assertEquals(64, genOut.height());
            assertEquals("image/png", genOut.mimeType());

            // Verify URL response download path
            ImageGenerationOutput urlOut = facade.generate(
                    generateReq(null, "dall-e-3", "USE_URL golden harbor", 256, 256, 1, 1.0, 12L),
                    settings
            );
            assertEquals(ExternalHttpImageProvider.PROVIDER_ID, urlOut.providerId());
            assertEquals("dall-e-3", urlOut.modelId());
            assertEquals(64, urlOut.width());
            assertEquals(64, urlOut.height());

            // Verify /v1/images/edits multipart upload
            ImageGenerationOutput editOut = facade.edit(
                    editReq(ExternalHttpImageProvider.PROVIDER_ID, "gpt-image-1", "add dramatic lightning",
                            ImageEditMode.INPAINT, 0.8, 64, 64, 11L),
                    stubPng, stubPng, settings
            );
            assertNotNull(capturedEditContentType.get());
            assertTrue(capturedEditContentType.get().startsWith("multipart/form-data; boundary="));
            assertTrue(capturedEditBody.get().contains("name=\"image\"; filename=\"image.png\""));
            assertTrue(capturedEditBody.get().contains("name=\"mask\"; filename=\"mask.png\""));
            assertEquals(64, editOut.width());
            assertEquals(64, editOut.height());

            // Missing API key produces a clear error
            IllegalArgumentException missingKeyEx = assertThrows(IllegalArgumentException.class, () ->
                    facade.generate(
                            generateReq(ExternalHttpImageProvider.PROVIDER_ID, "gpt-image-1",
                                    "sunset", 256, 256, 1, 1.0, 1L),
                            Map.of(ExternalHttpImageProvider.SETTING_ENDPOINT_URL, baseUrl)
                    ));
            assertTrue(missingKeyEx.getMessage().contains("apiKey"));
        } finally {
            server.stop(0);
        }
    }

    // --- LocalSdCppImageProvider catalog & CLI argument building tests ---

    @Test
    void localSdCppCatalogAndCliArgumentsMatchConventions() throws IOException {
        LocalSdCppImageProvider provider = new LocalSdCppImageProvider();
        assertEquals("local-sdcpp", provider.providerId());
        assertEquals("Local stable-diffusion.cpp (sd-cli)", provider.displayName());
        assertEquals("LOCAL", provider.locality());

        List<ImageModelInfo> models = provider.listModels();
        Set<String> ids = models.stream().map(ImageModelInfo::id).collect(Collectors.toSet());
        assertEquals(
                Set.of("sdxs-512", "sd15-lcm", "sd15", "sd-turbo", "flux2-klein-4b", "flux1-schnell", "z-image-turbo"),
                ids
        );

        // Missing sd-cli throws a clear IllegalStateException guiding user to local-sketch or external-http-image
        Map<String, String> emptySettings = Map.of(
                LocalSdCppImageProvider.SETTING_MODELS_DIR, Path.of("target", "nonexistent-sdcpp-dir").toString()
        );
        IllegalStateException missingCliEx = assertThrows(IllegalStateException.class, () ->
                provider.generate(generateReq("local-sdcpp", "sdxs-512", "citadel", 512, 512, 1, 1.0, 1L), emptySettings));
        assertTrue(missingCliEx.getMessage().contains("local-sketch"));
        assertTrue(missingCliEx.getMessage().contains("external-http-image"));

        SdCppModelSpec sd15 = LocalSdCppImageProvider.findSpec("sd15").orElseThrow();
        assertEquals(List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT), sd15.supportedEditModes());
        assertTrue(sd15.supportsNegativePrompt());

        SdCppModelSpec sd15Lcm = LocalSdCppImageProvider.findSpec("sd15-lcm").orElseThrow();
        assertEquals(List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT), sd15Lcm.supportedEditModes());
        assertEquals("lcm", sd15Lcm.sampler());

        SdCppModelSpec flux2 = LocalSdCppImageProvider.findSpec("flux2-klein-4b").orElseThrow();
        assertEquals(List.of(ImageEditMode.INSTRUCTION), flux2.supportedEditModes());

        Path fakeRoot = Path.of("target", "sdcpp-arg-test").toAbsolutePath();
        Path promptFile = fakeRoot.resolve("prompt.txt");
        Path negFile = fakeRoot.resolve("negative.txt");
        Path outFile = fakeRoot.resolve("output.png");

        ValidatedGenerateParams sd15Params = new ValidatedGenerateParams(
                "epic fantasy castle", "blurry, lowres", 512, 768, 20, 7.5, 4242L
        );
        List<String> sd15Args = LocalSdCppImageProvider.buildGenerateArguments(
                sd15, sd15Params, promptFile, negFile, outFile,
                c -> LocalSdCppImageProvider.componentCachePath(fakeRoot, c)
        );
        assertTrue(sd15Args.contains("-m"));
        assertTrue(sd15Args.contains("--prompt-file"));
        assertTrue(sd15Args.contains("--negative-prompt-file"));
        assertTrue(sd15Args.contains("-W") && sd15Args.contains("512"));
        assertTrue(sd15Args.contains("-H") && sd15Args.contains("768"));
        assertTrue(sd15Args.contains("--steps") && sd15Args.contains("20"));
        assertTrue(sd15Args.contains("--cfg-scale") && sd15Args.contains("7.50"));
        assertTrue(sd15Args.contains("-s") && sd15Args.contains("4242"));
        assertTrue(sd15Args.contains("--sampling-method") && sd15Args.contains("euler_a"));
        assertTrue(sd15Args.contains("-o"));

        // LoRA model passes parent dir via --lora-model-dir
        List<String> lcmArgs = LocalSdCppImageProvider.buildGenerateArguments(
                sd15Lcm, sd15Params, promptFile, negFile, outFile,
                c -> LocalSdCppImageProvider.componentCachePath(fakeRoot, c)
        );
        int loraFlagIdx = lcmArgs.indexOf("--lora-model-dir");
        assertTrue(loraFlagIdx >= 0);
        assertFalse(lcmArgs.get(loraFlagIdx + 1).endsWith(".safetensors"));
        assertFalse(lcmArgs.contains("--negative-prompt-file"));

        // Edit arguments for IMG2IMG, INPAINT, and INSTRUCTION
        Path inputPath = fakeRoot.resolve("input.png");
        Path maskPath = fakeRoot.resolve("mask.png");
        List<String> inpaintArgs = LocalSdCppImageProvider.buildEditArguments(
                ImageEditMode.INPAINT, inputPath, maskPath, 0.75);
        assertEquals(List.of("--init-img", inputPath.toString(), "--strength", "0.750", "--mask", maskPath.toString()),
                inpaintArgs);

        List<String> instructionArgs = LocalSdCppImageProvider.buildEditArguments(
                ImageEditMode.INSTRUCTION, inputPath, null, 0.75);
        assertEquals(List.of("--ref-image", inputPath.toString()), instructionArgs);

        // Local installation detection in a project-relative test directory
        Path detectDir = Path.of("target", "sdcpp-detect-test");
        try {
            String exeName = System.getProperty("os.name", "").toLowerCase().startsWith("windows")
                    ? "sd-cli.exe" : "sd-cli";
            Path fakeExe = detectDir.resolve("sd-cpp-test").resolve(exeName);
            Files.createDirectories(fakeExe.getParent());
            Files.writeString(fakeExe, "stub");

            SdCppModelSpec sdxs = LocalSdCppImageProvider.findSpec("sdxs-512").orElseThrow();
            Path weightFile = LocalSdCppImageProvider.componentCachePath(detectDir, sdxs.components().get(0));
            Files.createDirectories(weightFile.getParent());
            Files.writeString(weightFile, "weights");

            Map<String, String> detectSettings = Map.of(
                    LocalSdCppImageProvider.SETTING_MODELS_DIR, detectDir.toAbsolutePath().toString()
            );
            assertTrue(provider.isModelInstalled(sdxs, detectSettings));
            assertFalse(provider.isModelInstalled(flux2, detectSettings));
        } finally {
            if (Files.exists(detectDir)) {
                try (var walk = Files.walk(detectDir)) {
                    for (Path p : walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                        Files.deleteIfExists(p);
                    }
                }
            }
        }
    }

    @Test
    void facadeAggregatesModelsAndDefaultsGracefullyToLocalSketch() {
        ImageMediaFacade facade = new ImageMediaFacade();

        List<ImageModelInfo> allModels = facade.listModels();
        assertEquals(11, allModels.size());
        assertTrue(allModels.stream().anyMatch(m -> m.providerId().equals(LocalSdCppImageProvider.PROVIDER_ID)));
        assertTrue(allModels.stream().anyMatch(m -> m.providerId().equals(LocalStoryboardSketchProvider.PROVIDER_ID)));
        assertTrue(allModels.stream().anyMatch(m -> m.providerId().equals(ExternalHttpImageProvider.PROVIDER_ID)));

        // Default routing without providerId/modelId defaults to local-sketch
        ImageGenerationOutput defaultOut = facade.generate(
                generateReq(null, null, "misty forest temple at sunrise", 0, 0, 0, 0.0, 99L),
                Map.of()
        );
        assertEquals(LocalStoryboardSketchProvider.PROVIDER_ID, defaultOut.providerId());
        assertEquals(LocalStoryboardSketchProvider.MODEL_CINEMATIC, defaultOut.modelId());
        assertEquals(768, defaultOut.width());
        assertEquals(448, defaultOut.height());

        // Routing by modelId selects the matching provider and model defaults
        ImageGenerationOutput out = facade.generate(
                generateReq(null, LocalStoryboardSketchProvider.MODEL_NOIR,
                        "misty mountain castle at dawn", 0, 0, 0, 0.0, 123L),
                Map.of()
        );
        assertEquals(LocalStoryboardSketchProvider.PROVIDER_ID, out.providerId());
        assertEquals(LocalStoryboardSketchProvider.MODEL_NOIR, out.modelId());
        assertEquals(512, out.width());
        assertEquals(512, out.height());
    }
}
