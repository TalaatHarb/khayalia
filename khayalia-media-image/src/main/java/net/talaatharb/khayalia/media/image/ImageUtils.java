package net.talaatharb.khayalia.media.image;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Image encoding, decoding, resizing, and inpainting mask blending helpers. */
public final class ImageUtils {
    private ImageUtils() {}

    public static BufferedImage decodeImage(byte[] bytes, String label) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException(label + " is required");
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) {
                throw new IllegalArgumentException(label + " is not a valid readable image");
            }
            return image;
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not decode " + label + ": " + e.getMessage(), e);
        }
    }

    public static byte[] encodePng(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "png", out)) {
                throw new IllegalStateException("PNG image writer is unavailable");
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not encode PNG image: " + e.getMessage(), e);
        }
    }

    public static BufferedImage resize(BufferedImage image, int width, int height, boolean nearest) {
        if (image.getWidth() == width && image.getHeight() == height
                && image.getType() == BufferedImage.TYPE_INT_RGB) {
            return image;
        }
        BufferedImage resized = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    nearest ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                            : RenderingHints.VALUE_INTERPOLATION_BILINEAR
            );
            graphics.drawImage(image, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return resized;
    }

    /**
     * Preserves pixels outside the inpainting mask so unmasked regions remain identical to {@code original}.
     * White pixels in {@code mask} receive 100% of {@code generated}; black pixels retain 100% of {@code original}.
     */
    public static BufferedImage blendInpainting(BufferedImage original, BufferedImage generated, BufferedImage mask) {
        int width = generated.getWidth();
        int height = generated.getHeight();
        if (original.getWidth() != width || original.getHeight() != height
                || mask.getWidth() != width || mask.getHeight() != height) {
            throw new IllegalArgumentException("Inpainting images must have matching dimensions");
        }
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int m = mask.getRGB(x, y);
                int weight = (int) Math.round(
                        0.299 * ((m >> 16) & 255)
                                + 0.587 * ((m >> 8) & 255)
                                + 0.114 * (m & 255)
                );
                int source = original.getRGB(x, y);
                int target = generated.getRGB(x, y);
                int rgb = 0;
                for (int shift = 16; shift >= 0; shift -= 8) {
                    int value = ((((source >> shift) & 255) * (255 - weight))
                            + (((target >> shift) & 255) * weight) + 127) / 255;
                    rgb |= value << shift;
                }
                result.setRGB(x, y, rgb);
            }
        }
        return result;
    }
}
