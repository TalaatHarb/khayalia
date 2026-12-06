package net.talaatharb.khayalia.media.image;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint;
import java.awt.Polygon;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;
import net.talaatharb.khayalia.media.image.ImageRequestValidator.ValidatedEditParams;
import net.talaatharb.khayalia.media.image.ImageRequestValidator.ValidatedGenerateParams;

/**
 * Always-available, zero-download local Java2D storyboard and concept sketch renderer.
 * Produces deterministic, prompt-reactive PNG artwork and supports IMG2IMG, INPAINT, and INSTRUCTION edits.
 */
public class LocalStoryboardSketchProvider implements ImageProvider {
    public static final String PROVIDER_ID = "local-sketch";
    public static final String MODEL_CINEMATIC = "storyboard-cinematic";
    public static final String MODEL_NOIR = "concept-noir";

    public static final Color KHAYALIA_NAVY = new Color(0x07, 0x15, 0x2F);
    public static final Color KHAYALIA_GOLD = new Color(0xE9, 0xB6, 0x6D);

    private static final List<ImageEditMode> ALL_EDIT_MODES = List.of(
            ImageEditMode.IMG2IMG,
            ImageEditMode.INPAINT,
            ImageEditMode.INSTRUCTION
    );

    private static final List<ImageModelInfo> MODELS = List.of(
            new ImageModelInfo(
                    MODEL_CINEMATIC,
                    "Storyboard Cinematic (Built-in)",
                    PROVIDER_ID,
                    LOCAL,
                    768, 448, 4, 1.0,
                    true,
                    ALL_EDIT_MODES,
                    true,
                    "Apache-2.0",
                    "Deterministic Java2D cinematic storyboard renderer with Midnight Navy & Luminous Gold framing guides."
            ),
            new ImageModelInfo(
                    MODEL_NOIR,
                    "Concept Noir (Built-in)",
                    PROVIDER_ID,
                    LOCAL,
                    512, 512, 4, 1.0,
                    true,
                    ALL_EDIT_MODES,
                    true,
                    "Apache-2.0",
                    "Deterministic Java2D high-contrast noir concept frame renderer with zero external downloads."
            )
    );

    private record Palette(Color skyTop, Color skyMid, Color skyHorizon, Color accent, Color silhouetteFar,
            Color silhouetteMid, Color silhouetteNear) {}

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String displayName() {
        return "Local Storyboard & Concept Renderer (Built-in)";
    }

    @Override
    public String locality() {
        return LOCAL;
    }

    @Override
    public List<ImageModelInfo> listModels() {
        return MODELS;
    }

    @Override
    public ImageGenerationOutput generate(ImageGenerateRequest request, Map<String, String> providerSettings) {
        long started = System.nanoTime();
        ImageModelInfo model = resolveModel(request.modelId());
        ValidatedGenerateParams params = ImageRequestValidator.validateGenerate(
                request,
                model.defaultWidth(),
                model.defaultHeight(),
                model.defaultSteps(),
                model.defaultGuidance()
        );
        BufferedImage rendered = renderStoryboardFrame(
                params.prompt(),
                model.id(),
                params.width(),
                params.height(),
                params.effectiveSeed(),
                true
        );
        byte[] pngBytes = ImageUtils.encodePng(rendered);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        return new ImageGenerationOutput(
                PROVIDER_ID,
                model.id(),
                "image/png",
                rendered.getWidth(),
                rendered.getHeight(),
                params.effectiveSeed(),
                elapsedMillis,
                pngBytes,
                "Rendered procedurally via built-in Java2D storyboard engine"
        );
    }

    @Override
    public ImageGenerationOutput edit(
            ImageEditRequest request,
            byte[] inputImagePng,
            byte[] maskImagePng,
            Map<String, String> providerSettings
    ) {
        long started = System.nanoTime();
        ImageModelInfo model = resolveModel(request.modelId());
        ValidatedEditParams params = ImageRequestValidator.validateEdit(
                request,
                inputImagePng,
                maskImagePng,
                model.defaultWidth(),
                model.defaultHeight(),
                model.defaultSteps(),
                model.defaultGuidance()
        );

        BufferedImage resizedInput = ImageUtils.resize(params.inputImage(), params.width(), params.height(), false);
        BufferedImage output = switch (params.mode()) {
            case IMG2IMG -> applyImg2Img(resizedInput, model.id(), params);
            case INPAINT -> applyInpaint(resizedInput, params, model.id());
            case INSTRUCTION -> applyInstruction(resizedInput, params);
            case NONE -> throw new IllegalArgumentException("Edit mode NONE is not valid for edit()");
        };

        byte[] pngBytes = ImageUtils.encodePng(output);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        return new ImageGenerationOutput(
                PROVIDER_ID,
                model.id(),
                "image/png",
                output.getWidth(),
                output.getHeight(),
                params.effectiveSeed(),
                elapsedMillis,
                pngBytes,
                "Edited via built-in Java2D storyboard engine (" + params.mode() + ")"
        );
    }

    private ImageModelInfo resolveModel(String requestedModelId) {
        if (requestedModelId == null || requestedModelId.isBlank()) {
            return MODELS.get(0);
        }
        String trimmed = requestedModelId.strip();
        for (ImageModelInfo info : MODELS) {
            if (info.id().equals(trimmed)) {
                return info;
            }
        }
        throw new IllegalArgumentException("Unknown local-sketch model: " + requestedModelId);
    }

    private BufferedImage applyImg2Img(BufferedImage input, String modelId, ValidatedEditParams params) {
        BufferedImage stylized = renderStoryboardFrame(
                params.prompt(),
                modelId,
                params.width(),
                params.height(),
                params.effectiveSeed(),
                false
        );
        int w = params.width();
        int h = params.height();
        double strength = params.strength();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int src = input.getRGB(x, y);
                int dst = stylized.getRGB(x, y);

                // Subtle pencil contour accent from local input luminance gradient
                int right = input.getRGB(Math.min(w - 1, x + 1), y);
                int down = input.getRGB(x, Math.min(h - 1, y + 1));
                int edge = Math.abs(luminance(src) - luminance(right)) + Math.abs(luminance(src) - luminance(down));
                double edgeDarken = 1.0 - Math.min(0.35, (edge / 255.0) * 0.45 * strength);

                int r = clampByte(((1.0 - strength) * ((src >> 16) & 255) + strength * ((dst >> 16) & 255)) * edgeDarken);
                int g = clampByte(((1.0 - strength) * ((src >> 8) & 255) + strength * ((dst >> 8) & 255)) * edgeDarken);
                int b = clampByte(((1.0 - strength) * (src & 255) + strength * (dst & 255)) * edgeDarken);
                out.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        return out;
    }

    private BufferedImage applyInpaint(BufferedImage resizedInput, ValidatedEditParams params, String modelId) {
        BufferedImage resizedMask = ImageUtils.resize(params.maskImage(), params.width(), params.height(), true);
        BufferedImage generated = renderStoryboardFrame(
                params.prompt(),
                modelId,
                params.width(),
                params.height(),
                params.effectiveSeed(),
                false
        );
        // Modulate replacement inside the masked area by strength when strength < 1.0
        BufferedImage candidate = params.strength() >= 0.999
                ? generated
                : blendUniform(resizedInput, generated, params.strength());
        return ImageUtils.blendInpainting(resizedInput, candidate, resizedMask);
    }

    private BufferedImage applyInstruction(BufferedImage input, ValidatedEditParams params) {
        int w = input.getWidth();
        int h = input.getHeight();
        String lower = params.prompt().toLowerCase(Locale.ROOT);
        double s = params.strength();
        Random rng = deterministicRandom(params.prompt(), params.effectiveSeed());

        boolean monochrome = containsAny(lower, "noir", "monochrome", "black and white", "grayscale", "b&w");
        boolean sepia = containsAny(lower, "sepia", "vintage", "retro", "aged");
        boolean warm = containsAny(lower, "warm", "golden", "sunset", "amber", "fire", "orange");
        boolean cool = containsAny(lower, "cool", "cold", "blue", "night", "moon", "cyberpunk", "neon", "cyan");
        boolean bright = containsAny(lower, "bright", "lighter", "daylight", "expose", "luminous");
        boolean dark = containsAny(lower, "dark", "moody", "shadow", "dim", "noir");
        boolean contrast = containsAny(lower, "contrast", "dramatic", "punch", "cinematic", "noir");
        boolean vignette = containsAny(lower, "vignette", "cinematic", "noir", "moody", "dramatic", "frame");
        boolean letterbox = containsAny(lower, "letterbox", "widescreen", "cinema", "crop");

        boolean anyExplicit = monochrome || sepia || warm || cool || bright || dark || contrast || vignette || letterbox;
        double seedTintR = anyExplicit ? 0.0 : (rng.nextDouble() - 0.5) * 38.0;
        double seedTintG = anyExplicit ? 0.0 : (rng.nextDouble() - 0.5) * 28.0;
        double seedTintB = anyExplicit ? 0.0 : (rng.nextDouble() - 0.5) * 38.0;

        double cx = w / 2.0;
        double cy = h / 2.0;
        double maxDist = Math.hypot(cx, cy);

        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = input.getRGB(x, y);
                double r = (rgb >> 16) & 255;
                double g = (rgb >> 8) & 255;
                double b = rgb & 255;

                double tr = r;
                double tg = g;
                double tb = b;

                if (monochrome) {
                    double luma = 0.299 * tr + 0.587 * tg + 0.114 * tb;
                    tr = luma;
                    tg = luma;
                    tb = luma;
                } else if (sepia) {
                    double sr = 0.393 * tr + 0.769 * tg + 0.189 * tb;
                    double sg = 0.349 * tr + 0.686 * tg + 0.168 * tb;
                    double sb = 0.272 * tr + 0.534 * tg + 0.131 * tb;
                    tr = sr;
                    tg = sg;
                    tb = sb;
                }

                if (warm) {
                    tr += 34;
                    tg += 12;
                    tb -= 24;
                }
                if (cool) {
                    tr -= 20;
                    tg += 6;
                    tb += 36;
                }
                if (bright) {
                    tr += 32;
                    tg += 32;
                    tb += 32;
                }
                if (dark) {
                    tr *= 0.74;
                    tg *= 0.74;
                    tb *= monochrome ? 0.74 : 0.78;
                }
                if (contrast) {
                    double factor = 1.28;
                    tr = (tr - 128.0) * factor + 128.0;
                    tg = (tg - 128.0) * factor + 128.0;
                    tb = (tb - 128.0) * factor + 128.0;
                }
                if (!anyExplicit) {
                    tr = (tr - 128.0) * 1.12 + 128.0 + seedTintR;
                    tg = (tg - 128.0) * 1.12 + 128.0 + seedTintG;
                    tb = (tb - 128.0) * 1.12 + 128.0 + seedTintB;
                }

                if (vignette || !anyExplicit) {
                    double normDist = Math.hypot(x - cx, y - cy) / Math.max(1.0, maxDist);
                    double vig = 1.0 - (vignette ? 0.52 : 0.24) * normDist * normDist;
                    tr *= vig;
                    tg *= vig;
                    tb *= vig;
                }

                int nr = clampByte(r * (1.0 - s) + clamp(tr, 0, 255) * s);
                int ng = clampByte(g * (1.0 - s) + clamp(tg, 0, 255) * s);
                int nb = clampByte(b * (1.0 - s) + clamp(tb, 0, 255) * s);
                out.setRGB(x, y, (nr << 16) | (ng << 8) | nb);
            }
        }

        if (letterbox && h >= 128) {
            Graphics2D g2 = out.createGraphics();
            try {
                int bar = Math.max(8, (int) Math.round(h * 0.11 * s));
                g2.setColor(KHAYALIA_NAVY);
                g2.fillRect(0, 0, w, bar);
                g2.fillRect(0, h - bar, w, bar);
                g2.setColor(withAlpha(KHAYALIA_GOLD, 190));
                g2.drawLine(0, bar, w, bar);
                g2.drawLine(0, h - bar, w, h - bar);
            } finally {
                g2.dispose();
            }
        }
        return out;
    }

    private BufferedImage renderStoryboardFrame(
            String prompt,
            String modelId,
            int width,
            int height,
            long seed,
            boolean includeOverlays
    ) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

            Random rng = deterministicRandom(prompt, seed);
            String lower = prompt.toLowerCase(Locale.ROOT);
            boolean noir = MODEL_NOIR.equals(modelId);
            Palette palette = choosePalette(modelId, lower, rng);

            // 1. Atmospheric sky gradient
            float[] stops = {0.0f, 0.55f, 1.0f};
            Color[] skyColors = {palette.skyTop(), palette.skyMid(), palette.skyHorizon()};
            g.setPaint(new LinearGradientPaint(0, 0, 0, height, stops, skyColors));
            g.fillRect(0, 0, width, height);

            // 2. Celestial orb / volumetric glow
            float orbX = (float) (width * (0.22 + rng.nextDouble() * 0.56));
            float orbY = (float) (height * (0.18 + rng.nextDouble() * 0.30));
            float orbRadius = Math.max(width, height) * (0.24f + rng.nextFloat() * 0.18f);
            RadialGradientPaint glow = new RadialGradientPaint(
                    new Point2D.Float(orbX, orbY),
                    orbRadius,
                    new float[] {0.0f, 0.35f, 1.0f},
                    new Color[] {
                            withAlpha(palette.accent(), 220),
                            withAlpha(palette.accent(), 90),
                            withAlpha(palette.accent(), 0)
                    },
                    MultipleGradientPaint.CycleMethod.NO_CYCLE
            );
            g.setPaint(glow);
            g.fill(new Ellipse2D.Float(orbX - orbRadius, orbY - orbRadius, orbRadius * 2, orbRadius * 2));

            // 3. Stars / atmospheric motes
            int particleCount = Math.max(18, (width * height) / 4500);
            for (int i = 0; i < particleCount; i++) {
                int px = rng.nextInt(width);
                int py = rng.nextInt((int) (height * 0.68));
                int size = rng.nextInt(10) == 0 ? 3 : (rng.nextInt(3) == 0 ? 2 : 1);
                int alpha = 60 + rng.nextInt(150);
                g.setColor(withAlpha(Color.WHITE, alpha));
                g.fillOval(px, py, size, size);
            }

            // 4. Dramatic diagonal light shafts
            for (int i = 0; i < 3; i++) {
                int sx = (int) (orbX + (rng.nextDouble() - 0.5) * width * 0.25);
                int spread = Math.max(24, width / 7);
                Polygon shaft = new Polygon(
                        new int[] {sx - spread / 4, sx + spread / 4, sx + spread * 2, sx - spread},
                        new int[] {0, 0, height, height},
                        4
                );
                g.setColor(withAlpha(palette.accent(), 18 + rng.nextInt(18)));
                g.fillPolygon(shaft);
            }

            // 5. Layered cinematic silhouettes inspired by prompt keywords
            if (containsAny(lower, "city", "cyberpunk", "street", "urban", "neon", "building", "skyline", "metropolis")) {
                drawSkyline(g, width, height, palette, rng);
            } else if (containsAny(lower, "ocean", "sea", "water", "beach", "ship", "harbor", "wave")) {
                drawSeascape(g, width, height, palette, orbX, rng);
            } else {
                drawMountainLandscape(g, width, height, palette, rng);
            }

            // 6. Focal foreground silhouette / character or monolith accent
            drawFocalAccent(g, width, height, palette, lower, rng);

            if (includeOverlays) {
                drawFramingGuides(g, width, height, noir);
                if (width >= 192 && height >= 192) {
                    drawCaptionChrome(g, width, height, modelId, seed, prompt);
                }
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    private static void drawMountainLandscape(Graphics2D g, int w, int h, Palette p, Random rng) {
        drawRidgeLayer(g, w, h, (int) (h * 0.56), (int) (h * 0.14), p.silhouetteFar(), rng, 10);
        drawRidgeLayer(g, w, h, (int) (h * 0.67), (int) (h * 0.12), p.silhouetteMid(), rng, 14);
        drawRidgeLayer(g, w, h, (int) (h * 0.79), (int) (h * 0.09), p.silhouetteNear(), rng, 18);
    }

    private static void drawRidgeLayer(
            Graphics2D g, int w, int h, int baseY, int variance, Color color, Random rng, int segments
    ) {
        int[] xs = new int[segments + 3];
        int[] ys = new int[segments + 3];
        for (int i = 0; i <= segments; i++) {
            xs[i] = (int) Math.round((double) i * w / segments);
            double wave = Math.sin(i * 0.8 + rng.nextDouble() * 0.6) * variance * 0.5;
            ys[i] = Math.max(0, Math.min(h, (int) Math.round(baseY + wave + (rng.nextDouble() - 0.5) * variance)));
        }
        xs[segments + 1] = w;
        ys[segments + 1] = h;
        xs[segments + 2] = 0;
        ys[segments + 2] = h;
        g.setColor(color);
        g.fillPolygon(xs, ys, segments + 3);
    }

    private static void drawSkyline(Graphics2D g, int w, int h, Palette p, Random rng) {
        drawBuildingRow(g, w, h, (int) (h * 0.45), (int) (h * 0.72), p.silhouetteFar(), p.accent(), rng, false);
        drawBuildingRow(g, w, h, (int) (h * 0.55), (int) (h * 0.84), p.silhouetteMid(), p.accent(), rng, true);
        g.setColor(p.silhouetteNear());
        g.fillRect(0, (int) (h * 0.84), w, h - (int) (h * 0.84));
    }

    private static void drawBuildingRow(
            Graphics2D g, int w, int h, int minTop, int maxTop, Color body, Color windowColor, Random rng, boolean lit
    ) {
        int x = 0;
        while (x < w) {
            int bw = Math.max(14, w / 22 + rng.nextInt(Math.max(8, w / 14)));
            int top = minTop + rng.nextInt(Math.max(1, maxTop - minTop));
            g.setColor(body);
            g.fillRect(x, top, bw - 2, h - top);
            if (lit && bw >= 16) {
                g.setColor(withAlpha(windowColor, 150));
                for (int wy = top + 6; wy < h - 24; wy += 9) {
                    for (int wx = x + 4; wx < x + bw - 6; wx += 7) {
                        if (rng.nextInt(3) == 0) {
                            g.fillRect(wx, wy, 3, 4);
                        }
                    }
                }
            }
            x += bw;
        }
    }

    private static void drawSeascape(Graphics2D g, int w, int h, Palette p, float orbX, Random rng) {
        int horizon = (int) (h * 0.62);
        drawRidgeLayer(g, w, h, horizon, (int) (h * 0.06), p.silhouetteFar(), rng, 8);
        g.setPaint(new GradientPaint(0, horizon, p.silhouetteMid(), 0, h, p.silhouetteNear()));
        g.fillRect(0, horizon, w, h - horizon);

        // Shimmering water reflections
        for (int y = horizon + 4; y < h - 8; y += 6) {
            float progress = (float) (y - horizon) / Math.max(1, h - horizon);
            int halfSpan = Math.max(6, (int) ((1.0 - progress * 0.6) * w * 0.16 + rng.nextInt(14)));
            int alpha = Math.max(25, (int) ((1.0 - progress) * 180));
            g.setColor(withAlpha(p.accent(), alpha));
            g.fillRoundRect((int) orbX - halfSpan, y, halfSpan * 2, 2, 2, 2);
        }
    }

    private static void drawFocalAccent(Graphics2D g, int w, int h, Palette p, String lower, Random rng) {
        int focalX = (int) (w * (0.35 + rng.nextDouble() * 0.30));
        int baseY = (int) (h * 0.84);
        g.setColor(p.silhouetteNear());
        if (containsAny(lower, "character", "hero", "person", "warrior", "figure", "knight", "silhouette", "detective")) {
            int figH = Math.max(20, h / 5);
            int headR = Math.max(4, figH / 5);
            g.fillOval(focalX - headR, baseY - figH, headR * 2, headR * 2);
            Polygon cloak = new Polygon(
                    new int[] {focalX - headR * 2, focalX + headR * 2, focalX + headR * 3, focalX - headR * 3},
                    new int[] {baseY - figH + headR * 2, baseY - figH + headR * 2, baseY, baseY},
                    4
            );
            g.fillPolygon(cloak);
        } else if (containsAny(lower, "castle", "tower", "temple", "monolith", "spaceship", "portal")) {
            int towerW = Math.max(14, w / 14);
            int towerH = Math.max(24, h / 4);
            g.fillRect(focalX - towerW / 2, baseY - towerH, towerW, towerH);
            Polygon spire = new Polygon(
                    new int[] {focalX - towerW / 2 - 4, focalX, focalX + towerW / 2 + 4},
                    new int[] {baseY - towerH, baseY - towerH - towerW, baseY - towerH},
                    3
            );
            g.fillPolygon(spire);
        }
    }

    private static void drawFramingGuides(Graphics2D g, int w, int h, boolean noir) {
        // Subtle cinematic letterbox edge trim in Khayalia Midnight Navy (#07152F) & Luminous Gold (#E9B66D)
        int topBar = Math.max(4, h / 24);
        int bottomBar = Math.max(4, h / 24);
        g.setColor(KHAYALIA_NAVY);
        g.fillRect(0, 0, w, topBar);
        g.fillRect(0, h - bottomBar, w, bottomBar);

        Color guideColor = noir ? withAlpha(KHAYALIA_GOLD, 165) : withAlpha(KHAYALIA_GOLD, 210);
        g.setStroke(new BasicStroke(1.0f));
        g.setColor(withAlpha(KHAYALIA_GOLD, 115));
        g.drawLine(0, topBar, w, topBar);
        g.drawLine(0, h - bottomBar, w, h - bottomBar);

        // Rule-of-thirds subtle hairlines
        g.setColor(withAlpha(KHAYALIA_GOLD, 48));
        g.drawLine(w / 3, topBar, w / 3, h - bottomBar);
        g.drawLine((2 * w) / 3, topBar, (2 * w) / 3, h - bottomBar);
        g.drawLine(0, h / 3, w, h / 3);
        g.drawLine(0, (2 * h) / 3, w, (2 * h) / 3);

        // Safe-action frame crop marks in Luminous Gold
        int marginX = Math.max(8, w / 28);
        int marginY = Math.max(topBar + 6, h / 16);
        int mark = Math.max(8, Math.min(w, h) / 18);
        g.setColor(guideColor);
        g.setStroke(new BasicStroke(1.5f));
        // Top-left
        g.drawLine(marginX, marginY, marginX + mark, marginY);
        g.drawLine(marginX, marginY, marginX, marginY + mark);
        // Top-right
        g.drawLine(w - marginX - mark, marginY, w - marginX, marginY);
        g.drawLine(w - marginX, marginY, w - marginX, marginY + mark);
        // Bottom-left
        g.drawLine(marginX, h - marginY, marginX + mark, h - marginY);
        g.drawLine(marginX, h - marginY - mark, marginX, h - marginY);
        // Bottom-right
        g.drawLine(w - marginX - mark, h - marginY, w - marginX, h - marginY);
        g.drawLine(w - marginX, h - marginY - mark, w - marginX, h - marginY);
    }

    private static void drawCaptionChrome(Graphics2D g, int w, int h, String modelId, long seed, String prompt) {
        int pad = Math.max(10, w / 36);
        int headerH = Math.max(24, h / 15);
        g.setColor(KHAYALIA_NAVY);
        g.fillRect(0, 0, w, headerH);
        g.setColor(withAlpha(KHAYALIA_GOLD, 180));
        g.setStroke(new BasicStroke(1.0f));
        g.drawLine(0, headerH, w, headerH);

        Font headerFont = new Font(Font.SANS_SERIF, Font.BOLD, Math.max(10, Math.min(13, w / 42)));
        g.setFont(headerFont);
        g.setColor(KHAYALIA_GOLD);
        String headerText = "KHAYALIA STORYBOARD  |  " + modelId + "  |  SEED " + seed;
        FontMetrics hfm = g.getFontMetrics();
        g.drawString(headerText, pad, (headerH + hfm.getAscent() - hfm.getDescent()) / 2);

        // Bottom wrapped prompt caption in Midnight Navy bar with Gold top rule
        Font bodyFont = new Font(Font.SANS_SERIF, Font.PLAIN, Math.max(11, Math.min(14, w / 38)));
        g.setFont(bodyFont);
        FontMetrics bfm = g.getFontMetrics();
        List<String> lines = wrapText(prompt, bfm, w - pad * 2, 2);
        int lineH = bfm.getHeight();
        int footerH = lines.size() * lineH + pad;
        g.setColor(KHAYALIA_NAVY);
        g.fillRect(0, h - footerH, w, footerH);
        g.setColor(withAlpha(KHAYALIA_GOLD, 180));
        g.drawLine(0, h - footerH, w, h - footerH);

        g.setColor(new Color(248, 244, 236));
        int y = h - footerH + pad / 2 + bfm.getAscent();
        for (String line : lines) {
            g.drawString(line, pad, y);
            y += lineH;
        }
    }

    private static List<String> wrapText(String text, FontMetrics fm, int maxWidth, int maxLines) {
        String[] words = text.strip().split("\\s+");
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : words) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (fm.stringWidth(candidate) <= maxWidth) {
                current.setLength(0);
                current.append(candidate);
            } else {
                if (!current.isEmpty()) {
                    lines.add(current.toString());
                    if (lines.size() == maxLines) {
                        return ellipsizeLast(lines, fm, maxWidth);
                    }
                }
                current.setLength(0);
                current.append(word);
            }
        }
        if (!current.isEmpty() && lines.size() < maxLines) {
            lines.add(current.toString());
        }
        return lines;
    }

    private static List<String> ellipsizeLast(List<String> lines, FontMetrics fm, int maxWidth) {
        int last = lines.size() - 1;
        String text = lines.get(last);
        while (text.length() > 3 && fm.stringWidth(text + "...") > maxWidth) {
            text = text.substring(0, text.length() - 1);
        }
        lines.set(last, text + "...");
        return lines;
    }

    private static Palette choosePalette(String modelId, String lower, Random rng) {
        if (MODEL_NOIR.equals(modelId)) {
            int lift = rng.nextInt(18);
            return new Palette(
                    KHAYALIA_NAVY,
                    new Color(24 + lift, 32 + lift, 48 + lift),
                    new Color(108 + lift, 114 + lift, 126 + lift),
                    KHAYALIA_GOLD,
                    new Color(34, 40, 52),
                    new Color(18, 24, 36),
                    new Color(7, 13, 26)
            );
        }
        if (containsAny(lower, "cyberpunk", "neon", "sci-fi", "futuristic", "synthwave")) {
            return new Palette(
                    new Color(18, 12, 46), new Color(68, 22, 92), new Color(196, 52, 134),
                    new Color(72, 242, 255),
                    new Color(44, 18, 72), new Color(26, 12, 48), new Color(12, 8, 24)
            );
        }
        if (containsAny(lower, "sunset", "desert", "fire", "golden", "dusk", "amber", "volcano")) {
            return new Palette(
                    new Color(42, 20, 48), new Color(166, 62, 54), new Color(246, 168, 74),
                    KHAYALIA_GOLD,
                    new Color(98, 42, 46), new Color(58, 24, 34), new Color(26, 12, 20)
            );
        }
        if (containsAny(lower, "forest", "jungle", "nature", "emerald", "woods", "meadow", "swamp")) {
            return new Palette(
                    new Color(18, 46, 54), new Color(46, 102, 96), new Color(148, 198, 168),
                    new Color(224, 248, 194),
                    new Color(34, 72, 66), new Color(22, 48, 44), new Color(12, 26, 24)
            );
        }
        if (containsAny(lower, "night", "noir", "space", "dark", "moon", "midnight", "horror")) {
            return new Palette(
                    KHAYALIA_NAVY, new Color(20, 38, 74), new Color(62, 86, 128),
                    KHAYALIA_GOLD,
                    new Color(26, 38, 64), new Color(15, 24, 44), new Color(7, 15, 32)
            );
        }
        if (containsAny(lower, "snow", "ice", "winter", "arctic", "glacier", "frost")) {
            return new Palette(
                    new Color(34, 62, 98), new Color(102, 148, 194), new Color(214, 234, 248),
                    new Color(255, 252, 244),
                    new Color(88, 116, 150), new Color(52, 74, 104), new Color(24, 38, 58)
            );
        }
        // Signature Khayalia Midnight Navy (#07152F) & Luminous Gold (#E9B66D) cinematic palette with seed variance
        int rShift = rng.nextInt(26) - 10;
        int gShift = rng.nextInt(22) - 8;
        int bShift = rng.nextInt(26) - 10;
        return new Palette(
                KHAYALIA_NAVY,
                new Color(clampByte(22 + rShift), clampByte(48 + gShift), clampByte(94 + bShift)),
                new Color(clampByte(178 + rShift), clampByte(132 + gShift), clampByte(96 + bShift)),
                KHAYALIA_GOLD,
                new Color(clampByte(30 + rShift / 2), clampByte(48 + gShift / 2), clampByte(82 + bShift / 2)),
                new Color(16, 29, 58),
                KHAYALIA_NAVY
        );
    }

    private static BufferedImage blendUniform(BufferedImage a, BufferedImage b, double alphaB) {
        int w = a.getWidth();
        int h = a.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int ca = a.getRGB(x, y);
                int cb = b.getRGB(x, y);
                int r = clampByte(((ca >> 16) & 255) * (1.0 - alphaB) + ((cb >> 16) & 255) * alphaB);
                int g = clampByte(((ca >> 8) & 255) * (1.0 - alphaB) + ((cb >> 8) & 255) * alphaB);
                int bl = clampByte((ca & 255) * (1.0 - alphaB) + (cb & 255) * alphaB);
                out.setRGB(x, y, (r << 16) | (g << 8) | bl);
            }
        }
        return out;
    }

    private static Random deterministicRandom(String prompt, long seed) {
        long mixed = seed * 6364136223846793005L + 1442695040888963407L;
        for (int i = 0; i < prompt.length(); i++) {
            mixed = mixed * 31L + prompt.charAt(i);
        }
        return new Random(mixed);
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static Color withAlpha(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), Math.max(0, Math.min(255, alpha)));
    }

    private static int luminance(int rgb) {
        return (int) Math.round(0.299 * ((rgb >> 16) & 255) + 0.587 * ((rgb >> 8) & 255) + 0.114 * (rgb & 255));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampByte(double value) {
        return (int) Math.round(clamp(value, 0.0, 255.0));
    }
}
