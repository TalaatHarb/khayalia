package net.talaatharb.khayalia.desktop.tabs;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Slider;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import org.kordamp.ikonli.javafx.FontIcon;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.MediaDtos.AudioModelInfo;
import net.talaatharb.khayalia.dto.MediaDtos.AudioResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;
import net.talaatharb.khayalia.dto.MediaDtos.MusicGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttRequest;
import net.talaatharb.khayalia.dto.MediaDtos.SttResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.SttWordTiming;
import net.talaatharb.khayalia.dto.MediaDtos.TtsRequest;
import net.talaatharb.khayalia.dto.MediaDtos.VoiceCloneRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.AssetCategory;
import net.talaatharb.khayalia.dto.ProductionDtos.AssetDto;
import net.talaatharb.khayalia.dto.ProductionDtos.AssetVersionDto;

/**
 * Controller for the Audio Studio tab (stt-tts inspired TTS, Voice Cloning, Music & SFX, and STT).
 */
public class AudioStudioTabController implements StudioTabController {

    private record AudioAssetChoice(UUID versionId, String displayLabel) {
        @Override
        public String toString() {
            return displayLabel;
        }
    }

    @FXML private Label audioModelBadge;
    @FXML private ComboBox<AudioModelInfo> audioModelComboBox;
    @FXML private CheckBox showAllModelsCheck;
    @FXML private Label audioModelNotesLabel;

    @FXML private TabPane audioTaskTabPane;
    @FXML private Tab ttsTab;
    @FXML private Tab voiceCloneTab;
    @FXML private Tab musicSfxTab;
    @FXML private Tab sttTab;

    // TTS controls
    @FXML private TextArea ttsTextArea;
    @FXML private TextField ttsVoiceField;
    @FXML private TextField ttsLanguageField;
    @FXML private Slider ttsSpeedSlider;
    @FXML private Label ttsSpeedValueLabel;
    @FXML private TextField ttsAssetNameField;
    @FXML private Label ttsVoiceHintLabel;
    @FXML private CheckBox ttsUseSystemCheck;
    @FXML private CheckBox ttsSaveAsAssetCheck;
    @FXML private Button generateSpeechButton;

    // Voice Cloning controls
    @FXML private TextArea cloneTextArea;
    @FXML private ComboBox<AudioAssetChoice> cloneAssetCombo;
    @FXML private Label cloneRefStatusLabel;
    @FXML private TextField cloneLanguageField;
    @FXML private Slider cloneExaggerationSlider;
    @FXML private Label cloneExaggerationLabel;
    @FXML private TextField cloneAssetNameField;
    @FXML private CheckBox cloneSaveAsAssetCheck;
    @FXML private Button cloneVoiceButton;

    // Music & SFX controls
    @FXML private ComboBox<AudioTaskType> musicTaskTypeCombo;
    @FXML private TextField musicSeedField;
    @FXML private Slider musicDurationSlider;
    @FXML private Label musicDurationLabel;
    @FXML private TextField musicAssetNameField;
    @FXML private TextArea musicPromptArea;
    @FXML private CheckBox musicSaveAsAssetCheck;
    @FXML private Button generateMusicButton;

    private static final List<String> PREFERRED_NEURAL_MODELS = List.of(
            "kokoro-82m",
            "supertonic-3",
            "pocket-tts",
            "piper-en",
            "musicgen-small",
            "whistle-stt",
            "whisper-cpp",
            "pocket-clone"
    );

    // STT controls
    @FXML private ComboBox<AudioAssetChoice> sttAssetCombo;
    @FXML private ToggleButton sttRecordMicButton;
    @FXML private ProgressBar sttMicLevelBar;
    @FXML private Label sttSourceStatusLabel;
    @FXML private TextField sttLanguageField;
    @FXML private CheckBox sttWordTimestampsCheck;
    @FXML private Button transcribeButton;
    @FXML private TextArea sttTranscriptArea;
    @FXML private Label sttSegmentCountBadge;
    @FXML private ListView<String> sttSegmentsListView;

    // Bottom Audio Player bar
    @FXML private Button playButton;
    @FXML private Button stopButton;
    @FXML private Button saveWavButton;
    @FXML private Label playerStatusBadge;
    @FXML private Label audioMetadataLabel;

    private StudioContext context;
    private boolean modelsLoaded;
    private List<AudioModelInfo> allAudioModels = List.of();

    private byte[] cloneRefWavBytes;
    private String cloneRefFileName;

    private byte[] sttWavBytes;
    private String sttFileName;
    private FontIcon sttMicIcon;
    private FontIcon sttStopIcon;
    private AnimationTimer sttMicMeterTimer;

    private byte[] lastWavBytes;
    private String lastAudioSuggestedName = "khayalia-audio";
    private volatile Clip activeClip;

    @FXML
    public void initialize() {
        setupModelCombo();
        setupTtsControls();
        setupCloneControls();
        setupMusicControls();
        setupSttControls();

        audioTaskTabPane.getSelectionModel().selectedItemProperty().addListener((obs, oldTab, newTab) ->
                refreshFilteredModels());
        showAllModelsCheck.selectedProperty().addListener((obs, oldVal, newVal) ->
                refreshFilteredModels());
    }

    private void setupModelCombo() {
        audioModelComboBox.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(AudioModelInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : formatAudioModel(item));
            }
        });
        audioModelComboBox.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(AudioModelInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? "Select audio model..." : formatAudioModel(item));
            }
        });
        audioModelComboBox.valueProperty().addListener((obs, oldVal, model) -> updateModelDetails(model));
    }

    private void setupTtsControls() {
        ttsSpeedSlider.valueProperty().addListener((obs, oldVal, newVal) ->
                ttsSpeedValueLabel.setText(String.format(Locale.ROOT, "%.2fx", newVal.doubleValue())));
        ttsSpeedValueLabel.setText(String.format(Locale.ROOT, "%.2fx", ttsSpeedSlider.getValue()));
    }

    private void setupCloneControls() {
        cloneExaggerationSlider.valueProperty().addListener((obs, oldVal, newVal) ->
                cloneExaggerationLabel.setText(String.format(Locale.ROOT, "%.2f", newVal.doubleValue())));
        cloneExaggerationLabel.setText(String.format(Locale.ROOT, "%.2f", cloneExaggerationSlider.getValue()));

        cloneAssetCombo.valueProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null && cloneRefWavBytes == null) {
                cloneRefStatusLabel.setText("Using project audio asset: " + selected.displayLabel());
            }
        });
    }

    private void setupMusicControls() {
        musicTaskTypeCombo.getItems().setAll(AudioTaskType.MUSIC, AudioTaskType.SFX);
        musicTaskTypeCombo.setValue(AudioTaskType.MUSIC);
        musicTaskTypeCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (audioTaskTabPane.getSelectionModel().getSelectedItem() == musicSfxTab) {
                refreshFilteredModels();
            }
        });

        musicDurationSlider.valueProperty().addListener((obs, oldVal, newVal) ->
                musicDurationLabel.setText(String.format(Locale.ROOT, "%.1f s", newVal.doubleValue())));
        musicDurationLabel.setText(String.format(Locale.ROOT, "%.1f s", musicDurationSlider.getValue()));
    }

    private void setupSttControls() {
        sttAssetCombo.valueProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null && sttWavBytes == null) {
                sttSourceStatusLabel.setText("Using project audio asset: " + selected.displayLabel());
            }
        });

        sttMicIcon = new FontIcon("mdi2m-microphone-outline");
        sttMicIcon.setIconSize(14);
        sttMicIcon.setIconColor(Color.web("#07152F"));

        sttStopIcon = new FontIcon("mdi2s-stop-circle-outline");
        sttStopIcon.setIconSize(14);
        sttStopIcon.setIconColor(Color.web("#FFFFFF"));

        if (sttRecordMicButton != null) {
            sttRecordMicButton.setGraphic(sttMicIcon);
        }
        if (sttMicLevelBar != null) {
            sttMicLevelBar.setProgress(0.0);
            sttMicLevelBar.setVisible(false);
            sttMicLevelBar.setManaged(false);
        }
        sttMicMeterTimer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (context != null && sttMicLevelBar != null) {
                    sttMicLevelBar.setProgress(Math.min(1.0, context.audioRecorder().level() * 3.0));
                }
            }
        };
    }

    @Override
    public void bindContext(StudioContext context) {
        this.context = context;
    }

    @Override
    public void onProjectLoaded(ProjectDetail project) {
        populateAudioAssetCombos(project);
        if (!modelsLoaded && context != null) {
            loadAudioModels();
        }
    }

    @Override
    public void onTabActivated() {
        if (!modelsLoaded && context != null) {
            loadAudioModels();
        }
    }

    private void populateAudioAssetCombos(ProjectDetail project) {
        List<AudioAssetChoice> choices = new ArrayList<>();
        if (project != null && project.assets() != null) {
            for (AssetDto asset : project.assets()) {
                if (asset.versions() == null) continue;
                boolean audioCategory = asset.category() == AssetCategory.AUDIO;
                for (AssetVersionDto ver : asset.versions()) {
                    boolean audioMime = ver.mimeType() != null && ver.mimeType().toLowerCase(Locale.ROOT).startsWith("audio/");
                    boolean wavName = ver.fileName() != null && ver.fileName().toLowerCase(Locale.ROOT).endsWith(".wav");
                    if (audioCategory || audioMime || wavName) {
                        String label = String.format("%s v%d (%s)", asset.name(), ver.versionNumber(), ver.fileName());
                        choices.add(new AudioAssetChoice(ver.id(), label));
                    }
                }
            }
        }

        UUID prevClone = cloneAssetCombo.getValue() != null ? cloneAssetCombo.getValue().versionId() : null;
        UUID prevStt = sttAssetCombo.getValue() != null ? sttAssetCombo.getValue().versionId() : null;

        cloneAssetCombo.getItems().setAll(choices);
        sttAssetCombo.getItems().setAll(choices);

        if (prevClone != null) {
            choices.stream().filter(c -> c.versionId().equals(prevClone)).findFirst().ifPresent(cloneAssetCombo::setValue);
        } else if (!choices.isEmpty()) {
            cloneAssetCombo.setValue(choices.get(0));
        }

        if (prevStt != null) {
            choices.stream().filter(c -> c.versionId().equals(prevStt)).findFirst().ifPresent(sttAssetCombo::setValue);
        } else if (!choices.isEmpty()) {
            sttAssetCombo.setValue(choices.get(0));
        }
    }

    private void loadAudioModels() {
        if (context == null) return;
        context.runAsync("Loading audio models...",
                () -> context.client().listAudioModels(),
                models -> {
                    modelsLoaded = true;
                    allAudioModels = models != null ? List.copyOf(models) : List.of();
                    audioModelBadge.setText(allAudioModels.size() + " models");
                    refreshFilteredModels();
                    context.setStatus("Loaded " + allAudioModels.size() + " audio model(s)");
                });
    }

    private AudioTaskType activeTaskType() {
        Tab selected = audioTaskTabPane.getSelectionModel().getSelectedItem();
        if (selected == voiceCloneTab) return AudioTaskType.VOICE_CLONE;
        if (selected == musicSfxTab) {
            return musicTaskTypeCombo.getValue() != null ? musicTaskTypeCombo.getValue() : AudioTaskType.MUSIC;
        }
        if (selected == sttTab) return AudioTaskType.STT;
        return AudioTaskType.TTS;
    }

    private void refreshFilteredModels() {
        if (allAudioModels.isEmpty()) {
            audioModelComboBox.getItems().clear();
            return;
        }

        AudioTaskType activeType = activeTaskType();
        List<AudioModelInfo> displayed;
        if (showAllModelsCheck.isSelected()) {
            displayed = sortModelsForDisplay(allAudioModels, true);
        } else {
            List<AudioModelInfo> taskMatches = allAudioModels.stream()
                    .filter(m -> m.taskType() == activeType)
                    .toList();
            displayed = sortModelsForDisplay(taskMatches.isEmpty() ? allAudioModels : taskMatches, false);
        }

        AudioModelInfo previous = audioModelComboBox.getValue();
        audioModelComboBox.getItems().setAll(displayed);

        if (previous != null && displayed.stream().anyMatch(m -> m.providerId().equals(previous.providerId()) && m.id().equals(previous.id()))) {
            displayed.stream()
                    .filter(m -> m.providerId().equals(previous.providerId()) && m.id().equals(previous.id()))
                    .findFirst()
                    .ifPresent(audioModelComboBox::setValue);
        } else {
            AudioModelInfo selected = displayed.stream()
                    .filter(AudioModelInfo::installed)
                    .findFirst()
                    .orElse(displayed.get(0));
            audioModelComboBox.setValue(selected);
        }
    }

    public static List<AudioModelInfo> sortModelsForDisplay(List<AudioModelInfo> models, boolean groupByTask) {
        if (models == null || models.isEmpty()) {
            return List.of();
        }
        Comparator<AudioModelInfo> cmp = Comparator
                .comparing((AudioModelInfo m) -> !m.installed())
                .thenComparingInt(AudioStudioTabController::modelSortPriority)
                .thenComparing(m -> m.id() == null ? "" : m.id());
        if (groupByTask) {
            cmp = Comparator.comparing((AudioModelInfo m) -> m.taskType() == null ? "" : m.taskType().name())
                    .thenComparing(cmp);
        }
        return models.stream().sorted(cmp).toList();
    }

    static int modelSortPriority(AudioModelInfo model) {
        if (model == null || model.id() == null) {
            return 99;
        }
        String id = model.id().trim().toLowerCase(Locale.ROOT);
        int preferredIdx = PREFERRED_NEURAL_MODELS.indexOf(id);
        if (preferredIdx >= 0) {
            return preferredIdx;
        }
        if (id.startsWith("local-synth") || "local-energy-stt".equals(id)) {
            return 100;
        }
        return 50;
    }

    private void updateModelDetails(AudioModelInfo model) {
        if (model == null) {
            audioModelNotesLabel.setText("No audio model selected.");
            ttsVoiceHintLabel.setText("");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[").append(model.taskType()).append("] ")
                .append(model.locality())
                .append(model.installed() ? " • Installed" : " • Not Installed");
        if (model.license() != null && !model.license().isBlank()) {
            sb.append(" • ").append(model.license());
        }
        if (model.notes() != null && !model.notes().isBlank()) {
            sb.append(" — ").append(model.notes());
        }
        audioModelNotesLabel.setText(sb.toString());

        if (model.voices() != null && !model.voices().isEmpty()) {
            String sampleVoices = String.join(", ", model.voices().stream().limit(8).toList());
            if (model.voices().size() > 8) sampleVoices += ", ...";
            ttsVoiceHintLabel.setText("Available voices for " + model.id() + ": " + sampleVoices);
        } else {
            ttsVoiceHintLabel.setText("");
        }
    }

    @FXML
    private void onRefreshModels() {
        loadAudioModels();
    }

    @FXML
    private void onGenerateSpeech() {
        if (context == null) return;
        String text = ttsTextArea.getText() == null ? "" : ttsTextArea.getText().trim();
        if (text.isBlank()) {
            showInfo("Please enter text to synthesize.");
            return;
        }

        AudioModelInfo selected = audioModelComboBox.getValue();
        boolean useSystemTts = ttsUseSystemCheck.isSelected();
        String providerId = useSystemTts
                ? "local-audio"
                : (selected != null ? selected.providerId() : "local-audio");
        String modelId = useSystemTts
                ? "local-synth-tts"
                : (selected != null ? selected.id() : "local-synth-tts");

        String voiceId = ttsVoiceField.getText() == null || ttsVoiceField.getText().isBlank()
                ? (useSystemTts ? "system-default" : "narrator")
                : ttsVoiceField.getText().trim();
        String language = ttsLanguageField.getText() == null || ttsLanguageField.getText().isBlank()
                ? "en"
                : ttsLanguageField.getText().trim();
        UUID projectId = context.currentProjectId();
        boolean saveAsAsset = ttsSaveAsAssetCheck.isSelected() && projectId != null;
        String assetName = ttsAssetNameField.getText() == null || ttsAssetNameField.getText().isBlank()
                ? "Dialogue Speech"
                : ttsAssetNameField.getText().trim();

        TtsRequest req = new TtsRequest(
                projectId,
                providerId,
                modelId,
                text,
                voiceId,
                language,
                ttsSpeedSlider.getValue(),
                saveAsAsset,
                assetName);

        setBusy(true);
        context.runAsync("Synthesizing speech via " + providerId + " / " + modelId + "...",
                () -> context.client().synthesizeSpeech(req),
                result -> {
                    setBusy(false);
                    handleAudioResult(result, assetName, saveAsAsset);
                },
                err -> {
                    setBusy(false);
                    context.showError(err);
                });
    }

    @FXML
    private void onPickCloneRefWav() {
        File file = pickWavFile("Select Reference Voice WAV");
        if (file == null) return;
        try {
            cloneRefWavBytes = Files.readAllBytes(file.toPath());
            cloneRefFileName = file.getName();
            cloneRefStatusLabel.setText(String.format("Reference WAV file: %s (%d KB)",
                    cloneRefFileName, Math.max(1, cloneRefWavBytes.length / 1024)));
        } catch (IOException e) {
            if (context != null) context.showError(e);
        }
    }

    @FXML
    private void onClearCloneRefWav() {
        cloneRefWavBytes = null;
        cloneRefFileName = null;
        AudioAssetChoice choice = cloneAssetCombo.getValue();
        cloneRefStatusLabel.setText(choice != null
                ? "Using project audio asset: " + choice.displayLabel()
                : "Select a project audio asset above or pick a .wav file from disk.");
    }

    @FXML
    private void onCloneVoice() {
        if (context == null) return;
        String text = cloneTextArea.getText() == null ? "" : cloneTextArea.getText().trim();
        if (text.isBlank()) {
            showInfo("Please enter target text for voice cloning.");
            return;
        }

        AudioAssetChoice selectedAsset = cloneAssetCombo.getValue();
        String refBase64 = cloneRefWavBytes != null ? Base64.getEncoder().encodeToString(cloneRefWavBytes) : null;
        UUID refVersionId = (refBase64 == null && selectedAsset != null) ? selectedAsset.versionId() : null;
        if (refBase64 == null && refVersionId == null) {
            showInfo("Please select an existing project audio asset or pick a reference .wav file from disk.");
            return;
        }

        AudioModelInfo selected = audioModelComboBox.getValue();
        String providerId = selected != null ? selected.providerId() : "local-audio";
        String modelId = selected != null ? selected.id() : "local-synth-clone";
        String language = cloneLanguageField.getText() == null || cloneLanguageField.getText().isBlank()
                ? "en"
                : cloneLanguageField.getText().trim();
        UUID projectId = context.currentProjectId();
        boolean saveAsAsset = cloneSaveAsAssetCheck.isSelected() && projectId != null;
        String assetName = cloneAssetNameField.getText() == null || cloneAssetNameField.getText().isBlank()
                ? "Cloned Voice"
                : cloneAssetNameField.getText().trim();

        VoiceCloneRequest req = new VoiceCloneRequest(
                projectId,
                providerId,
                modelId,
                text,
                refBase64,
                refVersionId,
                cloneExaggerationSlider.getValue(),
                language,
                saveAsAsset,
                assetName);

        setBusy(true);
        context.runAsync("Cloning voice via " + providerId + " / " + modelId + "...",
                () -> context.client().cloneVoice(req),
                result -> {
                    setBusy(false);
                    handleAudioResult(result, assetName, saveAsAsset);
                },
                err -> {
                    setBusy(false);
                    context.showError(err);
                });
    }

    @FXML
    private void onGenerateMusicOrSfx() {
        if (context == null) return;
        String prompt = musicPromptArea.getText() == null ? "" : musicPromptArea.getText().trim();
        if (prompt.isBlank()) {
            showInfo("Please enter a prompt describing the music or sound effect.");
            return;
        }

        AudioTaskType taskType = musicTaskTypeCombo.getValue() != null ? musicTaskTypeCombo.getValue() : AudioTaskType.MUSIC;
        AudioModelInfo selected = audioModelComboBox.getValue();
        String providerId = selected != null ? selected.providerId() : "local-audio";
        String modelId = selected != null ? selected.id()
                : (taskType == AudioTaskType.SFX ? "local-synth-sfx" : "local-synth-music");

        long seed = parseLong(musicSeedField.getText(), -1L);
        UUID projectId = context.currentProjectId();
        boolean saveAsAsset = musicSaveAsAssetCheck.isSelected() && projectId != null;
        String assetName = musicAssetNameField.getText() == null || musicAssetNameField.getText().isBlank()
                ? (taskType == AudioTaskType.SFX ? "SFX Clip" : "Music Cue")
                : musicAssetNameField.getText().trim();

        MusicGenerateRequest req = new MusicGenerateRequest(
                projectId,
                providerId,
                modelId,
                taskType,
                prompt,
                musicDurationSlider.getValue(),
                seed,
                saveAsAsset,
                assetName);

        setBusy(true);
        context.runAsync("Generating " + taskType + " via " + providerId + " / " + modelId + "...",
                () -> context.client().generateMusicOrSfx(req),
                result -> {
                    setBusy(false);
                    handleAudioResult(result, assetName, saveAsAsset);
                },
                err -> {
                    setBusy(false);
                    context.showError(err);
                });
    }

    @FXML
    private void onPickSttWav() {
        File file = pickWavFile("Select WAV Audio to Transcribe");
        if (file == null) return;
        try {
            sttWavBytes = Files.readAllBytes(file.toPath());
            sttFileName = file.getName();
            sttSourceStatusLabel.setText(String.format("Audio WAV file: %s (%d KB)",
                    sttFileName, Math.max(1, sttWavBytes.length / 1024)));
        } catch (IOException e) {
            if (context != null) context.showError(e);
        }
    }

    @FXML
    private void onToggleSttMicRecord() {
        if (context == null || sttRecordMicButton == null) {
            return;
        }
        if (sttRecordMicButton.isSelected()) {
            if (context.audioRecorder().isRecording()) {
                sttRecordMicButton.setSelected(false);
                context.setStatus("Microphone is already active on another field. Click Stop there first.");
                return;
            }
            try {
                context.audioRecorder().start();
                sttRecordMicButton.setText("Stop Mic");
                sttRecordMicButton.setGraphic(sttStopIcon);
                if (!sttRecordMicButton.getStyleClass().contains("recording")) {
                    sttRecordMicButton.getStyleClass().add("recording");
                }
                if (sttMicLevelBar != null) {
                    sttMicLevelBar.setVisible(true);
                    sttMicLevelBar.setManaged(true);
                    sttMicLevelBar.setProgress(0.05);
                }
                if (sttMicMeterTimer != null) {
                    sttMicMeterTimer.start();
                }
                sttSourceStatusLabel.setText("Recording microphone (16 kHz mono WAV)... click Stop Mic to capture.");
                context.setStatus("Recording microphone in Audio Studio STT...");
            } catch (Exception ex) {
                resetSttMicUi();
                context.showError(new IllegalStateException(
                        "Could not open microphone: " + StudioContext.rootMessage(ex), ex));
            }
        } else {
            resetSttMicUi();
            byte[] recordedWav = context.audioRecorder().stopAsWav();
            if (recordedWav.length == 0) {
                sttSourceStatusLabel.setText("No microphone audio captured.");
                context.setStatus("No audio captured from microphone.");
                return;
            }
            sttWavBytes = recordedWav;
            sttFileName = "mic-recording.wav";
            stopActiveClip();
            lastWavBytes = recordedWav;
            lastAudioSuggestedName = "mic-recording";
            double durationSec = Math.max(0.0, (recordedWav.length - 44) / (16000.0 * 2.0));
            playButton.setDisable(false);
            stopButton.setDisable(true);
            saveWavButton.setDisable(false);
            playerStatusBadge.setText(String.format(Locale.ROOT, "Mic • %.2fs", durationSec));
            sttSourceStatusLabel.setText(String.format(Locale.ROOT,
                    "Recorded microphone WAV: %.2fs (%d KB) — transcribing...",
                    durationSec, Math.max(1, recordedWav.length / 1024)));
            onTranscribeAudio();
        }
    }

    private void resetSttMicUi() {
        if (sttMicMeterTimer != null) {
            sttMicMeterTimer.stop();
        }
        if (sttMicLevelBar != null) {
            sttMicLevelBar.setProgress(0.0);
            sttMicLevelBar.setVisible(false);
            sttMicLevelBar.setManaged(false);
        }
        if (sttRecordMicButton != null) {
            sttRecordMicButton.setSelected(false);
            sttRecordMicButton.getStyleClass().remove("recording");
            sttRecordMicButton.setText("Record Mic");
            sttRecordMicButton.setGraphic(sttMicIcon);
        }
    }

    @FXML
    private void onUseLastWavForStt() {
        if (lastWavBytes == null || lastWavBytes.length == 0) {
            showInfo("No generated WAV audio is currently loaded in the player.");
            return;
        }
        sttWavBytes = lastWavBytes;
        sttFileName = lastAudioSuggestedName + ".wav";
        sttSourceStatusLabel.setText(String.format("Using last generated WAV: %s (%d KB)",
                sttFileName, Math.max(1, sttWavBytes.length / 1024)));
    }

    @FXML
    private void onClearSttWav() {
        sttWavBytes = null;
        sttFileName = null;
        AudioAssetChoice choice = sttAssetCombo.getValue();
        sttSourceStatusLabel.setText(choice != null
                ? "Using project audio asset: " + choice.displayLabel()
                : "Select a project audio asset or pick a .wav file from disk to transcribe.");
    }

    @FXML
    private void onTranscribeAudio() {
        if (context == null) return;
        AudioAssetChoice selectedAsset = sttAssetCombo.getValue();
        String audioBase64 = sttWavBytes != null ? Base64.getEncoder().encodeToString(sttWavBytes) : null;
        UUID versionId = (audioBase64 == null && selectedAsset != null) ? selectedAsset.versionId() : null;
        if (audioBase64 == null && versionId == null) {
            showInfo("Please select an existing project audio asset or pick a .wav file to transcribe.");
            return;
        }

        AudioModelInfo selected = audioModelComboBox.getValue();
        String providerId = selected != null ? selected.providerId() : "local-audio";
        String modelId = selected != null ? selected.id() : "local-energy-stt";
        String language = sttLanguageField.getText() == null || sttLanguageField.getText().isBlank()
                ? "auto"
                : sttLanguageField.getText().trim();

        SttRequest req = new SttRequest(
                context.currentProjectId(),
                providerId,
                modelId,
                audioBase64,
                versionId,
                language,
                sttWordTimestampsCheck.isSelected());

        setBusy(true);
        context.runAsync("Transcribing audio via " + providerId + " / " + modelId + "...",
                () -> context.client().transcribeAudio(req),
                result -> {
                    setBusy(false);
                    handleSttResult(result);
                },
                err -> {
                    setBusy(false);
                    context.showError(err);
                });
    }

    private void handleSttResult(SttResultDto result) {
        if (result == null) return;
        sttTranscriptArea.setText(result.text() != null ? result.text() : "");
        List<String> segmentLines = new ArrayList<>();
        if (result.words() != null) {
            for (SttWordTiming w : result.words()) {
                segmentLines.add(String.format(Locale.ROOT, "[%.2fs - %.2fs]  %s  (%.0f%%)",
                        w.startSeconds(), w.endSeconds(), w.word(), w.probability() * 100.0));
            }
        }
        sttSegmentsListView.getItems().setAll(segmentLines);
        sttSegmentCountBadge.setText(String.valueOf(segmentLines.size()));
        audioMetadataLabel.setText(String.format(Locale.ROOT,
                "STT %s / %s  •  Lang: %s  •  %d segments  •  %d ms",
                result.providerId(), result.modelId(),
                result.detectedLanguage() != null ? result.detectedLanguage() : "auto",
                segmentLines.size(), result.elapsedMillis()));
        context.setStatus("Transcription completed in " + result.elapsedMillis() + " ms");
    }

    private void handleAudioResult(AudioResultDto result, String suggestedName, boolean savedAsAsset) {
        if (result == null || result.audioBase64() == null || result.audioBase64().isBlank()) {
            showInfo("Server returned an empty audio payload.");
            return;
        }
        stopActiveClip();
        lastWavBytes = Base64.getDecoder().decode(result.audioBase64());
        lastAudioSuggestedName = suggestedName.replaceAll("[^A-Za-z0-9._-]", "_");

        playButton.setDisable(false);
        stopButton.setDisable(true);
        saveWavButton.setDisable(false);
        playerStatusBadge.setText(String.format(Locale.ROOT, "Ready • %.2fs", result.durationSeconds()));

        StringBuilder meta = new StringBuilder();
        meta.append(result.providerId()).append(" / ").append(result.modelId())
                .append("  •  ").append(result.sampleRate()).append(" Hz")
                .append(String.format(Locale.ROOT, "  •  %.2f s  •  %d ms", result.durationSeconds(), result.elapsedMillis()));
        if (result.notes() != null && !result.notes().isBlank()) {
            meta.append("  —  ").append(result.notes());
        }
        audioMetadataLabel.setText(meta.toString());
        context.setStatus(String.format(Locale.ROOT, "Audio ready (%.2fs, %d Hz, %d ms)",
                result.durationSeconds(), result.sampleRate(), result.elapsedMillis()));

        if (savedAsAsset || result.savedAssetVersionId() != null) {
            context.reloadCurrentProject();
        }
    }

    @FXML
    private void onPlayAudio() {
        if (lastWavBytes == null || lastWavBytes.length == 0) {
            return;
        }
        stopActiveClip();

        byte[] wavCopy = lastWavBytes;
        try {
            AudioInputStream rawStream = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wavCopy));
            AudioFormat baseFormat = rawStream.getFormat();
            AudioInputStream playableStream = rawStream;
            if (baseFormat.getEncoding() != AudioFormat.Encoding.PCM_SIGNED || baseFormat.getSampleSizeInBits() != 16) {
                AudioFormat decodedFormat = new AudioFormat(
                        AudioFormat.Encoding.PCM_SIGNED,
                        baseFormat.getSampleRate(),
                        16,
                        baseFormat.getChannels(),
                        baseFormat.getChannels() * 2,
                        baseFormat.getSampleRate(),
                        false);
                playableStream = AudioSystem.getAudioInputStream(decodedFormat, rawStream);
            }

            Clip clip = AudioSystem.getClip();
            try (AudioInputStream toClose = playableStream) {
                clip.open(toClose);
            }
            if (playableStream != rawStream) {
                rawStream.close();
            }

            clip.addLineListener(event -> {
                if (event.getType() == LineEvent.Type.STOP) {
                    Platform.runLater(() -> {
                        if (activeClip == clip) {
                            activeClip = null;
                            clip.close();
                            playButton.setDisable(lastWavBytes == null);
                            stopButton.setDisable(true);
                            playerStatusBadge.setText("Ready");
                        }
                    });
                }
            });

            activeClip = clip;
            playButton.setDisable(true);
            stopButton.setDisable(false);
            playerStatusBadge.setText("Playing...");
            clip.start();
        } catch (UnsupportedAudioFileException | LineUnavailableException | IOException e) {
            playerStatusBadge.setText("Playback Error");
            if (context != null) context.showError(e);
        }
    }

    @FXML
    private void onStopAudio() {
        stopActiveClip();
        playButton.setDisable(lastWavBytes == null);
        stopButton.setDisable(true);
        playerStatusBadge.setText(lastWavBytes == null ? "No Audio" : "Stopped");
    }

    private void stopActiveClip() {
        Clip clip = activeClip;
        activeClip = null;
        if (clip != null) {
            try {
                clip.stop();
            } finally {
                clip.close();
            }
        }
    }

    @FXML
    private void onSaveWavToDisk() {
        if (lastWavBytes == null || lastWavBytes.length == 0) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save WAV Audio");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("WAV Audio (*.wav)", "*.wav"));
        String name = lastAudioSuggestedName == null || lastAudioSuggestedName.isBlank()
                ? "khayalia-audio"
                : lastAudioSuggestedName;
        chooser.setInitialFileName(name.endsWith(".wav") ? name : name + ".wav");
        File target = chooser.showSaveDialog(window());
        if (target == null) return;
        try {
            Files.write(target.toPath(), lastWavBytes);
            if (context != null) {
                context.setStatus("Saved WAV to " + target.getAbsolutePath());
            }
        } catch (IOException e) {
            if (context != null) context.showError(e);
        }
    }

    private File pickWavFile(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("WAV Audio (*.wav)", "*.wav"));
        return chooser.showOpenDialog(window());
    }

    private void setBusy(boolean busy) {
        generateSpeechButton.setDisable(busy);
        cloneVoiceButton.setDisable(busy);
        generateMusicButton.setDisable(busy);
        transcribeButton.setDisable(busy);
    }

    private Window window() {
        return audioTaskTabPane.getScene() != null ? audioTaskTabPane.getScene().getWindow() : null;
    }

    private void showInfo(String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Audio Studio");
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.show();
    }

    private static String formatAudioModel(AudioModelInfo m) {
        String task = m.taskType() != null ? m.taskType().name() : "AUDIO";
        String loc = m.locality() != null ? m.locality() : "LOCAL";
        String installed = m.installed() ? "installed" : "not installed";
        String display = m.displayName() != null && !m.displayName().isBlank() ? " — " + m.displayName() : "";
        return String.format("[%s] [%s] %s / %s (%s)%s", task, loc, m.providerId(), m.id(), installed, display);
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
