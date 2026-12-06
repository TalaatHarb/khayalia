package net.talaatharb.khayalia.server;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.talaatharb.khayalia.connector.ConnectorConfiguration;
import net.talaatharb.khayalia.connector.ConnectorException;
import net.talaatharb.khayalia.connector.StudioClient;
import net.talaatharb.khayalia.dto.AiDtos.AiAssistRequest;
import net.talaatharb.khayalia.dto.AiDtos.ProposalDecisionRequest;
import net.talaatharb.khayalia.dto.ApiDtos.CreateProjectRequest;
import net.talaatharb.khayalia.dto.MediaDtos.*;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.dto.StoryDtos.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ServerContractTest {
    private static final String OWNER_TOKEN = "test-owner-token-1234567890abcdef1234567890";
    private static final String READ_TOKEN = "test-read-token-abcdef1234567890abcdef123456";

    @TempDir
    static Path tempDir;

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("khayalia.api-token", () -> OWNER_TOKEN);
        registry.add("khayalia.read-token", () -> READ_TOKEN);
        registry.add("khayalia.data-dir", () -> tempDir.toString());
        registry.add("khayalia.samples.seed", () -> "true");
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:khayalia_contract;DB_CLOSE_DELAY=-1");
    }

    private StudioClient client(String token) {
        return ConnectorConfiguration.studioClient("http://127.0.0.1:" + port, token);
    }

    @Test
    void fullVerticalSliceOverHttp() {
        // 1. Auth enforcement: bad token rejected with 401
        StudioClient badClient = client("wrong-token-12345678901234567890123456");
        var unauth = assertThrows(ConnectorException.class, badClient::capabilities);
        assertEquals(401, unauth.status());

        // Read-only token can read capabilities & projects, but cannot write (403)
        StudioClient reader = client(READ_TOKEN);
        var caps = reader.capabilities();
        assertEquals("Khayalia Studio", caps.applicationName());
        assertFalse(reader.listProjects().isEmpty(), "Sample project should be seeded");
        var forbidden = assertThrows(ConnectorException.class,
                () -> reader.createProject(new CreateProjectRequest("Denied", "desc", null)));
        assertEquals(403, forbidden.status());

        // 2. Owner client runs full vertical slice
        StudioClient owner = client(OWNER_TOKEN);
        var project = owner.createProject(new CreateProjectRequest(
                "Midnight Lantern", "Vertical slice test short film", null));
        assertNotNull(project.id());

        // Story Bible + Screenplay
        var bibleEntry = owner.createStoryBibleEntry(project.id(), new CreateStoryBibleEntryRequest(
                StoryBibleCategory.CHARACTER, "Nadia", "Midnight astronomer",
                "Carries a luminous brass lantern across the observatory dome.",
                List.of("protagonist"), Map.of("palette", "#07152F/#E9B66D"), null));
        assertEquals("Nadia", bibleEntry.name());

        var screenplay = owner.saveScreenplayRevision(project.id(), new SaveScreenplayRequest(
                "Midnight Lantern", "INT. OBSERVATORY - NIGHT\n\nNADIA lights the lantern.\n", "Draft 1", false));
        assertTrue(screenplay.currentRevision() >= 1);

        // Scene + Shot + Storyboard panel
        var scene = owner.createScene(project.id(), new CreateSceneRequest(
                1, "INT. OBSERVATORY - NIGHT", "Observatory", "NIGHT",
                "Nadia discovers the signal", List.of("Nadia"), List.of("Golden Lantern")));
        var brief = new ShotBriefDto("Establish the observatory", "WIDE", "EYE_LEVEL", "Slow dolly in",
                4.0, "16:9", List.of("Midnight navy & gold rim"), "Nadia holds brass lantern", List.of("IMAGE_GEN"));
        var shot = owner.createShot(project.id(), new CreateShotRequest(
                scene.id(), "SH010", 1, "Wide establishing", brief, List.of()));
        assertEquals(ShotState.DRAFT, shot.state());

        var panel = owner.createStoryboardPanel(project.id(), new CreateStoryboardPanelRequest(
                scene.id(), shot.id(), 1, "Opening wide frame",
                "Nadia in a midnight observatory holding a glowing golden lantern",
                "Subtle push in", "", 4.0, null));
        assertNotNull(panel.id());

        // 3. Local image generation + editing flow (image-gen pattern)
        assertFalse(owner.listImageModels().isEmpty());
        var imgGen = owner.generateImage(new ImageGenerateRequest(
                project.id(), "local-sketch", "storyboard-cinematic",
                "Nadia in a midnight observatory holding a glowing golden lantern", "",
                512, 320, 8, 5.0, 42L, true, "SH010_KeyFrame", AssetCategory.STORYBOARD, panel.id()));
        assertNotNull(imgGen.savedAssetVersionId());
        assertNotNull(imgGen.imageBase64());

        var imgEdit = owner.editImage(new ImageEditRequest(
                project.id(), "local-sketch", "storyboard-cinematic",
                "Add luminous gold volumetric rays through the dome window", "",
                ImageEditMode.IMG2IMG, null, imgGen.savedAssetVersionId(), null,
                0.55, 512, 320, 8, 5.0, 43L, true, "SH010_KeyFrame", panel.id()));
        assertNotNull(imgEdit.savedAssetVersionId());

        // 4. Local audio generation (TTS + Music/SFX + STT) (stt-tts pattern)
        assertFalse(owner.listAudioModels().isEmpty());
        var tts = owner.synthesizeSpeech(new TtsRequest(
                project.id(), "local-audio", "local-synth-tts", "The golden lantern answers the sky.",
                "narrator", "en", 1.0, true, "SH010_Dialogue"));
        assertNotNull(tts.savedAssetVersionId());
        assertTrue(tts.durationSeconds() > 0.2);

        var music = owner.generateMusicOrSfx(new MusicGenerateRequest(
                project.id(), "local-audio", "local-synth-music", AudioTaskType.MUSIC,
                "Warm nocturnal ambient score with distant chimes", 2.0, 77L, true, "SH010_Score"));
        assertNotNull(music.savedAssetVersionId());

        var stt = owner.transcribeAudio(new SttRequest(
                project.id(), "local-audio", "local-energy-stt", null, tts.savedAssetVersionId(), "en", true));
        assertNotNull(stt.text());

        // 5. Shot Take -> Technical QC -> Approval -> Shot progression
        var updatedShot = owner.transitionShotState(project.id(), shot.id(),
                new TransitionShotStateRequest(ShotState.BRIEF_READY, "Brief completed"));
        assertEquals(ShotState.BRIEF_READY, updatedShot.state());

        var take = owner.createTake(project.id(), new CreateTakeRequest(
                shot.id(), "IMAGE_GEN", "hero-keyframe", imgEdit.savedAssetVersionId(), 4.0, null));
        var qc = owner.runTechnicalQc(project.id(), take.id());
        assertTrue(qc.passed(), "Technical QC should pass: " + qc.checks());
        var approved = owner.approveTake(project.id(), take.id(),
                new ApproveArtifactRequest(ApprovalStatus.APPROVED, "Looks great"));
        assertEquals(ApprovalStatus.APPROVED, approved.approvalStatus());

        // 6. Timeline & Export
        var timeline = owner.saveTimeline(project.id(), new SaveTimelineRequest(
                List.of(
                        new TimelineClipDto(null, "V1", "VIDEO", 1, take.id(), imgEdit.savedAssetVersionId(),
                                "SH010 Visual", 0.0, 3.0, null),
                        new TimelineClipDto(null, "A1", "AUDIO", 2, null, tts.savedAssetVersionId(),
                                "SH010 Voice", 0.0, tts.durationSeconds(), null),
                        new TimelineClipDto(null, "A2", "AUDIO", 3, null, music.savedAssetVersionId(),
                                "SH010 Music", 0.0, 2.0, null)
                )));
        assertFalse(timeline.tracks().isEmpty());

        var otio = owner.exportMovie(project.id(), new ExportMovieRequest(
                "midnight_lantern_test", 1280, 720, 24.0, "OTIO_JSON"));
        assertNotNull(otio.outputPath());
        assertTrue(otio.byteSize() > 0);

        var pkg = owner.exportProjectPackage(project.id());
        assertTrue(pkg.byteSize() > 0);

        // 7. First-class AI assistant with reviewable draft proposals
        var aiResp = owner.aiAssist(new AiAssistRequest(
                project.id(), null, null,
                "Propose a closing shot for Nadia looking up at the constellation", "SHOTS", true));
        assertFalse(aiResp.reply().isBlank());
        assertFalse(aiResp.proposals().isEmpty());
        var accepted = owner.decideProposal(project.id(), aiResp.proposals().get(0).id(),
                new ProposalDecisionRequest(true, "Accepted"));
        assertEquals("ACCEPTED", accepted.status());

        // 8. Fetch stored asset version content
        Map<String, String> content = owner.getAssetVersionContent(project.id(), imgEdit.savedAssetVersionId());
        assertNotNull(content.get("base64Content"));
        assertTrue(content.get("base64Content").length() > 100);
    }
}
