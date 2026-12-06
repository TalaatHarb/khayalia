package net.talaatharb.khayalia.media.audio;

import java.util.List;
import java.util.Map;

import net.talaatharb.khayalia.dto.MediaDtos.AudioModelInfo;
import net.talaatharb.khayalia.dto.MediaDtos.MusicGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.TtsRequest;
import net.talaatharb.khayalia.dto.MediaDtos.VoiceCloneRequest;

/** Provider abstraction for local or external audio generation, cloning, and transcription backends. */
public interface AudioProvider {

    String providerId();

    String displayName();

    /** Either {@code "LOCAL"} or {@code "EXTERNAL"}. */
    String locality();

    List<AudioModelInfo> listModels();

    AudioOutput synthesizeSpeech(TtsRequest request, Map<String, String> providerSettings);

    AudioOutput cloneVoice(VoiceCloneRequest request, byte[] referenceWavBytes, Map<String, String> providerSettings);

    AudioOutput generateMusicOrSfx(MusicGenerateRequest request, Map<String, String> providerSettings);

    SttResultDto transcribe(SttRequest request, byte[] audioBytes, Map<String, String> providerSettings);
}
