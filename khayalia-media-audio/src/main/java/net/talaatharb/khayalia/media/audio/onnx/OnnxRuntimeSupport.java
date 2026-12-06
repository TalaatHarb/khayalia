package net.talaatharb.khayalia.media.audio.onnx;

import java.nio.file.Path;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/** Shared ONNX Runtime CPU session helpers for in-process audio neural inference. */
public final class OnnxRuntimeSupport {

    private OnnxRuntimeSupport() {
    }

    public static OrtEnvironment env() {
        return OrtEnvironment.getEnvironment();
    }

    public static OrtSession openCpu(Path model) throws OrtException {
        return openCpu(model, OrtSession.SessionOptions.OptLevel.ALL_OPT);
    }

    public static OrtSession openCpu(Path model, OrtSession.SessionOptions.OptLevel level) throws OrtException {
        OrtEnvironment env = env();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setOptimizationLevel(level);
            options.setIntraOpNumThreads(Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors())));
            return env.createSession(model.toString(), options);
        }
    }

    public static void closeQuietly(AutoCloseable... closeables) {
        if (closeables == null) {
            return;
        }
        for (AutoCloseable closeable : closeables) {
            if (closeable != null) {
                try {
                    closeable.close();
                } catch (Exception ignored) {
                    // Best-effort cleanup.
                }
            }
        }
    }
}
