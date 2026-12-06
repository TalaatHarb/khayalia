package net.talaatharb.khayalia.media.image;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import javax.imageio.ImageIO;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;
import net.talaatharb.khayalia.media.image.ImageRequestValidator.ValidatedEditParams;
import net.talaatharb.khayalia.media.image.ImageRequestValidator.ValidatedGenerateParams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Local image generation and editing provider backed by {@code stable-diffusion.cpp} ({@code sd-cli}).
 * Mirrors the {@code image-gen} GGUF/safetensors model catalog and Hugging Face cache layout.
 */
public class LocalSdCppImageProvider implements ImageProvider {
    public static final String PROVIDER_ID = "local-sdcpp";
    public static final String SETTING_MODELS_DIR = "modelsDir";
    public static final String SETTING_SD_CLI_PATH = "sdCliPath";
    public static final String SETTING_BACKEND = "backend";
    public static final String SETTING_TIMEOUT_SECONDS = "timeoutSeconds";
    public static final String HF_CACHE_DIR = "hf";

    private static final Logger LOG = LoggerFactory.getLogger(LocalSdCppImageProvider.class);
    private static final long DEFAULT_TIMEOUT_SECONDS = 600;
    private static final long MB = 1L << 20;

    public enum ComponentRole {
        CHECKPOINT("-m"),
        DIFFUSION("--diffusion-model"),
        VAE("--vae"),
        CLIP_L("--clip_l"),
        T5XXL("--t5xxl"),
        LLM("--llm"),
        LORA("--lora-model-dir");

        private final String flag;

        ComponentRole(String flag) {
            this.flag = flag;
        }

        public String flag() {
            return flag;
        }
    }

    public record ModelComponent(ComponentRole role, String repo, String path, long sizeBytes) {}

    public record SdCppModelSpec(
            String id,
            String displayName,
            int defaultWidth,
            int defaultHeight,
            int defaultSteps,
            double defaultGuidance,
            boolean supportsGuidance,
            boolean supportsNegativePrompt,
            List<ImageEditMode> supportedEditModes,
            String sampler,
            String promptSuffix,
            List<ModelComponent> components,
            List<String> extraArgs,
            String license,
            String notes
    ) {
        public SdCppModelSpec {
            supportedEditModes = List.copyOf(supportedEditModes);
            components = List.copyOf(components);
            extraArgs = List.copyOf(extraArgs);
            promptSuffix = promptSuffix == null ? "" : promptSuffix;
        }
    }

    private static final ModelComponent SD15_CHECKPOINT = new ModelComponent(
            ComponentRole.CHECKPOINT,
            "second-state/stable-diffusion-v1-5-GGUF",
            "stable-diffusion-v1-5-pruned-emaonly-Q8_0.gguf",
            1_682 * MB
    );
    private static final ModelComponent T5_XXL_ENCODER = new ModelComponent(
            ComponentRole.T5XXL,
            "city96/t5-v1_1-xxl-encoder-gguf",
            "t5-v1_1-xxl-encoder-Q4_K_M.gguf",
            2_762 * MB
    );
    private static final ModelComponent FLUX_AE_VAE = new ModelComponent(
            ComponentRole.VAE,
            "second-state/FLUX.1-schnell-GGUF",
            "ae.safetensors",
            320 * MB
    );

    private static final List<SdCppModelSpec> CATALOG = List.of(
            new SdCppModelSpec(
                    "sdxs-512",
                    "SDXS-512 DreamShaper (1 step)",
                    512, 512, 1, 1.0, false, false,
                    List.of(),
                    null, "",
                    List.of(new ModelComponent(ComponentRole.CHECKPOINT, "akleine/sdxs-512", "sdxs.safetensors",
                            842 * MB)),
                    List.of(),
                    "OpenRAIL++",
                    "Distilled single-step Stable Diffusion (~0.9 GB); fastest CPU generation."
            ),
            new SdCppModelSpec(
                    "sd15-lcm",
                    "Stable Diffusion 1.5 + LCM-LoRA (4 steps)",
                    512, 512, 4, 1.0, false, false,
                    List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT),
                    "lcm", " <lora:pytorch_lora_weights:1>",
                    List.of(
                            SD15_CHECKPOINT,
                            new ModelComponent(ComponentRole.LORA, "latent-consistency/lcm-lora-sdv1-5",
                                    "pytorch_lora_weights.safetensors", 128 * MB)
                    ),
                    List.of(),
                    "CreativeML OpenRAIL-M",
                    "Stable Diffusion 1.5 (Q8_0) with Latent Consistency LoRA (~1.8 GB); 4-step generation & editing."
            ),
            new SdCppModelSpec(
                    "sd15",
                    "Stable Diffusion 1.5",
                    512, 512, 20, 7.0, true, true,
                    List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT),
                    "euler_a", "",
                    List.of(SD15_CHECKPOINT),
                    List.of(),
                    "CreativeML OpenRAIL-M",
                    "Classic 512 px Stable Diffusion 1.5 (Q8_0, ~1.7 GB) with CFG guidance and negative prompts."
            ),
            new SdCppModelSpec(
                    "sd-turbo",
                    "SD-Turbo (1-4 steps)",
                    512, 512, 2, 1.0, false, false,
                    List.of(),
                    "euler_a", "",
                    List.of(new ModelComponent(ComponentRole.CHECKPOINT, "Green-Sky/SD-Turbo-GGUF",
                            "sd_turbo-f16-q8_0.gguf", 1_930 * MB)),
                    List.of(),
                    "Stability AI Community License",
                    "Adversarially distilled SD 2.1 for 1-4 step images (~1.9 GB)."
            ),
            new SdCppModelSpec(
                    "flux2-klein-4b",
                    "FLUX.2 [klein] 4B (Q4_0)",
                    512, 512, 4, 1.0, false, false,
                    List.of(ImageEditMode.INSTRUCTION),
                    null, "",
                    List.of(
                            new ModelComponent(ComponentRole.DIFFUSION, "leejet/FLUX.2-klein-4B-GGUF",
                                    "flux-2-klein-4b-Q4_0.gguf", 2_346 * MB),
                            new ModelComponent(ComponentRole.LLM, "unsloth/Qwen3-4B-GGUF",
                                    "Qwen3-4B-Q4_K_M.gguf", 2_382 * MB),
                            new ModelComponent(ComponentRole.VAE, "Comfy-Org/Flux-2-Klein-4B",
                                    "split_files/vae/flux2-vae.safetensors", 321 * MB)
                    ),
                    List.of(),
                    "Apache-2.0",
                    "Compact 4B FLUX.2 distilled to 4 steps with Qwen3-4B encoder (~4.9 GB); supports instruction editing."
            ),
            new SdCppModelSpec(
                    "flux1-schnell",
                    "FLUX.1 [schnell] (Q3_K)",
                    512, 512, 4, 1.0, false, false,
                    List.of(),
                    null, "",
                    List.of(
                            new ModelComponent(ComponentRole.DIFFUSION, "leejet/FLUX.1-schnell-gguf",
                                    "flux1-schnell-q3_k.gguf", 5_067 * MB),
                            new ModelComponent(ComponentRole.CLIP_L, "second-state/FLUX.1-schnell-GGUF",
                                    "clip_l-Q8_0.gguf", 125 * MB),
                            T5_XXL_ENCODER,
                            FLUX_AE_VAE
                    ),
                    List.of(),
                    "Apache-2.0",
                    "12B rectified-flow transformer distilled to 4 steps (~8.1 GB); high prompt adherence."
            ),
            new SdCppModelSpec(
                    "z-image-turbo",
                    "Z-Image-Turbo (Q3_K)",
                    512, 512, 8, 1.0, false, false,
                    List.of(),
                    null, "",
                    List.of(
                            new ModelComponent(ComponentRole.DIFFUSION, "leejet/Z-Image-Turbo-GGUF",
                                    "z_image_turbo-Q3_K.gguf", 2_998 * MB),
                            new ModelComponent(ComponentRole.LLM, "unsloth/Qwen3-4B-Instruct-2507-GGUF",
                                    "Qwen3-4B-Instruct-2507-Q4_K_M.gguf", 2_382 * MB),
                            FLUX_AE_VAE
                    ),
                    List.of(),
                    "Apache-2.0",
                    "6B single-stream transformer distilled to 8 steps (~5.6 GB); strong photorealism and text rendering."
            )
    );

    private static final Map<String, SdCppModelSpec> CATALOG_BY_ID;
    static {
        Map<String, SdCppModelSpec> map = new LinkedHashMap<>();
        for (SdCppModelSpec spec : CATALOG) {
            map.put(spec.id(), spec);
        }
        CATALOG_BY_ID = Collections.unmodifiableMap(map);
    }

    private final Map<String, String> defaultSettings;
    private final Object runLock = new Object();

    public LocalSdCppImageProvider() {
        this(Map.of());
    }

    public LocalSdCppImageProvider(Map<String, String> defaultSettings) {
        this.defaultSettings = defaultSettings == null ? Map.of() : Map.copyOf(defaultSettings);
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String displayName() {
        return "Local stable-diffusion.cpp (sd-cli)";
    }

    @Override
    public String locality() {
        return LOCAL;
    }

    public static List<SdCppModelSpec> catalog() {
        return CATALOG;
    }

    public static Optional<SdCppModelSpec> findSpec(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(CATALOG_BY_ID.get(modelId.strip()));
    }

    @Override
    public List<ImageModelInfo> listModels() {
        return listModels(defaultSettings);
    }

    public List<ImageModelInfo> listModels(Map<String, String> providerSettings) {
        Map<String, String> merged = mergeSettings(providerSettings);
        return CATALOG.stream()
                .map(spec -> new ImageModelInfo(
                        spec.id(),
                        spec.displayName(),
                        PROVIDER_ID,
                        LOCAL,
                        spec.defaultWidth(),
                        spec.defaultHeight(),
                        spec.defaultSteps(),
                        spec.defaultGuidance(),
                        spec.supportsNegativePrompt(),
                        spec.supportedEditModes(),
                        isModelInstalled(spec, merged),
                        spec.license(),
                        spec.notes()
                ))
                .toList();
    }

    public boolean hasAnyInstalledModel(Map<String, String> providerSettings) {
        return findFirstInstalledModel(providerSettings, null).isPresent();
    }

    public Optional<SdCppModelSpec> findFirstInstalledModel(
            Map<String, String> providerSettings,
            ImageEditMode requiredEditMode
    ) {
        Map<String, String> merged = mergeSettings(providerSettings);
        if (resolveExecutable(merged).isEmpty()) {
            return Optional.empty();
        }
        for (SdCppModelSpec spec : CATALOG) {
            if (requiredEditMode != null && !spec.supportedEditModes().contains(requiredEditMode)) {
                continue;
            }
            if (areComponentsPresent(spec, merged)) {
                return Optional.of(spec);
            }
        }
        return Optional.empty();
    }

    public boolean isModelInstalled(SdCppModelSpec spec, Map<String, String> providerSettings) {
        Map<String, String> merged = mergeSettings(providerSettings);
        return resolveExecutable(merged).isPresent() && areComponentsPresent(spec, merged);
    }

    @Override
    public ImageGenerationOutput generate(ImageGenerateRequest request, Map<String, String> providerSettings) {
        Map<String, String> merged = mergeSettings(providerSettings);
        SdCppModelSpec spec = resolveModelSpec(request.modelId(), null, merged);
        ValidatedGenerateParams params = ImageRequestValidator.validateGenerate(
                request,
                spec.defaultWidth(),
                spec.defaultHeight(),
                spec.defaultSteps(),
                spec.defaultGuidance()
        );
        return executeSdCpp(spec, params, null, merged);
    }

    @Override
    public ImageGenerationOutput edit(
            ImageEditRequest request,
            byte[] inputImagePng,
            byte[] maskImagePng,
            Map<String, String> providerSettings
    ) {
        Map<String, String> merged = mergeSettings(providerSettings);
        SdCppModelSpec spec = resolveModelSpec(request.modelId(), request.mode(), merged);
        ValidatedEditParams editParams = ImageRequestValidator.validateEdit(
                request,
                inputImagePng,
                maskImagePng,
                spec.defaultWidth(),
                spec.defaultHeight(),
                spec.defaultSteps(),
                spec.defaultGuidance()
        );
        if (!spec.supportedEditModes().contains(editParams.mode())) {
            throw new IllegalArgumentException(
                    "Model '" + spec.id() + "' does not support edit mode " + editParams.mode()
                            + " (supported: " + spec.supportedEditModes() + ")");
        }
        ValidatedGenerateParams genParams = new ValidatedGenerateParams(
                editParams.prompt(),
                editParams.negativePrompt(),
                editParams.width(),
                editParams.height(),
                editParams.steps(),
                editParams.guidanceScale(),
                editParams.effectiveSeed()
        );
        return executeSdCpp(spec, genParams, editParams, merged);
    }

    private ImageGenerationOutput executeSdCpp(
            SdCppModelSpec spec,
            ValidatedGenerateParams params,
            ValidatedEditParams editParams,
            Map<String, String> settings
    ) {
        Path exe = resolveExecutable(settings).orElseThrow(() -> new IllegalStateException(
                "stable-diffusion.cpp executable (sd-cli) is not installed. "
                        + "Install sd-cli and model weights under ~/.khayalia/models/image or ~/.image-gen/models "
                        + "(or configure '" + SETTING_SD_CLI_PATH + "' / '" + SETTING_MODELS_DIR
                        + "' in provider settings), or select the built-in 'local-sketch' provider or "
                        + "'external-http-image' provider."));
        List<Path> candidateDirs = candidateModelDirs(settings);
        List<Path> missing = missingComponents(spec, candidateDirs);
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "Model '" + spec.id() + "' weights are not installed locally. Missing: " + missing
                            + ". Place weights under ~/.khayalia/models/image or ~/.image-gen/models "
                            + "(or configure '" + SETTING_MODELS_DIR + "'), or select 'local-sketch' or "
                            + "'external-http-image'.");
        }

        long startedNanos = System.nanoTime();
        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("khayalia-sdcpp-");
            Path promptFile = workDir.resolve("prompt.txt");
            Path negativeFile = workDir.resolve("negative.txt");
            Path outputFile = workDir.resolve("output.png");

            Files.writeString(promptFile, params.prompt() + spec.promptSuffix(), StandardCharsets.UTF_8);
            Files.writeString(negativeFile, params.negativePrompt(), StandardCharsets.UTF_8);

            List<String> args = buildGenerateArguments(
                    spec,
                    params,
                    promptFile,
                    negativeFile,
                    outputFile,
                    c -> resolveComponentPath(c, candidateDirs)
            );

            BufferedImage resizedInput = null;
            BufferedImage resizedMask = null;
            if (editParams != null) {
                Path inputFile = workDir.resolve("input.png");
                resizedInput = editParams.mode() == ImageEditMode.INSTRUCTION
                        ? editParams.inputImage()
                        : ImageUtils.resize(editParams.inputImage(), params.width(), params.height(), false);
                ImageIO.write(resizedInput, "png", inputFile.toFile());

                Path maskFile = null;
                if (editParams.mode() == ImageEditMode.INPAINT) {
                    maskFile = workDir.resolve("mask.png");
                    resizedMask = ImageUtils.resize(editParams.maskImage(), params.width(), params.height(), true);
                    ImageIO.write(resizedMask, "png", maskFile.toFile());
                }
                args.addAll(buildEditArguments(editParams.mode(), inputFile, maskFile, editParams.strength()));
            }

            runProcessLocked(exe, args, outputFile, settings);

            BufferedImage result = ImageIO.read(outputFile.toFile());
            if (result == null) {
                throw new IllegalStateException("stable-diffusion.cpp wrote an unreadable output image");
            }
            if (editParams != null && (result.getWidth() != params.width() || result.getHeight() != params.height())) {
                throw new IllegalStateException(
                        "Editing output dimensions (" + result.getWidth() + "x" + result.getHeight()
                                + ") do not match requested dimensions (" + params.width() + "x" + params.height() + ")");
            }
            if (editParams != null && editParams.mode() == ImageEditMode.INPAINT) {
                result = ImageUtils.blendInpainting(resizedInput, result, resizedMask);
            }

            byte[] pngBytes = ImageUtils.encodePng(result);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            return new ImageGenerationOutput(
                    PROVIDER_ID,
                    spec.id(),
                    "image/png",
                    result.getWidth(),
                    result.getHeight(),
                    params.effectiveSeed(),
                    elapsedMillis,
                    pngBytes,
                    "Generated locally via stable-diffusion.cpp (" + spec.displayName() + ")"
            );
        } catch (IOException e) {
            throw new IllegalStateException("Local sd-cli execution failed: " + e.getMessage(), e);
        } finally {
            if (workDir != null) {
                try {
                    deleteRecursively(workDir);
                } catch (IOException e) {
                    LOG.warn("Could not remove temporary sd-cli directory {}", workDir, e);
                }
            }
        }
    }

    /** Builds {@code sd-cli} generation CLI arguments (without the executable path). */
    public static List<String> buildGenerateArguments(
            SdCppModelSpec model,
            ValidatedGenerateParams params,
            Path promptFile,
            Path negativeFile,
            Path outputFile,
            Function<ModelComponent, Path> componentResolver
    ) {
        List<String> args = new ArrayList<>();
        for (ModelComponent component : model.components()) {
            Path resolved = componentResolver.apply(component).toAbsolutePath();
            args.add(component.role().flag());
            args.add(component.role() == ComponentRole.LORA
                    ? resolved.getParent().toString()
                    : resolved.toString());
        }
        args.addAll(model.extraArgs());
        args.add("--prompt-file");
        args.add(promptFile.toAbsolutePath().toString());
        if (model.supportsNegativePrompt() && !params.negativePrompt().isBlank()) {
            args.add("--negative-prompt-file");
            args.add(negativeFile.toAbsolutePath().toString());
        }
        double cfgScale = model.supportsGuidance() ? params.guidanceScale() : 1.0;
        args.addAll(List.of(
                "-W", Integer.toString(params.width()),
                "-H", Integer.toString(params.height()),
                "--steps", Integer.toString(params.steps()),
                "--cfg-scale", String.format(Locale.ROOT, "%.2f", cfgScale),
                "-s", Long.toString(params.effectiveSeed())
        ));
        if (model.sampler() != null && !model.sampler().isBlank()) {
            args.add("--sampling-method");
            args.add(model.sampler());
        }
        args.add("-o");
        args.add(outputFile.toAbsolutePath().toString());
        return args;
    }

    /** Builds {@code sd-cli} editing CLI arguments for IMG2IMG, INPAINT, or INSTRUCTION mode. */
    public static List<String> buildEditArguments(
            ImageEditMode mode,
            Path inputFile,
            Path maskFile,
            double strength
    ) {
        List<String> args = new ArrayList<>();
        if (mode == ImageEditMode.INSTRUCTION) {
            args.add("--ref-image");
            args.add(inputFile.toAbsolutePath().toString());
        } else {
            args.add("--init-img");
            args.add(inputFile.toAbsolutePath().toString());
            args.add("--strength");
            args.add(String.format(Locale.ROOT, "%.3f", strength));
            if (mode == ImageEditMode.INPAINT && maskFile != null) {
                args.add("--mask");
                args.add(maskFile.toAbsolutePath().toString());
            }
        }
        return args;
    }

    private void runProcessLocked(
            Path exe,
            List<String> arguments,
            Path outputFile,
            Map<String, String> settings
    ) throws IOException {
        synchronized (runLock) {
            List<String> command = new ArrayList<>();
            command.add(exe.toAbsolutePath().toString());
            String backend = settings.get(SETTING_BACKEND);
            if (backend != null && !backend.isBlank()) {
                command.add("--backend");
                command.add(backend.strip());
            }
            command.addAll(arguments);

            LOG.info("Running sd-cli: {}", String.join(" ", command));
            ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
            pb.directory(outputFile.toAbsolutePath().getParent().toFile());
            addLibraryPath(pb.environment(), exe.toAbsolutePath().getParent());

            Process process = pb.start();
            List<String> tailLines = Collections.synchronizedList(new ArrayList<>());
            Thread reader = new Thread(() -> collectOutput(process.getInputStream(), tailLines), "khayalia-sd-cli");
            reader.setDaemon(true);
            reader.start();

            long timeoutSeconds = parseLong(settings.get(SETTING_TIMEOUT_SECONDS), DEFAULT_TIMEOUT_SECONDS);
            try {
                boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
                if (!finished) {
                    destroyProcess(process);
                    throw new IllegalStateException("stable-diffusion.cpp timed out after " + timeoutSeconds + "s");
                }
                reader.join(2000);
            } catch (InterruptedException e) {
                destroyProcess(process);
                Thread.currentThread().interrupt();
                throw new IllegalStateException("stable-diffusion.cpp execution interrupted", e);
            }

            int exitCode = process.exitValue();
            if (exitCode != 0 || !Files.isRegularFile(outputFile)) {
                String summary = String.join(" | ", tailLines);
                throw new IllegalStateException(
                        "stable-diffusion.cpp failed (exit " + exitCode + ")"
                                + (summary.isBlank() ? "" : ": " + summary));
            }
        }
    }

    private static void collectOutput(InputStream stream, List<String> tailLines) {
        try (Reader in = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            StringBuilder line = new StringBuilder();
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\r' || c == '\n') {
                    if (!line.isEmpty()) {
                        String text = line.toString().strip();
                        LOG.debug("sd-cli: {}", text);
                        if (!text.isEmpty()) {
                            tailLines.add(text);
                            if (tailLines.size() > 8) {
                                tailLines.remove(0);
                            }
                        }
                        line.setLength(0);
                    }
                } else {
                    line.append((char) c);
                }
            }
        } catch (IOException e) {
            LOG.debug("sd-cli stream closed", e);
        }
    }

    private static void destroyProcess(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private SdCppModelSpec resolveModelSpec(
            String requestedModelId,
            ImageEditMode requiredEditMode,
            Map<String, String> settings
    ) {
        if (requestedModelId != null && !requestedModelId.isBlank()) {
            return findSpec(requestedModelId).orElseThrow(() ->
                    new IllegalArgumentException("Unknown local-sdcpp model: " + requestedModelId));
        }
        return findFirstInstalledModel(settings, requiredEditMode)
                .orElseGet(() -> requiredEditMode == ImageEditMode.INSTRUCTION
                        ? CATALOG_BY_ID.get("flux2-klein-4b")
                        : (requiredEditMode != null ? CATALOG_BY_ID.get("sd15-lcm") : CATALOG.get(0)));
    }

    public Optional<Path> resolveExecutable(Map<String, String> providerSettings) {
        Map<String, String> merged = mergeSettings(providerSettings);
        String configured = merged.get(SETTING_SD_CLI_PATH);
        if (configured != null && !configured.isBlank()) {
            Path p = Paths.get(configured.strip());
            return Files.isRegularFile(p) ? Optional.of(p) : Optional.empty();
        }
        String configuredModelsDir = merged.get(SETTING_MODELS_DIR);
        if (configuredModelsDir == null || configuredModelsDir.isBlank()) {
            for (String prop : List.of("khayalia.sdcpp.path", "imagegen.sdcpp.path")) {
                String value = System.getProperty(prop);
                if (value != null && !value.isBlank()) {
                    Path p = Paths.get(value.strip());
                    if (Files.isRegularFile(p)) {
                        return Optional.of(p);
                    }
                }
            }
        }
        String exeName = isWindows() ? "sd-cli.exe" : "sd-cli";
        for (Path root : candidateModelDirs(merged)) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            Path direct = root.resolve(exeName);
            if (Files.isRegularFile(direct)) {
                return Optional.of(direct);
            }
            Path inBin = root.resolve("bin").resolve(exeName);
            if (Files.isRegularFile(inBin)) {
                return Optional.of(inBin);
            }
            try (var stream = Files.list(root)) {
                Optional<Path> found = stream
                        .filter(Files::isDirectory)
                        .filter(d -> d.getFileName().toString().startsWith("sd-cpp-"))
                        .map(d -> d.resolve(exeName))
                        .filter(Files::isRegularFile)
                        .findFirst();
                if (found.isPresent()) {
                    return found;
                }
            } catch (IOException e) {
                LOG.debug("Could not scan directory {} for sd-cli", root, e);
            }
        }
        return Optional.empty();
    }

    public List<Path> candidateModelDirs(Map<String, String> providerSettings) {
        Map<String, String> merged = mergeSettings(providerSettings);
        String configured = merged.get(SETTING_MODELS_DIR);
        if (configured != null && !configured.isBlank()) {
            return List.of(Paths.get(configured.strip()));
        }
        String home = System.getProperty("user.home", ".");
        return List.of(
                Paths.get(home, ".khayalia", "models", "image"),
                Paths.get(home, ".image-gen", "models")
        );
    }

    public static Path componentCachePath(Path modelsRoot, ModelComponent component) {
        Path path = modelsRoot.resolve(HF_CACHE_DIR).resolve(component.repo().replace("/", "--"));
        for (String part : component.path().split("/")) {
            path = path.resolve(part);
        }
        return path;
    }

    private Path resolveComponentPath(ModelComponent component, List<Path> candidateDirs) {
        for (Path dir : candidateDirs) {
            Path p = componentCachePath(dir, component);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return componentCachePath(candidateDirs.get(0), component);
    }

    private boolean areComponentsPresent(SdCppModelSpec spec, Map<String, String> settings) {
        return missingComponents(spec, candidateModelDirs(settings)).isEmpty();
    }

    private List<Path> missingComponents(SdCppModelSpec spec, List<Path> candidateDirs) {
        List<Path> missing = new ArrayList<>();
        for (ModelComponent c : spec.components()) {
            Path resolved = resolveComponentPath(c, candidateDirs);
            if (!Files.isRegularFile(resolved)) {
                missing.add(resolved);
            }
        }
        return missing;
    }

    private Map<String, String> mergeSettings(Map<String, String> providerSettings) {
        if ((providerSettings == null || providerSettings.isEmpty()) && defaultSettings.isEmpty()) {
            return Map.of();
        }
        Map<String, String> merged = new LinkedHashMap<>(defaultSettings);
        if (providerSettings != null) {
            merged.putAll(providerSettings);
        }
        return merged;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    private static void addLibraryPath(Map<String, String> environment, Path dir) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows") || dir == null) {
            return;
        }
        String variable = (os.startsWith("mac") || os.startsWith("darwin"))
                ? "DYLD_LIBRARY_PATH"
                : "LD_LIBRARY_PATH";
        String existing = environment.get(variable);
        environment.put(variable, existing == null || existing.isBlank()
                ? dir.toString()
                : dir + File.pathSeparator + existing);
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            long parsed = Long.parseLong(value.strip());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (var walk = Files.walk(path)) {
            List<Path> paths = walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }
}
