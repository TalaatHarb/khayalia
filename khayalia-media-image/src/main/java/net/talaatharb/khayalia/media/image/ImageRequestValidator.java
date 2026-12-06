package net.talaatharb.khayalia.media.image;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.Objects;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;

/** Validates and normalizes image generation and editing requests. */
public final class ImageRequestValidator {
    public static final int SIZE_MULTIPLE = 64;
    public static final int MIN_SIZE = 64;
    public static final int MAX_SIZE = 2048;
    public static final int DEFAULT_SIZE = 512;
    public static final int DEFAULT_STEPS = 8;
    public static final double DEFAULT_GUIDANCE = 1.0;
    public static final double DEFAULT_INSTRUCTION_STRENGTH = 0.75;
    public static final long MAX_PIXELS = 16_000_000L;

    private static final SecureRandom RANDOM = new SecureRandom();

    private ImageRequestValidator() {}

    public record ValidatedGenerateParams(
            String prompt,
            String negativePrompt,
            int width,
            int height,
            int steps,
            double guidanceScale,
            long effectiveSeed
    ) {}

    public record ValidatedEditParams(
            String prompt,
            String negativePrompt,
            ImageEditMode mode,
            int width,
            int height,
            int steps,
            double guidanceScale,
            long effectiveSeed,
            double strength,
            BufferedImage inputImage,
            BufferedImage maskImage
    ) {}

    public static ValidatedGenerateParams validateGenerate(ImageGenerateRequest request) {
        return validateGenerate(request, DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_STEPS, DEFAULT_GUIDANCE);
    }

    public static ValidatedGenerateParams validateGenerate(
            ImageGenerateRequest request,
            int defaultWidth,
            int defaultHeight,
            int defaultSteps,
            double defaultGuidance
    ) {
        Objects.requireNonNull(request, "Image generation request is required");
        String prompt = validatePrompt(request.prompt());
        String negativePrompt = request.negativePrompt() == null ? "" : request.negativePrompt().strip();
        int width = resolveDimension(request.width(), defaultWidth > 0 ? defaultWidth : DEFAULT_SIZE, "width");
        int height = resolveDimension(request.height(), defaultHeight > 0 ? defaultHeight : DEFAULT_SIZE, "height");
        validateMaxPixels(width, height, "Requested output image");
        int steps = resolveSteps(request.steps(), defaultSteps > 0 ? defaultSteps : DEFAULT_STEPS);
        double guidanceScale = resolveGuidance(request.guidanceScale(), defaultGuidance);
        long effectiveSeed = resolveSeed(request.seed());
        return new ValidatedGenerateParams(prompt, negativePrompt, width, height, steps, guidanceScale, effectiveSeed);
    }

    public static ValidatedEditParams validateEdit(
            ImageEditRequest request,
            byte[] inputImagePng,
            byte[] maskImagePng
    ) {
        return validateEdit(request, inputImagePng, maskImagePng, DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_STEPS,
                DEFAULT_GUIDANCE);
    }

    public static ValidatedEditParams validateEdit(
            ImageEditRequest request,
            byte[] inputImagePng,
            byte[] maskImagePng,
            int defaultWidth,
            int defaultHeight,
            int defaultSteps,
            double defaultGuidance
    ) {
        Objects.requireNonNull(request, "Image edit request is required");
        String prompt = validatePrompt(request.prompt());
        String negativePrompt = request.negativePrompt() == null ? "" : request.negativePrompt().strip();
        ImageEditMode mode = request.mode();
        if (mode == null || mode == ImageEditMode.NONE) {
            throw new IllegalArgumentException("A valid edit mode (IMG2IMG, INPAINT, or INSTRUCTION) is required");
        }

        BufferedImage inputImage = ImageUtils.decodeImage(inputImagePng, "Input image");
        validateMaxPixels(inputImage.getWidth(), inputImage.getHeight(), "Input image");

        BufferedImage maskImage = null;
        if (mode == ImageEditMode.INPAINT) {
            maskImage = ImageUtils.decodeImage(maskImagePng, "Inpainting mask");
            validateMaxPixels(maskImage.getWidth(), maskImage.getHeight(), "Inpainting mask");
            if (maskImage.getWidth() != inputImage.getWidth() || maskImage.getHeight() != inputImage.getHeight()) {
                throw new IllegalArgumentException(
                        "Inpainting mask dimensions (" + maskImage.getWidth() + "x" + maskImage.getHeight()
                                + ") must match input image dimensions ("
                                + inputImage.getWidth() + "x" + inputImage.getHeight() + ")");
            }
        }

        int fallbackWidth = defaultWidth > 0 ? defaultWidth : DEFAULT_SIZE;
        int fallbackHeight = defaultHeight > 0 ? defaultHeight : DEFAULT_SIZE;
        int width = resolveDimension(request.width(), fallbackWidth, "width");
        int height = resolveDimension(request.height(), fallbackHeight, "height");
        validateMaxPixels(width, height, "Requested output image");

        int steps = resolveSteps(request.steps(), defaultSteps > 0 ? defaultSteps : DEFAULT_STEPS);
        double guidanceScale = resolveGuidance(request.guidanceScale(), defaultGuidance);
        long effectiveSeed = resolveSeed(request.seed());
        double strength = validateStrength(request.strength(), mode);

        return new ValidatedEditParams(
                prompt,
                negativePrompt,
                mode,
                width,
                height,
                steps,
                guidanceScale,
                effectiveSeed,
                strength,
                inputImage,
                maskImage
        );
    }

    public static String validatePrompt(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("Prompt must not be blank");
        }
        return prompt.strip();
    }

    public static int resolveDimension(int value, int defaultValue, String name) {
        int resolved = value <= 0 ? defaultValue : value;
        if (resolved < MIN_SIZE || resolved > MAX_SIZE || resolved % SIZE_MULTIPLE != 0) {
            throw new IllegalArgumentException(
                    "Image " + name + " must be a multiple of " + SIZE_MULTIPLE
                            + " between " + MIN_SIZE + " and " + MAX_SIZE + " (got " + resolved + ")");
        }
        return resolved;
    }

    public static int resolveSteps(int steps, int defaultSteps) {
        if (steps == 0) {
            return Math.max(1, defaultSteps);
        }
        if (steps < 1) {
            throw new IllegalArgumentException("Steps must be at least 1 (got " + steps + ")");
        }
        return steps;
    }

    public static double resolveGuidance(double guidanceScale, double defaultGuidance) {
        if (!Double.isFinite(guidanceScale) || guidanceScale < 0.0) {
            throw new IllegalArgumentException("Guidance scale must be finite and >= 0 (got " + guidanceScale + ")");
        }
        if (guidanceScale == 0.0 && defaultGuidance > 0.0) {
            return defaultGuidance;
        }
        return guidanceScale;
    }

    public static long resolveSeed(long seed) {
        return seed < 0 ? RANDOM.nextInt(Integer.MAX_VALUE) : seed;
    }

    public static double validateStrength(double strength, ImageEditMode mode) {
        if (mode == ImageEditMode.INSTRUCTION && strength == 0.0) {
            return DEFAULT_INSTRUCTION_STRENGTH;
        }
        if (!Double.isFinite(strength) || strength <= 0.0 || strength > 1.0) {
            throw new IllegalArgumentException("Edit strength must be > 0 and <= 1 (got " + strength + ")");
        }
        return strength;
    }

    public static void validateMaxPixels(int width, int height, String label) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException(label + " dimensions must be positive");
        }
        if ((long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException(
                    label + " (" + width + "x" + height + ") exceeds the 16 megapixel limit");
        }
    }
}
