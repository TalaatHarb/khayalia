package net.talaatharb.khayalia.desktop;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import net.talaatharb.khayalia.desktop.audio.DesktopAudioRecorder;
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
}
