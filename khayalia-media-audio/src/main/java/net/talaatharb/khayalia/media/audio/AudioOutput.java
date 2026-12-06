package net.talaatharb.khayalia.media.audio;

import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;

/** Generated or transformed audio output returned by an {@link AudioProvider}. */
public record AudioOutput(
        String providerId,
        String modelId,
        AudioTaskType taskType,
        String mimeType,
        int sampleRate,
        double durationSeconds,
        long elapsedMillis,
        byte[] wavBytes,
        String notes
) {
}
