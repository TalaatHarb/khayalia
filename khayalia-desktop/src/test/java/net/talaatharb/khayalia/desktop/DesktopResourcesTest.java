package net.talaatharb.khayalia.desktop;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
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
}
