package net.talaatharb.khayalia.desktop.tabs;

import java.time.Instant;
import java.util.*;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.util.StringConverter;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ProductionDtos.*;

/**
 * Controller for the Timeline Assembly, Visual Multi-Track Preview, and Movie/Package Export tab.
 */
public class TimelineExportTabController implements StudioTabController {
    private static final double GUTTER_WIDTH = 68.0;
    private static final double RULER_HEIGHT = 28.0;
    private static final double TRACK_HEIGHT = 44.0;
    private static final double PIXELS_PER_SECOND = 48.0;

    @FXML private Label timelineStatsBadge;
    @FXML private TextField fpsField;
    @FXML private TextField widthField;
    @FXML private TextField heightField;
    @FXML private ComboBox<String> exportFormatCombo;

    @FXML private ScrollPane timelineScrollPane;
    @FXML private Canvas timelineCanvas;

    @FXML private TableView<TimelineClipDto> clipsTable;
    @FXML private TableColumn<TimelineClipDto, String> clipTrackCol;
    @FXML private TableColumn<TimelineClipDto, String> clipTypeCol;
    @FXML private TableColumn<TimelineClipDto, String> clipLabelCol;
    @FXML private TableColumn<TimelineClipDto, String> clipStartCol;
    @FXML private TableColumn<TimelineClipDto, String> clipDurationCol;
    @FXML private TableColumn<TimelineClipDto, String> clipSourceCol;
    @FXML private TableColumn<TimelineClipDto, String> clipNotesCol;
    @FXML private Button removeClipButton;

    @FXML private ComboBox<String> clipTrackCombo;
    @FXML private ComboBox<String> clipMediaTypeCombo;
    @FXML private ComboBox<ShotDto> clipShotCombo;
    @FXML private ComboBox<AssetVersionChoice> clipAssetVersionCombo;
    @FXML private TextField clipLabelField;
    @FXML private TextField clipStartField;
    @FXML private TextField clipDurationField;
    @FXML private TextField clipSubtitleField;
    @FXML private TextArea exportLogArea;

    private StudioContext context;
    private ProjectDetail currentProject;
    private final ObservableList<TimelineClipDto> clips = FXCollections.observableArrayList();
    private final List<RenderedClipRect> renderedRects = new ArrayList<>();
    private final Map<UUID, String> versionLabelsById = new HashMap<>();
    private final Map<UUID, String> takeLabelsById = new HashMap<>();

    private record AssetVersionChoice(UUID versionId, String displayName, String mimeType) {
        @Override
        public String toString() {
            return displayName;
        }
    }

    private record RenderedClipRect(double x, double y, double w, double h, TimelineClipDto clip) {
        boolean contains(double px, double py) {
            return px >= x && px <= x + w && py >= y && py <= y + h;
        }
    }

    @FXML
    public void initialize() {
        exportFormatCombo.getItems().setAll("OTIO_JSON", "MP4_FFMPEG", "ANIMATIC_MP4", "WAV_MIX");
        exportFormatCombo.setValue("OTIO_JSON");

        clipTrackCombo.getItems().setAll("V1", "A1", "A2", "S1");
        clipTrackCombo.setValue("V1");
        clipMediaTypeCombo.getItems().setAll("VIDEO", "AUDIO", "SUBTITLE");
        clipMediaTypeCombo.setValue("VIDEO");

        clipTrackCombo.valueProperty().addListener((obs, oldVal, track) -> {
            if (track == null) return;
            if (track.startsWith("V")) clipMediaTypeCombo.setValue("VIDEO");
            else if (track.startsWith("A")) clipMediaTypeCombo.setValue("AUDIO");
            else if (track.startsWith("S")) clipMediaTypeCombo.setValue("SUBTITLE");
            suggestNextStartTime(track);
        });

        clipShotCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(ShotDto shot) {
                if (shot == null) return "";
                return shot.shotCode() + " - " + nullSafe(shot.title());
            }

            @Override
            public ShotDto fromString(String s) {
                return null;
            }
        });
        clipShotCombo.valueProperty().addListener((obs, oldVal, shot) -> {
            if (shot != null) {
                if (clipLabelField.getText() == null || clipLabelField.getText().isBlank()) {
                    clipLabelField.setText(shot.shotCode() + " " + nullSafe(shot.title()));
                }
                if (shot.brief() != null && shot.brief().durationSeconds() > 0) {
                    clipDurationField.setText(String.format(Locale.US, "%.1f", shot.brief().durationSeconds()));
                }
            }
        });

        setupClipsTable();

        clips.addListener((ListChangeListener<TimelineClipDto>) change -> {
            updateTimelineStats();
            redrawTimeline();
        });

        timelineScrollPane.viewportBoundsProperty().addListener((obs, oldBounds, newBounds) -> redrawTimeline());
        timelineCanvas.setOnMouseClicked(this::handleCanvasClick);
        redrawTimeline();
    }

    @Override
    public void bindContext(StudioContext context) {
        this.context = context;
    }

    @Override
    public void onProjectLoaded(ProjectDetail project) {
        this.currentProject = project;
        versionLabelsById.clear();
        takeLabelsById.clear();

        if (project == null) {
            clips.clear();
            clipShotCombo.getItems().clear();
            clipAssetVersionCombo.getItems().clear();
            updateTimelineStats();
            redrawTimeline();
            return;
        }

        if (project.settings() != null) {
            if (project.settings().frameRate() > 0) {
                fpsField.setText(String.format(Locale.US, "%.1f", project.settings().frameRate()));
            }
            if (project.settings().width() > 0) {
                widthField.setText(String.valueOf(project.settings().width()));
            }
            if (project.settings().height() > 0) {
                heightField.setText(String.valueOf(project.settings().height()));
            }
        }

        List<ShotDto> shots = project.shots() != null ? project.shots() : List.of();
        clipShotCombo.getItems().setAll(shots);

        List<AssetVersionChoice> verChoices = new ArrayList<>();
        if (project.assets() != null) {
            for (AssetDto asset : project.assets()) {
                if (asset.versions() == null) continue;
                for (AssetVersionDto ver : asset.versions()) {
                    String display = asset.name() + " v" + ver.versionNumber() + " [" + nullSafe(ver.mimeType()) + "]";
                    versionLabelsById.put(ver.id(), asset.name() + " v" + ver.versionNumber());
                    verChoices.add(new AssetVersionChoice(ver.id(), display, ver.mimeType()));
                }
            }
        }
        clipAssetVersionCombo.getItems().setAll(verChoices);

        if (project.takes() != null) {
            for (TakeDto take : project.takes()) {
                takeLabelsById.put(take.id(), "Take #" + take.takeNumber()
                        + (take.label() != null && !take.label().isBlank() ? " (" + take.label() + ")" : ""));
            }
        }

        List<TimelineClipDto> loadedClips = new ArrayList<>();
        if (project.timeline() != null && project.timeline().tracks() != null) {
            for (TimelineTrackDto track : project.timeline().tracks()) {
                if (track.clips() != null) {
                    loadedClips.addAll(track.clips());
                }
            }
        }
        loadedClips.sort(Comparator.comparingInt(TimelineClipDto::orderIndex)
                .thenComparingDouble(TimelineClipDto::startSeconds));
        clips.setAll(loadedClips);
        suggestNextStartTime(clipTrackCombo.getValue());
    }

    @Override
    public void onTabActivated() {
        redrawTimeline();
    }

    private void setupClipsTable() {
        clipsTable.setItems(clips);
        clipTrackCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().trackName())));
        clipTypeCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().trackType())));
        clipLabelCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().label())));
        clipStartCol.setCellValueFactory(c -> new SimpleStringProperty(
                String.format(Locale.US, "%.2f", c.getValue().startSeconds())));
        clipDurationCol.setCellValueFactory(c -> new SimpleStringProperty(
                String.format(Locale.US, "%.2f", c.getValue().durationSeconds())));
        clipSourceCol.setCellValueFactory(c -> new SimpleStringProperty(resolveClipSource(c.getValue())));
        clipNotesCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().subtitleText())));

        clipsTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            removeClipButton.setDisable(newVal == null);
            redrawTimeline();
        });
    }

    // ---- Actions ----

    @FXML
    private void onAddClip() {
        String track = clipTrackCombo.getValue() != null ? clipTrackCombo.getValue() : "V1";
        String mediaType = clipMediaTypeCombo.getValue() != null ? clipMediaTypeCombo.getValue() : "VIDEO";
        ShotDto shot = clipShotCombo.getValue();
        AssetVersionChoice versionChoice = clipAssetVersionCombo.getValue();

        UUID sourceTakeId = null;
        UUID sourceVersionId = versionChoice != null ? versionChoice.versionId() : null;
        if (shot != null && currentProject != null) {
            TakeDto bestTake = findBestTakeForShot(shot, currentProject.takes());
            if (bestTake != null) {
                sourceTakeId = bestTake.id();
                if (sourceVersionId == null) {
                    sourceVersionId = bestTake.mediaAssetVersionId();
                }
            }
        }

        String label = clipLabelField.getText() == null ? "" : clipLabelField.getText().trim();
        if (label.isEmpty()) {
            if (shot != null) label = shot.shotCode() + " " + nullSafe(shot.title());
            else if (versionChoice != null) label = versionChoice.displayName();
            else label = track + " Clip " + (clips.size() + 1);
        }

        double startSec = parseNonNegativeDouble(clipStartField.getText(), computeTrackEnd(track));
        double durationSec = parsePositiveDouble(clipDurationField.getText(), 4.0);
        String subtitle = clipSubtitleField.getText() == null || clipSubtitleField.getText().isBlank()
                ? null
                : clipSubtitleField.getText().trim();

        TimelineClipDto newClip = new TimelineClipDto(
                UUID.randomUUID(),
                track,
                mediaType,
                clips.size() + 1,
                sourceTakeId,
                sourceVersionId,
                label,
                startSec,
                durationSec,
                subtitle
        );
        clips.add(newClip);
        clipsTable.getSelectionModel().select(newClip);

        clipLabelField.clear();
        clipSubtitleField.clear();
        suggestNextStartTime(track);
        if (context != null) {
            context.setStatus("Added clip '" + label + "' on " + track + " (remember to Save Timeline).");
        }
    }

    @FXML
    private void onRemoveSelectedClip() {
        TimelineClipDto selected = clipsTable.getSelectionModel().getSelectedItem();
        if (selected != null) {
            clips.remove(selected);
            if (context != null) {
                context.setStatus("Removed clip '" + selected.label() + "' (click Save Timeline to persist).");
            }
        }
    }

    @FXML
    private void onClearClips() {
        clips.clear();
        suggestNextStartTime(clipTrackCombo.getValue());
        if (context != null) {
            context.setStatus("Cleared timeline clips locally (click Save Timeline to persist).");
        }
    }

    @FXML
    private void onAutoAssemble() {
        if (currentProject == null) return;

        List<TimelineClipDto> assembled = new ArrayList<>();
        int order = 1;
        double videoCursor = 0.0;

        // 1. Populate V1 from shots (preferring approved takes, then latest takes, then storyboard panels)
        List<ShotDto> shots = currentProject.shots() == null ? List.of()
                : currentProject.shots().stream()
                .sorted(Comparator.comparingInt(ShotDto::orderIndex))
                .toList();
        List<TakeDto> takes = currentProject.takes() != null ? currentProject.takes() : List.of();
        List<StoryboardPanelDto> panels = currentProject.storyboardPanels() != null
                ? currentProject.storyboardPanels().stream()
                .sorted(Comparator.comparingInt(StoryboardPanelDto::orderIndex))
                .toList()
                : List.of();

        for (ShotDto shot : shots) {
            TakeDto take = findBestTakeForShot(shot, takes);
            StoryboardPanelDto panel = panels.stream()
                    .filter(p -> shot.id().equals(p.shotId()))
                    .findFirst().orElse(null);

            UUID verId = take != null ? take.mediaAssetVersionId()
                    : (panel != null ? panel.imageAssetVersionId() : null);
            double dur = take != null && take.durationSeconds() > 0 ? take.durationSeconds()
                    : (shot.brief() != null && shot.brief().durationSeconds() > 0 ? shot.brief().durationSeconds()
                    : (panel != null && panel.durationSeconds() > 0 ? panel.durationSeconds() : 4.0));
            String label = shot.shotCode() + (shot.title() != null && !shot.title().isBlank() ? " " + shot.title() : "");

            assembled.add(new TimelineClipDto(
                    UUID.randomUUID(), "V1", "VIDEO", order++,
                    take != null ? take.id() : null, verId, label,
                    videoCursor, dur, null
            ));

            if (panel != null && panel.dialogueNotes() != null && !panel.dialogueNotes().isBlank()) {
                assembled.add(new TimelineClipDto(
                        UUID.randomUUID(), "S1", "SUBTITLE", order++,
                        null, null, shot.shotCode() + " Dialogue",
                        videoCursor, dur, panel.dialogueNotes()
                ));
            }
            videoCursor += dur;
        }

        // Fallback to storyboard panels if no shots exist
        if (shots.isEmpty()) {
            for (StoryboardPanelDto panel : panels) {
                double dur = panel.durationSeconds() > 0 ? panel.durationSeconds() : 4.0;
                assembled.add(new TimelineClipDto(
                        UUID.randomUUID(), "V1", "VIDEO", order++,
                        null, panel.imageAssetVersionId(), nullSafe(panel.title()),
                        videoCursor, dur, null
                ));
                if (panel.dialogueNotes() != null && !panel.dialogueNotes().isBlank()) {
                    assembled.add(new TimelineClipDto(
                            UUID.randomUUID(), "S1", "SUBTITLE", order++,
                            null, null, nullSafe(panel.title()) + " Sub",
                            videoCursor, dur, panel.dialogueNotes()
                    ));
                }
                videoCursor += dur;
            }
        }

        // 2. Populate A1 / A2 from audio assets
        List<AssetDto> audioAssets = new ArrayList<>();
        if (currentProject.assets() != null) {
            for (AssetDto asset : currentProject.assets()) {
                boolean isAudioCat = asset.category() == AssetCategory.AUDIO;
                boolean hasAudioVer = asset.versions() != null && asset.versions().stream()
                        .anyMatch(v -> v.mimeType() != null && v.mimeType().toLowerCase(Locale.ROOT).startsWith("audio/"));
                if (isAudioCat || hasAudioVer) {
                    audioAssets.add(asset);
                }
            }
        }

        double a1Cursor = 0.0;
        double a2Cursor = 0.0;
        double defaultAudioDur = videoCursor > 0 ? Math.min(videoCursor, 6.0) : 5.0;
        for (int i = 0; i < audioAssets.size(); i++) {
            AssetDto audioAsset = audioAssets.get(i);
            AssetVersionDto ver = resolveLatestVersion(audioAsset);
            if (ver == null) continue;
            boolean primaryBed = (i == 0);
            String track = primaryBed ? "A1" : "A2";
            double start = primaryBed ? a1Cursor : a2Cursor;
            double dur = primaryBed && videoCursor > 0 ? videoCursor : defaultAudioDur;

            assembled.add(new TimelineClipDto(
                    UUID.randomUUID(), track, "AUDIO", order++,
                    null, ver.id(), audioAsset.name(),
                    start, dur, null
            ));
            if (primaryBed) a1Cursor += dur;
            else a2Cursor += dur;
        }

        clips.setAll(assembled);
        suggestNextStartTime(clipTrackCombo.getValue());
        appendLog("Auto-assembled " + assembled.size() + " clip(s) across V1/A1/A2/S1. Click 'Save Timeline' to persist.");
        if (context != null) {
            context.setStatus("Auto-assembled " + assembled.size() + " timeline clip(s).");
        }
    }

    @FXML
    private void onSaveTimeline() {
        if (context == null || currentProject == null) return;
        UUID projectId = currentProject.id();
        List<TimelineClipDto> normalized = new ArrayList<>();
        int idx = 1;
        for (TimelineClipDto c : clips) {
            normalized.add(new TimelineClipDto(
                    c.id() != null ? c.id() : UUID.randomUUID(),
                    c.trackName(),
                    c.trackType(),
                    idx++,
                    c.sourceTakeId(),
                    c.sourceAssetVersionId(),
                    c.label(),
                    c.startSeconds(),
                    c.durationSeconds(),
                    c.subtitleText()
            ));
        }

        context.runAsync("Saving timeline (" + normalized.size() + " clip(s))...",
                () -> context.client().saveTimeline(projectId, new SaveTimelineRequest(normalized)),
                saved -> {
                    appendLog("Saved timeline v" + saved.version() + " (" + normalized.size()
                            + " clip(s), total " + String.format(Locale.US, "%.2fs", saved.totalDurationSeconds()) + ").");
                    context.setStatus("Timeline saved (v" + saved.version() + ").");
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onExportTimeline() {
        if (context == null || currentProject == null) return;
        UUID projectId = currentProject.id();
        double fps = parsePositiveDouble(fpsField.getText(), 24.0);
        int width = parsePositiveInt(widthField.getText(), 1280);
        int height = parsePositiveInt(heightField.getText(), 720);
        String format = exportFormatCombo.getValue() != null ? exportFormatCombo.getValue() : "OTIO_JSON";
        String baseName = currentProject.title().replaceAll("[^A-Za-z0-9._-]", "_") + "-" + format.toLowerCase(Locale.ROOT);

        ExportMovieRequest req = new ExportMovieRequest(baseName, width, height, fps, format);
        context.runAsync("Exporting timeline (" + format + ", " + width + "x" + height + " @ " + fps + "fps)...",
                () -> context.client().exportMovie(projectId, req),
                result -> {
                    appendLog(String.format(Locale.US,
                            "TIMELINE EXPORT [%s]\n  Path:     %s\n  Size:     %d bytes\n  Duration: %.2fs\n  FFmpeg:   %s\n  Notes:    %s",
                            result.format(),
                            result.outputPath(),
                            result.byteSize(),
                            result.durationSeconds(),
                            result.ffmpegUsed() ? "Yes" : "No (OTIO fallback/manifest)",
                            nullSafe(result.summary())));
                    context.setStatus("Exported timeline: " + result.outputPath());
                });
    }

    @FXML
    private void onExportPortableZip() {
        if (context == null || currentProject == null) return;
        UUID projectId = currentProject.id();
        context.runAsync("Exporting portable project ZIP package...",
                () -> context.client().exportProjectPackage(projectId),
                pkg -> {
                    appendLog(String.format(Locale.US,
                            "PORTABLE ZIP EXPORT\n  Archive:   %s\n  Size:      %d bytes\n  Artifacts: %d\n  SHA-256:   %s",
                            pkg.archivePath(),
                            pkg.byteSize(),
                            pkg.artifactCount(),
                            pkg.sha256()));
                    context.setStatus("Exported portable ZIP: " + pkg.archivePath());
                });
    }

    // ---- Visual Multi-Track Canvas Rendering ----

    private void redrawTimeline() {
        if (timelineCanvas == null) return;
        renderedRects.clear();

        List<String> trackOrder = collectTrackOrder();
        double maxDuration = Math.max(15.0, computeTotalDuration() + 2.0);
        double viewportWidth = timelineScrollPane != null && timelineScrollPane.getViewportBounds() != null
                ? timelineScrollPane.getViewportBounds().getWidth()
                : 900.0;
        double canvasWidth = Math.max(Math.max(viewportWidth - 4.0, 760.0), GUTTER_WIDTH + maxDuration * PIXELS_PER_SECOND + 32.0);
        double canvasHeight = Math.max(RULER_HEIGHT + trackOrder.size() * TRACK_HEIGHT + 16.0, 195.0);

        timelineCanvas.setWidth(canvasWidth);
        timelineCanvas.setHeight(canvasHeight);

        GraphicsContext gc = timelineCanvas.getGraphicsContext2D();
        gc.clearRect(0, 0, canvasWidth, canvasHeight);

        // Background
        gc.setFill(Color.web("#F8FAFC"));
        gc.fillRect(0, 0, canvasWidth, canvasHeight);

        // Ruler bar
        gc.setFill(Color.web("#07152F"));
        gc.fillRect(0, 0, canvasWidth, RULER_HEIGHT);
        gc.setStroke(Color.web("#E9B66D"));
        gc.setLineWidth(1.5);
        gc.strokeLine(0, RULER_HEIGHT, canvasWidth, RULER_HEIGHT);

        gc.setFill(Color.web("#E9B66D"));
        gc.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        gc.fillText("TRACKS", 10, 18);

        // Second ticks & vertical gridlines
        int totalSecCeil = (int) Math.ceil(maxDuration);
        gc.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 10.5));
        for (int s = 0; s <= totalSecCeil; s++) {
            double x = GUTTER_WIDTH + s * PIXELS_PER_SECOND;
            gc.setStroke(Color.web("#E9B66D"));
            gc.setLineWidth(1.0);
            gc.strokeLine(x, RULER_HEIGHT - 8, x, RULER_HEIGHT);
            gc.setFill(Color.web("#E2E8F0"));
            gc.fillText(s + "s", x + 3, 15);

            gc.setStroke(Color.web("#E2E8F0"));
            gc.strokeLine(x, RULER_HEIGHT + 1, x, canvasHeight);

            double halfX = x + PIXELS_PER_SECOND * 0.5;
            if (halfX < canvasWidth) {
                gc.setStroke(Color.web("#475569"));
                gc.strokeLine(halfX, RULER_HEIGHT - 4, halfX, RULER_HEIGHT);
            }
        }

        // Track rows & gutter labels
        Map<String, Integer> trackIndexMap = new HashMap<>();
        for (int i = 0; i < trackOrder.size(); i++) {
            String trackName = trackOrder.get(i);
            trackIndexMap.put(trackName, i);
            double y = RULER_HEIGHT + i * TRACK_HEIGHT;

            gc.setFill(i % 2 == 0 ? Color.web("#FFFFFF") : Color.web("#F1F5F9"));
            gc.fillRect(GUTTER_WIDTH, y, canvasWidth - GUTTER_WIDTH, TRACK_HEIGHT);

            gc.setFill(trackName.startsWith("V") ? Color.web("#0E2247")
                    : (trackName.startsWith("A") ? Color.web("#134E4A") : Color.web("#334155")));
            gc.fillRect(0, y, GUTTER_WIDTH, TRACK_HEIGHT);

            gc.setStroke(Color.web("#CBD5E1"));
            gc.setLineWidth(1.0);
            gc.strokeLine(0, y + TRACK_HEIGHT, canvasWidth, y + TRACK_HEIGHT);

            gc.setFill(trackName.startsWith("V") ? Color.web("#E9B66D") : Color.WHITE);
            gc.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
            gc.fillText(trackName, 18, y + TRACK_HEIGHT / 2.0 + 4);
        }

        gc.setStroke(Color.web("#94A3B8"));
        gc.setLineWidth(1.2);
        gc.strokeLine(GUTTER_WIDTH, RULER_HEIGHT, GUTTER_WIDTH, canvasHeight);

        // Draw clip blocks
        TimelineClipDto selected = clipsTable != null ? clipsTable.getSelectionModel().getSelectedItem() : null;
        for (TimelineClipDto clip : clips) {
            Integer rowIdx = trackIndexMap.get(clip.trackName());
            if (rowIdx == null) continue;

            double x = GUTTER_WIDTH + Math.max(0.0, clip.startSeconds()) * PIXELS_PER_SECOND;
            double w = Math.max(26.0, clip.durationSeconds() * PIXELS_PER_SECOND);
            double y = RULER_HEIGHT + rowIdx * TRACK_HEIGHT + 5.0;
            double h = TRACK_HEIGHT - 10.0;

            boolean isSelected = selected != null && selected.equals(clip);
            String type = nullSafe(clip.trackType()).toUpperCase(Locale.ROOT);
            String track = nullSafe(clip.trackName()).toUpperCase(Locale.ROOT);

            Color fill;
            Color border;
            Color textColor;
            if ("VIDEO".equals(type) || track.startsWith("V")) {
                fill = Color.web("#07152F");       // Midnight Navy
                border = isSelected ? Color.web("#FFF2CC") : Color.web("#E9B66D"); // Luminous Gold
                textColor = Color.web("#F8FAFC");
            } else if ("AUDIO".equals(type) || track.startsWith("A")) {
                fill = "A2".equals(track) ? Color.web("#2C4A5E") : Color.web("#0F4C5C");
                border = isSelected ? Color.web("#E9B66D") : Color.web("#7DD3FC");
                textColor = Color.web("#F0FDFA");
            } else {
                fill = Color.web("#3B3355");
                border = isSelected ? Color.web("#FFFFFF") : Color.web("#E9B66D");
                textColor = Color.web("#F8FAFC");
            }

            gc.setFill(fill);
            gc.fillRoundRect(x, y, w, h, 6, 6);

            if ("AUDIO".equals(type) || track.startsWith("A")) {
                gc.setStroke(Color.web("#7DD3FC", 0.35));
                gc.setLineWidth(1.0);
                double midY = y + h * 0.65;
                for (double wx = x + 6; wx < x + w - 6; wx += 5) {
                    double amp = 3.0 + ((int) (wx * 7) % 6);
                    gc.strokeLine(wx, midY - amp, wx, midY + amp);
                }
            }

            gc.setStroke(border);
            gc.setLineWidth(isSelected ? 2.6 : 1.8);
            gc.strokeRoundRect(x, y, w, h, 6, 6);

            gc.save();
            gc.beginPath();
            gc.rect(x + 4, y + 2, Math.max(0, w - 8), h - 4);
            gc.clip();

            gc.setFill(textColor);
            gc.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
            gc.fillText(nullSafe(clip.label()), x + 7, y + 15);

            gc.setFill(Color.web("#E9B66D"));
            gc.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 10));
            gc.fillText(String.format(Locale.US, "%.1fs", clip.durationSeconds()), x + 7, y + 28);
            gc.restore();

            renderedRects.add(new RenderedClipRect(x, y, w, h, clip));
        }
    }

    private void handleCanvasClick(MouseEvent event) {
        for (int i = renderedRects.size() - 1; i >= 0; i--) {
            RenderedClipRect rect = renderedRects.get(i);
            if (rect.contains(event.getX(), event.getY())) {
                clipsTable.getSelectionModel().select(rect.clip());
                clipsTable.scrollTo(rect.clip());
                return;
            }
        }
    }

    // ---- Helpers ----

    private List<String> collectTrackOrder() {
        LinkedHashSet<String> tracks = new LinkedHashSet<>(List.of("V1", "A1", "A2", "S1"));
        for (TimelineClipDto c : clips) {
            if (c.trackName() != null && !c.trackName().isBlank()) {
                tracks.add(c.trackName());
            }
        }
        return new ArrayList<>(tracks);
    }

    private double computeTotalDuration() {
        double max = 0.0;
        for (TimelineClipDto c : clips) {
            max = Math.max(max, c.startSeconds() + c.durationSeconds());
        }
        return max;
    }

    private double computeTrackEnd(String trackName) {
        double end = 0.0;
        for (TimelineClipDto c : clips) {
            if (Objects.equals(trackName, c.trackName())) {
                end = Math.max(end, c.startSeconds() + c.durationSeconds());
            }
        }
        return end;
    }

    private void suggestNextStartTime(String trackName) {
        if (clipStartField != null && trackName != null) {
            clipStartField.setText(String.format(Locale.US, "%.1f", computeTrackEnd(trackName)));
        }
    }

    private void updateTimelineStats() {
        int ver = currentProject != null && currentProject.timeline() != null ? currentProject.timeline().version() : 0;
        double total = computeTotalDuration();
        timelineStatsBadge.setText(String.format(Locale.US, "v%d • %d clip%s • %.1fs",
                ver, clips.size(), clips.size() == 1 ? "" : "s", total));
    }

    private String resolveClipSource(TimelineClipDto clip) {
        if (clip.sourceTakeId() != null && takeLabelsById.containsKey(clip.sourceTakeId())) {
            return takeLabelsById.get(clip.sourceTakeId());
        }
        if (clip.sourceAssetVersionId() != null && versionLabelsById.containsKey(clip.sourceAssetVersionId())) {
            return versionLabelsById.get(clip.sourceAssetVersionId());
        }
        if (clip.sourceTakeId() != null) return "Take " + shortId(clip.sourceTakeId());
        if (clip.sourceAssetVersionId() != null) return "AssetVer " + shortId(clip.sourceAssetVersionId());
        return "—";
    }

    private static TakeDto findBestTakeForShot(ShotDto shot, List<TakeDto> takes) {
        if (takes == null || takes.isEmpty()) return null;
        if (shot.approvedTakeId() != null) {
            for (TakeDto t : takes) {
                if (shot.approvedTakeId().equals(t.id())) return t;
            }
        }
        TakeDto approved = null;
        TakeDto latest = null;
        for (TakeDto t : takes) {
            if (!shot.id().equals(t.shotId())) continue;
            if (t.approvalStatus() == ApprovalStatus.APPROVED) {
                approved = t;
            }
            if (latest == null || t.takeNumber() > latest.takeNumber()) {
                latest = t;
            }
        }
        return approved != null ? approved : latest;
    }

    private static AssetVersionDto resolveLatestVersion(AssetDto asset) {
        if (asset.versions() == null || asset.versions().isEmpty()) return null;
        if (asset.currentVersionId() != null) {
            for (AssetVersionDto v : asset.versions()) {
                if (asset.currentVersionId().equals(v.id())) return v;
            }
        }
        return asset.versions().get(asset.versions().size() - 1);
    }

    private void appendLog(String message) {
        String entry = "[" + Instant.now() + "] " + message + "\n\n";
        exportLogArea.appendText(entry);
    }

    private static double parsePositiveDouble(String text, double fallback) {
        if (text == null || text.isBlank()) return fallback;
        try {
            double v = Double.parseDouble(text.trim());
            return v > 0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseNonNegativeDouble(String text, double fallback) {
        if (text == null || text.isBlank()) return fallback;
        try {
            double v = Double.parseDouble(text.trim());
            return v >= 0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int parsePositiveInt(String text, int fallback) {
        if (text == null || text.isBlank()) return fallback;
        try {
            int v = Integer.parseInt(text.trim());
            return v > 0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String shortId(UUID id) {
        String s = id.toString();
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
