package net.talaatharb.khayalia.media.audio;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Mono PCM audio held as normalized floats in [-1, 1]. */
public record AudioClip(float[] samples, int sampleRate) {

    public AudioClip {
        Objects.requireNonNull(samples, "samples");
        if (sampleRate <= 0) {
            throw new IllegalArgumentException("Sample rate must be positive: " + sampleRate);
        }
    }

    public double durationSeconds() {
        return samples.length / (double) sampleRate;
    }

    public boolean isEmpty() {
        return samples.length == 0;
    }

    /** Returns this clip at the requested sample rate using linear resampling only when needed. */
    public AudioClip atSampleRate(int targetRate) {
        return targetRate == sampleRate ? this : WavIO.resampleLinear(this, targetRate);
    }

    /** Returns at most {@code seconds} of audio from the start of the clip. */
    public AudioClip truncate(double seconds) {
        if (seconds < 0) {
            throw new IllegalArgumentException("Truncate duration must be non-negative: " + seconds);
        }
        int max = (int) Math.min(samples.length, Math.round(seconds * sampleRate));
        if (max == samples.length) {
            return this;
        }
        float[] copy = new float[max];
        System.arraycopy(samples, 0, copy, 0, max);
        return new AudioClip(copy, sampleRate);
    }

    /** Root-mean-square energy across all samples. */
    public double rms() {
        if (samples.length == 0) {
            return 0.0;
        }
        double sumSq = 0.0;
        for (float sample : samples) {
            sumSq += (double) sample * sample;
        }
        return Math.sqrt(sumSq / samples.length);
    }

    /** Peak absolute amplitude in [0, +inf). */
    public float peakAmplitude() {
        float peak = 0f;
        for (float sample : samples) {
            float abs = Math.abs(sample);
            if (abs > peak) {
                peak = abs;
            }
        }
        return peak;
    }

    /** Joins clips (resampled to {@code sampleRate}) with optional silence between consecutive parts. */
    public static AudioClip concat(int sampleRate, double silenceSeconds, List<AudioClip> parts) {
        Objects.requireNonNull(parts, "parts");
        if (sampleRate <= 0) {
            throw new IllegalArgumentException("Sample rate must be positive: " + sampleRate);
        }
        int silence = (int) Math.max(0, Math.round(silenceSeconds * sampleRate));
        List<float[]> converted = new ArrayList<>(parts.size());
        int total = 0;
        for (int i = 0; i < parts.size(); i++) {
            float[] part = parts.get(i).atSampleRate(sampleRate).samples();
            converted.add(part);
            total += part.length + (i > 0 ? silence : 0);
        }
        float[] out = new float[total];
        int offset = 0;
        for (int i = 0; i < converted.size(); i++) {
            if (i > 0) {
                offset += silence;
            }
            float[] part = converted.get(i);
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return new AudioClip(out, sampleRate);
    }
}
