package net.talaatharb.khayalia.desktop.audio;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;

/**
 * Captures mono 16-bit PCM microphone audio and encodes a 16 kHz RIFF WAV payload suitable for Whisper / Whistle STT.
 * Modeled directly on {@code TalaatHarb/stt-tts}'s {@code AudioRecorder}.
 */
public final class DesktopAudioRecorder {
    private static final float[] RATES = {16000f, 48000f, 44100f};
    public static final int TARGET_SAMPLE_RATE = 16000;

    private TargetDataLine line;
    private Thread worker;
    private ByteArrayOutputStream buffer;
    private int sampleRate;
    private volatile double level;

    public synchronized boolean isRecording() {
        return line != null;
    }

    /** Most recent peak amplitude in [0, 1] for a live dictation meter. */
    public double level() {
        return level;
    }

    public synchronized void start() throws LineUnavailableException {
        if (line != null) {
            throw new IllegalStateException("Microphone is already recording");
        }
        LineUnavailableException failure = null;
        for (float rate : RATES) {
            AudioFormat format = new AudioFormat(rate, 16, 1, true, false);
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) {
                continue;
            }
            try {
                TargetDataLine candidate = (TargetDataLine) AudioSystem.getLine(info);
                candidate.open(format);
                candidate.start();
                line = candidate;
                sampleRate = (int) rate;
                break;
            } catch (LineUnavailableException e) {
                failure = e;
            }
        }
        if (line == null) {
            throw failure != null ? failure : new LineUnavailableException("No microphone input device is available");
        }
        buffer = new ByteArrayOutputStream();
        TargetDataLine active = line;
        ByteArrayOutputStream sink = buffer;
        worker = new Thread(() -> capture(active, sink), "khayalia-dictation-recorder");
        worker.setDaemon(true);
        worker.start();
    }

    private void capture(TargetDataLine active, ByteArrayOutputStream sink) {
        byte[] chunk = new byte[4096];
        while (active.isOpen()) {
            int read = active.read(chunk, 0, chunk.length);
            if (read <= 0) {
                if (!active.isActive()) {
                    break;
                }
                continue;
            }
            synchronized (sink) {
                sink.write(chunk, 0, read);
            }
            ByteBuffer samples = ByteBuffer.wrap(chunk, 0, read).order(ByteOrder.LITTLE_ENDIAN);
            int peak = 0;
            while (samples.remaining() >= 2) {
                peak = Math.max(peak, Math.abs((int) samples.getShort()));
            }
            level = peak / 32768.0;
        }
    }

    /** Stops recording and returns 16 kHz mono 16-bit PCM RIFF WAV bytes, or an empty array if nothing was captured. */
    public synchronized byte[] stopAsWav() {
        if (line == null) {
            return new byte[0];
        }
        line.stop();
        line.close();
        try {
            if (worker != null) {
                worker.join(2000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        byte[] raw;
        synchronized (buffer) {
            raw = buffer.toByteArray();
        }
        int capturedRate = sampleRate;
        line = null;
        worker = null;
        buffer = null;
        level = 0;

        if (raw.length < 4) {
            return new byte[0];
        }
        short[] samples = bytesToShorts(raw);
        short[] resampled = capturedRate == TARGET_SAMPLE_RATE
                ? samples
                : resampleLinear(samples, capturedRate, TARGET_SAMPLE_RATE);
        return encodeMono16BitWav(resampled, TARGET_SAMPLE_RATE);
    }

    public synchronized void cancel() {
        if (line != null) {
            stopAsWav();
        }
    }

    private static short[] bytesToShorts(byte[] pcm) {
        ByteBuffer buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        short[] out = new short[pcm.length / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = buf.getShort();
        }
        return out;
    }

    public static short[] resampleLinear(short[] src, int fromRate, int toRate) {
        if (src.length == 0 || fromRate <= 0 || toRate <= 0 || fromRate == toRate) {
            return src;
        }
        int outLen = Math.max(1, (int) Math.round((double) src.length * toRate / fromRate));
        short[] out = new short[outLen];
        double ratio = (double) fromRate / toRate;
        for (int i = 0; i < outLen; i++) {
            double pos = i * ratio;
            int idx = (int) pos;
            double frac = pos - idx;
            short s0 = src[Math.min(idx, src.length - 1)];
            short s1 = src[Math.min(idx + 1, src.length - 1)];
            int interp = (int) Math.round(s0 + (s1 - s0) * frac);
            out[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, interp));
        }
        return out;
    }

    public static byte[] encodeMono16BitWav(short[] samples, int rate) {
        int dataBytes = samples.length * 2;
        ByteBuffer wav = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        wav.putInt(36 + dataBytes);
        wav.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        wav.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        wav.putInt(16);
        wav.putShort((short) 1); // PCM
        wav.putShort((short) 1); // mono
        wav.putInt(rate);
        wav.putInt(rate * 2);
        wav.putShort((short) 2);
        wav.putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII));
        wav.putInt(dataBytes);
        for (short s : samples) {
            wav.putShort(s);
        }
        return wav.array();
    }
}
