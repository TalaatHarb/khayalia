package net.talaatharb.khayalia.desktop;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;

/**
 * Manages the default local-only khayalia-server lifecycle (modeled on expanse-design's LocalServer):
 * - Reuses an already-running local server if reachable.
 * - Otherwise auto-provisions a 64-char hex bearer token in ~/.khayalia/local-api-token and spawns khayalia-server.
 * - Extracts the embedded /local-server/khayalia-server.jar resource when launched from a release/portable package.
 * - Stops the child process cleanly when the desktop app closes.
 */
@Slf4j
public final class LocalServer implements AutoCloseable {
    public static final String DEFAULT_LOCAL_URL = "http://127.0.0.1:8780";
    private static final String EMBEDDED_SERVER_RESOURCE = "/local-server/khayalia-server.jar";

    private final String baseUrl;
    private final String apiToken;
    private final Process process;

    private LocalServer(String baseUrl, String apiToken, Process process) {
        this.baseUrl = baseUrl;
        this.apiToken = apiToken;
        this.process = process;
    }

    public static Path resolveDataDir() {
        String override = firstNonBlank(System.getProperty("khayalia.data-dir"),
                System.getenv("KHAYALIA_DATA_DIR"), "");
        return override.isBlank()
                ? Path.of(System.getProperty("user.home"), ".khayalia")
                : Path.of(override);
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String apiToken() {
        return apiToken;
    }

    public boolean isLocalManaged() {
        return process != null;
    }

    public static LocalServer connectOrStart(Consumer<String> statusCallback) {
        String configuredUrl = firstNonBlank(System.getProperty("khayalia.server.url"),
                System.getProperty("khayalia.server-url"),
                System.getenv("KHAYALIA_SERVER_URL"), DEFAULT_LOCAL_URL);
        String configuredToken = firstNonBlank(System.getProperty("khayalia.api.token"),
                System.getProperty("khayalia.api-token"),
                System.getenv("KHAYALIA_API_TOKEN"), "");

        URI uri = URI.create(configuredUrl);
        boolean isLoopback = isLoopbackHost(uri.getHost());

        if (!isLoopback) {
            if (configuredToken.isBlank()) {
                throw new IllegalStateException("KHAYALIA_API_TOKEN is required when connecting to remote server " + configuredUrl);
            }
            notify(statusCallback, "Connecting to remote studio server " + configuredUrl + "...");
            return new LocalServer(configuredUrl, configuredToken, null);
        }

        Path dataDir = resolveDataDir();
        Path logFile = dataDir.resolve("local-server.log");
        String token = configuredToken.isBlank() ? ensureLocalToken(dataDir) : configuredToken;
        if (isHealthy(configuredUrl)) {
            notify(statusCallback, "Connected to running local server at " + configuredUrl);
            return new LocalServer(configuredUrl, token, null);
        }

        Path serverJar = locateServerJar(dataDir);
        if (serverJar == null) {
            throw new IllegalStateException(
                    "Could not find khayalia-server JAR and no server is running at " + configuredUrl
                            + ". Run 'mvn package -Pbundle-local-server -DskipTests' first or start khayalia-server manually.");
        }

        int port = uri.getPort() > 0 ? uri.getPort() : 8780;
        notify(statusCallback, "Starting local Khayalia server on 127.0.0.1:" + port + "...");
        try {
            Files.createDirectories(dataDir);
            String javaBin = Path.of(System.getProperty("java.home"), "bin",
                    System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java").toString();

            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);
            cmd.add("-Dserver.address=127.0.0.1");
            cmd.add("-Dserver.port=" + port);
            cmd.add("-Dkhayalia.api-token=" + token);
            cmd.add("-Dkhayalia.data-dir=" + dataDir.toAbsolutePath());
            cmd.add("-jar");
            cmd.add(serverJar.toAbsolutePath().toString());

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.redirectOutput(logFile.toFile());
            Process proc = pb.start();

            long deadline = System.currentTimeMillis() + 45_000;
            while (System.currentTimeMillis() < deadline) {
                if (!proc.isAlive()) {
                    String tail = Files.exists(logFile) ? Files.readString(logFile) : "";
                    throw new IllegalStateException("Local khayalia-server exited early (code " + proc.exitValue()
                            + "). Check " + logFile + "\n" + tail.substring(Math.max(0, tail.length() - 800)));
                }
                if (isHealthy(configuredUrl)) {
                    notify(statusCallback, "Local Khayalia server ready on " + configuredUrl);
                    return new LocalServer(configuredUrl, token, proc);
                }
                Thread.sleep(350);
            }
            proc.destroyForcibly();
            throw new IllegalStateException("Timed out waiting for local server at " + configuredUrl + ". See " + logFile);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting local Khayalia server", e);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to launch local Khayalia server", e);
        }
    }

    public static String ensureLocalToken() {
        return ensureLocalToken(resolveDataDir());
    }

    public static String ensureLocalToken(Path dataDir) {
        Path tokenFile = dataDir.resolve("local-api-token");
        try {
            Files.createDirectories(dataDir);
            if (Files.exists(tokenFile)) {
                String existing = Files.readString(tokenFile, StandardCharsets.UTF_8).trim();
                if (existing.length() >= 32) {
                    return existing;
                }
            }
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            String token = HexFormat.of().formatHex(random);
            Files.writeString(tokenFile, token, StandardCharsets.UTF_8);
            return token;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to provision local API token at " + tokenFile, e);
        }
    }

    private static Path locateServerJar(Path dataDir) {
        String explicit = firstNonBlank(System.getProperty("khayalia.server.jar"),
                System.getenv("KHAYALIA_SERVER_JAR"), "");
        if (!explicit.isBlank() && Files.isRegularFile(Path.of(explicit))) {
            return Path.of(explicit);
        }
        Path cwd = Path.of("").toAbsolutePath();
        List<Path> candidates = List.of(
                cwd.resolve("khayalia-server").resolve("target"),
                cwd.resolve("..").resolve("khayalia-server").resolve("target"),
                cwd.resolve("khayalia-desktop").resolve("target").resolve("classes").resolve("local-server"),
                cwd.resolve("target").resolve("classes").resolve("local-server"),
                cwd.resolve("khayalia-desktop").resolve("target").resolve("bundled-server"),
                cwd.resolve("target").resolve("bundled-server"),
                cwd.resolve("bundled-server")
        );
        for (Path dir : candidates) {
            if (!Files.isDirectory(dir)) continue;
            try (var stream = Files.list(dir)) {
                var found = stream
                        .filter(p -> p.getFileName().toString().startsWith("khayalia-server"))
                        .filter(p -> p.getFileName().toString().endsWith(".jar"))
                        .filter(p -> !p.getFileName().toString().endsWith(".jar.original"))
                        .findFirst();
                if (found.isPresent()) {
                    return found.get();
                }
            } catch (IOException ignored) {
            }
        }
        try (InputStream embedded = LocalServer.class.getResourceAsStream(EMBEDDED_SERVER_RESOURCE)) {
            if (embedded != null) {
                Path cacheDir = dataDir.resolve("cache");
                Files.createDirectories(cacheDir);
                Path extracted = cacheDir.resolve("khayalia-server.jar");
                Files.copy(embedded, extracted, StandardCopyOption.REPLACE_EXISTING);
                return extracted;
            }
        } catch (IOException e) {
            log.warn("Could not extract embedded local server jar", e);
        }
        return null;
    }

    private static boolean isHealthy(String baseUrl) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/actuator/health"))
                    .timeout(Duration.ofSeconds(2)).GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return res.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isLoopbackHost(String host) {
        return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "::1".equals(host);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }

    private static void notify(Consumer<String> cb, String message) {
        log.info(message);
        if (cb != null) cb.accept(message);
    }

    @Override
    public void close() {
        if (process != null && process.isAlive()) {
            log.info("Stopping managed local khayalia-server process");
            process.destroy();
            try {
                if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }
    }
}
