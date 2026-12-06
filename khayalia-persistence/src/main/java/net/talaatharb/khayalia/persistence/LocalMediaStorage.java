package net.talaatharb.khayalia.persistence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Managed local filesystem storage for media artifacts, previews, and portable project packages.
 */
public class LocalMediaStorage {
    private final Path dataRoot;

    public LocalMediaStorage(Path dataRoot) {
        this.dataRoot = dataRoot.toAbsolutePath().normalize();
    }

    public Path dataRoot() {
        return dataRoot;
    }

    public record StoredFile(String relativePath, String sha256, long byteSize) {}

    public StoredFile storeAssetFile(UUID projectId, UUID assetId, int versionNumber, String fileName, byte[] data) {
        try {
            String safeName = sanitizeFileName(fileName);
            Path relative = Path.of("projects", projectId.toString(), "assets",
                    assetId.toString(), "v" + versionNumber + "-" + safeName);
            Path target = resolveSafe(relative);
            Files.createDirectories(target.getParent());
            Files.write(target, data);
            return new StoredFile(relative.toString().replace('\\', '/'), sha256(data), data.length);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to store asset file " + fileName, e);
        }
    }

    public byte[] readFile(String relativePath) {
        try {
            Path target = resolveSafe(Path.of(relativePath));
            return Files.readAllBytes(target);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read stored file " + relativePath, e);
        }
    }

    public boolean exists(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(resolveSafe(Path.of(relativePath)));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public Path resolvePath(String relativePath) {
        return resolveSafe(Path.of(relativePath));
    }

    public Path exportDirectory(UUID projectId) {
        Path dir = resolveSafe(Path.of("projects", projectId.toString(), "exports"));
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to create export directory", e);
        }
        return dir;
    }

    public StoredFile writeExportZip(UUID projectId, String manifestJson, java.util.Map<String, String> assetRelativePaths) {
        try {
            Path exportsDir = exportDirectory(projectId);
            String zipName = "khayalia-project-" + projectId + ".zip";
            Path zipPath = exportsDir.resolve(zipName);
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipPath))) {
                zos.putNextEntry(new ZipEntry("manifest.json"));
                zos.write(manifestJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zos.closeEntry();
                for (var entry : assetRelativePaths.entrySet()) {
                    if (exists(entry.getValue())) {
                        zos.putNextEntry(new ZipEntry("assets/" + entry.getKey()));
                        zos.write(readFile(entry.getValue()));
                        zos.closeEntry();
                    }
                }
            }
            byte[] zipBytes = Files.readAllBytes(zipPath);
            String rel = dataRoot.relativize(zipPath).toString().replace('\\', '/');
            return new StoredFile(rel, sha256(zipBytes), zipBytes.length);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to export project archive", e);
        }
    }

    public static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Path resolveSafe(Path relative) {
        Path resolved = dataRoot.resolve(relative).normalize();
        if (!resolved.startsWith(dataRoot)) {
            throw new IllegalArgumentException("Path escapes workspace root: " + relative);
        }
        return resolved;
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.isBlank()) {
            return "artifact.bin";
        }
        String base = Path.of(name).getFileName().toString();
        return base.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
