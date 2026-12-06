package net.talaatharb.khayalia.desktop;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import javax.xml.parsers.DocumentBuilderFactory;
import net.talaatharb.khayalia.desktop.audio.DesktopAudioRecorder;
import net.talaatharb.khayalia.desktop.tabs.AiSettingsTabController;
import net.talaatharb.khayalia.desktop.tabs.AudioStudioTabController;
import net.talaatharb.khayalia.desktop.tabs.StoryboardImageTabController;
import net.talaatharb.khayalia.dto.ApiDtos.CapabilitiesResponse;
import net.talaatharb.khayalia.dto.ApiDtos.ProviderCapability;
import net.talaatharb.khayalia.dto.MediaDtos.AudioModelInfo;
import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;
import org.junit.jupiter.api.Test;

class DesktopResourcesTest {
    private static final List<String> FXML_RESOURCES = List.of(
            "MainShell.fxml",
            "tabs/StoryTab.fxml",
            "tabs/ScenesShotsTab.fxml",
            "tabs/StoryboardImageTab.fxml",
            "tabs/AudioStudioTab.fxml",
            "tabs/AssetsTakesTab.fxml",
            "tabs/TimelineExportTab.fxml",
            "tabs/McpHubTab.fxml",
            "tabs/AiSettingsTab.fxml"
    );

    @Test
    void allFxmlCssAndBrandAssetsExistAndParse() throws Exception {
        var dbf = DocumentBuilderFactory.newInstance();
        for (String res : FXML_RESOURCES) {
            try (var in = MainShellController.class.getResourceAsStream(res)) {
                assertNotNull(in, "Missing FXML resource: " + res);
                var doc = dbf.newDocumentBuilder().parse(in);
                assertNotNull(doc.getDocumentElement(), "Invalid FXML XML: " + res);
            }
        }
        assertNotNull(MainShellController.class.getResource("khayalia.css"), "Missing khayalia.css");
        assertNotNull(MainShellController.class.getResource("img/Logo.png"), "Missing Logo.png");
        assertNotNull(MainShellController.class.getResource("img/SplashScreen.png"), "Missing SplashScreen.png");
    }

    @Test
    void localTokenProvisioningProducesAtLeast32Chars() {
        String token = LocalServer.ensureLocalToken();
        assertNotNull(token);
        assertTrue(token.length() >= 32, "Local API token must be at least 32 chars");
    }

    @Test
    void audioRecorderResamplesAndEncodesValid16kHzMonoWav() {
        int sourceRate = 48_000;
        int sourceSamples = sourceRate / 2; // 0.5s
        short[] sine = new short[sourceSamples];
        for (int i = 0; i < sourceSamples; i++) {
            sine[i] = (short) Math.round(12_000.0 * Math.sin(2.0 * Math.PI * 440.0 * i / sourceRate));
        }
        short[] resampled = DesktopAudioRecorder.resampleLinear(sine, sourceRate, DesktopAudioRecorder.TARGET_SAMPLE_RATE);
        assertEquals(8_000, resampled.length, "0.5s at 48 kHz should resample to 8000 samples at 16 kHz");

        byte[] wav = DesktopAudioRecorder.encodeMono16BitWav(resampled, DesktopAudioRecorder.TARGET_SAMPLE_RATE);
        assertEquals(44 + resampled.length * 2, wav.length);
        assertEquals("RIFF", new String(wav, 0, 4, StandardCharsets.US_ASCII));
        assertEquals("WAVE", new String(wav, 8, 4, StandardCharsets.US_ASCII));
        int sampleRateHeader = ByteBuffer.wrap(wav, 24, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        assertEquals(DesktopAudioRecorder.TARGET_SAMPLE_RATE, sampleRateHeader);
    }

    @Test
    void storyboardDefaultModelPrefersInstalledLocalSdCppBeforeLocalSketch() {
        ImageModelInfo sketch = new ImageModelInfo("storyboard-cinematic", "Sketch", "local-sketch", "LOCAL",
                768, 512, 4, 1.0, false, List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT, ImageEditMode.INSTRUCTION),
                true, "Apache-2.0", "");
        ImageModelInfo sd15Lcm = new ImageModelInfo("sd15-lcm", "SD 1.5 LCM", "local-sdcpp", "LOCAL",
                512, 512, 4, 1.0, false, List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT),
                true, "OpenRAIL-M", "");
        ImageModelInfo sdxs = new ImageModelInfo("sdxs-512", "SDXS", "local-sdcpp", "LOCAL",
                512, 512, 1, 1.0, false, List.of(),
                true, "OpenRAIL++", "");
        ImageModelInfo sdxsUninstalled = new ImageModelInfo("sdxs-512", "SDXS", "local-sdcpp", "LOCAL",
                512, 512, 1, 1.0, false, List.of(),
                false, "OpenRAIL++", "");

        assertEquals("sdxs-512", StoryboardImageTabController.chooseDefaultModel(List.of(sketch, sd15Lcm, sdxs))
                .map(ImageModelInfo::id).orElseThrow());
        assertEquals("sd15-lcm", StoryboardImageTabController.chooseDefaultModel(List.of(sketch, sdxsUninstalled, sd15Lcm))
                .map(ImageModelInfo::id).orElseThrow());
        assertEquals("storyboard-cinematic", StoryboardImageTabController.chooseDefaultModel(List.of(sketch, sdxsUninstalled))
                .map(ImageModelInfo::id).orElseThrow());
    }

    @Test
    void audioStudioSortsInstalledNeuralModelsBeforeBuiltInFallbacks() {
        AudioModelInfo synthTts = new AudioModelInfo("local-synth-tts", "Synth TTS", "local-audio", "LOCAL",
                AudioTaskType.TTS, List.of(), List.of("en"), true, "Apache-2.0", "");
        AudioModelInfo kokoro = new AudioModelInfo("kokoro-82m", "Kokoro", "local-audio", "LOCAL",
                AudioTaskType.TTS, List.of(), List.of("en"), true, "Apache-2.0", "");
        AudioModelInfo pocketTts = new AudioModelInfo("pocket-tts", "Pocket", "local-audio", "LOCAL",
                AudioTaskType.TTS, List.of(), List.of("en"), true, "MIT", "");
        AudioModelInfo uninstalledSupertonic = new AudioModelInfo("supertonic-3", "Supertonic", "local-audio", "LOCAL",
                AudioTaskType.TTS, List.of(), List.of("en"), false, "MIT", "");

        List<AudioModelInfo> sortedTts = AudioStudioTabController.sortModelsForDisplay(
                List.of(synthTts, uninstalledSupertonic, pocketTts, kokoro), false);
        assertEquals(List.of("kokoro-82m", "pocket-tts", "local-synth-tts", "supertonic-3"),
                sortedTts.stream().map(AudioModelInfo::id).toList());

        AudioModelInfo energyStt = new AudioModelInfo("local-energy-stt", "Energy", "local-audio", "LOCAL",
                AudioTaskType.STT, List.of(), List.of("en"), true, "Apache-2.0", "");
        AudioModelInfo whistleStt = new AudioModelInfo("whistle-stt", "Whistle", "local-audio", "LOCAL",
                AudioTaskType.STT, List.of(), List.of("en"), true, "Apache-2.0", "");
        List<AudioModelInfo> sortedStt = AudioStudioTabController.sortModelsForDisplay(
                List.of(energyStt, whistleStt), false);
        assertEquals("whistle-stt", sortedStt.get(0).id());
    }

    @Test
    void sttDictationDefaultsToAutoAndOllamaBadgeParsesCapabilities() {
        assertEquals("auto", StudioContext.SttDictationSettings.defaults().modelId());

        CapabilitiesResponse withOllama = new CapabilitiesResponse("Khayalia", "v1", "LOCAL", true, false,
                List.of(new ProviderCapability("ollama-local", "Ollama", "LOCAL", List.of("STORY_ASSIST"),
                        true, true, "qwen2.5:3b, lfm3-omni:latest", "Model-specific", "")),
                "");
        assertEquals(Optional.of("qwen2.5:3b"), AiSettingsTabController.extractDetectedOllamaModel(withOllama));

        CapabilitiesResponse withoutOllama = new CapabilitiesResponse("Khayalia", "v1", "LOCAL", true, false,
                List.of(new ProviderCapability("ollama-local", "Ollama", "LOCAL", List.of("STORY_ASSIST"),
                        false, false, "No local chat models detected", "Model-specific", "")),
                "");
        assertEquals(Optional.empty(), AiSettingsTabController.extractDetectedOllamaModel(withoutOllama));
    }
}
