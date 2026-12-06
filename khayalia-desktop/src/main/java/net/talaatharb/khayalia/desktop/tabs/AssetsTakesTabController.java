package net.talaatharb.khayalia.desktop.tabs;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javafx.application.Platform;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.StringConverter;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Controller for the Assets, Provenance, Takes, Technical QC & Approvals workspace tab.
 */
public class AssetsTakesTabController implements StudioTabController {
    private static final Logger LOG = LoggerFactory.getLogger(AssetsTakesTabController.class);
    private static final String FILTER_ALL = "ALL";

    @FXML private Label summaryBadge;

    // Assets & Provenance
    @FXML private ComboBox<String> categoryFilterCombo;
    @FXML private Button importVersionButton;
    @FXML private TableView<AssetDto> assetsTable;
    @FXML private TableColumn<AssetDto, String> assetCategoryCol;
    @FXML private TableColumn<AssetDto, String> assetNameCol;
    @FXML private TableColumn<AssetDto, Number> assetVersionsCountCol;
    @FXML private TableColumn<AssetDto, String> assetTagsCol;
    @FXML private Label assetInfoLabel;
    @FXML private Label selectedAssetBadge;
    @FXML private TableView<AssetVersionDto> versionsTable;
    @FXML private TableColumn<AssetVersionDto, String> verNumCol;
    @FXML private TableColumn<AssetVersionDto, String> verLabelCol;
    @FXML private TableColumn<AssetVersionDto, String> verMimeCol;
    @FXML private TableColumn<AssetVersionDto, String> verSizeCol;
    @FXML private TableColumn<AssetVersionDto, String> verShaCol;
    @FXML private TableColumn<AssetVersionDto, String> verApprovalCol;
    @FXML private Button approveVersionButton;
    @FXML private Button rejectVersionButton;
    @FXML private Button loadPreviewButton;
    @FXML private Button playAudioButton;
    @FXML private Button stopAudioButton;
    @FXML private TextArea provenanceArea;
    @FXML private ImageView previewImageView;
    @FXML private Label previewStatusLabel;

    // Takes, Technical QC & Approvals
    @FXML private ComboBox<ShotDto> takeShotCombo;
    @FXML private ComboBox<AssetVersionChoice> takeAssetVersionCombo;
    @FXML private ComboBox<String> takeMethodCombo;
    @FXML private TextField takeLabelField;
    @FXML private TextField takeDurationField;
    @FXML private TextField takeNotesField;
    @FXML private TableView<TakeDto> takesTable;
    @FXML private TableColumn<TakeDto, String> takeShotCol;
    @FXML private TableColumn<TakeDto, String> takeNumCol;
    @FXML private TableColumn<TakeDto, String> takeLabelCol;
    @FXML private TableColumn<TakeDto, String> takeMethodCol;
    @FXML private TableColumn<TakeDto, String> takeQcStatusCol;
    @FXML private TableColumn<TakeDto, String> takeApprovalCol;
    @FXML private TableColumn<TakeDto, String> takeNotesCol;
    @FXML private Label selectedTakeBadge;
    @FXML private Button runQcButton;
    @FXML private TextField approvalCommentField;
    @FXML private Button approveTakeButton;
    @FXML private Button needsRevisionButton;
    @FXML private Button rejectTakeButton;
    @FXML private ListView<String> qcFindingsList;

    private StudioContext context;
    private ProjectDetail currentProject;
    private final Map<UUID, ShotDto> shotsById = new HashMap<>();
    private final Map<UUID, TechnicalQcResultDto> qcResultsByTakeId = new ConcurrentHashMap<>();
    private boolean suppressAssetSelection;
    private Clip activeAudioClip;

    private record AssetVersionChoice(UUID versionId, String displayName, String mimeType) {
        @Override
        public String toString() {
            return displayName;
        }
    }

    @FXML
    public void initialize() {
        setupCategoryFilter();
        setupAssetsTable();
        setupVersionsTable();
        setupTakeControls();
        setupTakesTable();
        setupQcFindingsList();
    }

    @Override
    public void bindContext(StudioContext context) {
        this.context = context;
    }

    @Override
    public void onProjectLoaded(ProjectDetail project) {
        this.currentProject = project;
        stopActiveAudio();
        if (project == null) {
            assetsTable.getItems().clear();
            versionsTable.getItems().clear();
            takesTable.getItems().clear();
            qcFindingsList.getItems().clear();
            summaryBadge.setText("0 Assets • 0 Takes");
            return;
        }

        UUID prevAssetId = selectedAsset() != null ? selectedAsset().id() : null;
        UUID prevVersionId = selectedVersion() != null ? selectedVersion().id() : null;
        UUID prevTakeId = selectedTake() != null ? selectedTake().id() : null;

        shotsById.clear();
        if (project.shots() != null) {
            for (ShotDto shot : project.shots()) {
                shotsById.put(shot.id(), shot);
            }
        }

        int assetCount = project.assets() == null ? 0 : project.assets().size();
        int takeCount = project.takes() == null ? 0 : project.takes().size();
        summaryBadge.setText(assetCount + " Asset" + (assetCount == 1 ? "" : "s")
                + " • " + takeCount + " Take" + (takeCount == 1 ? "" : "s"));

        applyAssetFilter(prevAssetId, prevVersionId);
        populateTakeCombos(project);

        List<TakeDto> takes = project.takes() != null ? project.takes() : List.of();
        takesTable.getItems().setAll(takes);
        if (prevTakeId != null) {
            takes.stream().filter(t -> t.id().equals(prevTakeId)).findFirst()
                    .ifPresent(t -> takesTable.getSelectionModel().select(t));
        } else if (!takes.isEmpty()) {
            takesTable.getSelectionModel().selectFirst();
        } else {
            onTakeSelected(null);
        }
    }

    private void setupCategoryFilter() {
        categoryFilterCombo.getItems().add(FILTER_ALL);
        for (AssetCategory cat : AssetCategory.values()) {
            categoryFilterCombo.getItems().add(cat.name());
        }
        categoryFilterCombo.setValue(FILTER_ALL);
        categoryFilterCombo.valueProperty().addListener((obs, oldVal, newVal) -> applyAssetFilter(null, null));
    }

    private void setupAssetsTable() {
        assetCategoryCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().category() != null ? c.getValue().category().name() : ""));
        assetNameCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().name())));
        assetVersionsCountCol.setCellValueFactory(c -> new SimpleIntegerProperty(
                c.getValue().versions() == null ? 0 : c.getValue().versions().size()));
        assetTagsCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().tags() == null ? "" : String.join(", ", c.getValue().tags())));

        assetsTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (!suppressAssetSelection) {
                onAssetSelected(newVal, null);
            }
        });
    }

    private void setupVersionsTable() {
        verNumCol.setCellValueFactory(c -> new SimpleStringProperty("v" + c.getValue().versionNumber()));
        verLabelCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().label())));
        verMimeCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().mimeType())));
        verSizeCol.setCellValueFactory(c -> new SimpleStringProperty(formatBytes(c.getValue().byteSize())));
        verShaCol.setCellValueFactory(c -> new SimpleStringProperty(shortSha(c.getValue().sha256())));
        verApprovalCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().approvalStatus() != null ? c.getValue().approvalStatus().name() : ""));

        versionsTable.getSelectionModel().selectedItemProperty()
                .addListener((obs, oldVal, newVal) -> onVersionSelected(newVal));
    }

    private void setupTakeControls() {
        takeShotCombo.setConverter(new StringConverter<>() {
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

        takeMethodCombo.getItems().setAll("IMPORTED", "IMAGE_GEN", "VIDEO_GEN", "AUDIO", "BLENDER", "HYBRID");
        takeMethodCombo.setValue("IMPORTED");
    }

    private void setupTakesTable() {
        takeShotCol.setCellValueFactory(c -> {
            ShotDto shot = shotsById.get(c.getValue().shotId());
            String code = shot != null ? shot.shotCode() : shortId(c.getValue().shotId());
            return new SimpleStringProperty(code);
        });
        takeNumCol.setCellValueFactory(c -> new SimpleStringProperty("#" + c.getValue().takeNumber()));
        takeLabelCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().label())));
        takeMethodCol.setCellValueFactory(c -> new SimpleStringProperty(nullSafe(c.getValue().productionMethod())));
        takeQcStatusCol.setCellValueFactory(c -> new SimpleStringProperty(resolveQcStatus(c.getValue())));
        takeApprovalCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().approvalStatus() != null ? c.getValue().approvalStatus().name() : ""));
        takeNotesCol.setCellValueFactory(c -> new SimpleStringProperty(resolveTakeNotes(c.getValue())));

        takesTable.getSelectionModel().selectedItemProperty()
                .addListener((obs, oldVal, newVal) -> onTakeSelected(newVal));
    }

    private void setupQcFindingsList() {
        qcFindingsList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setTextFill(Color.BLACK);
                } else {
                    setText(item);
                    setWrapText(true);
                    if (item.startsWith("[PASS]") || item.contains("APPROVE")) {
                        setTextFill(Color.web("#166534"));
                    } else if (item.startsWith("[FAIL]") || item.contains("REJECT") || item.contains("REQUEST_CHANGES")) {
                        setTextFill(Color.web("#991B1B"));
                    } else {
                        setTextFill(Color.web("#1E293B"));
                    }
                }
            }
        });
    }

    private void applyAssetFilter(UUID selectAssetId, UUID selectVersionId) {
        if (currentProject == null || currentProject.assets() == null) {
            assetsTable.getItems().clear();
            onAssetSelected(null, null);
            return;
        }
        String selectedCat = categoryFilterCombo.getValue();
        List<AssetDto> filtered = currentProject.assets().stream()
                .filter(a -> selectedCat == null || FILTER_ALL.equals(selectedCat)
                        || (a.category() != null && a.category().name().equals(selectedCat)))
                .toList();

        suppressAssetSelection = true;
        AssetDto toSelect = null;
        try {
            assetsTable.getItems().setAll(filtered);
            if (selectAssetId != null) {
                toSelect = filtered.stream().filter(a -> a.id().equals(selectAssetId)).findFirst().orElse(null);
            }
            if (toSelect == null && !filtered.isEmpty()) {
                toSelect = filtered.get(0);
            }
            if (toSelect != null) {
                assetsTable.getSelectionModel().select(toSelect);
            }
        } finally {
            suppressAssetSelection = false;
        }
        onAssetSelected(toSelect, selectVersionId);
    }

    private void onAssetSelected(AssetDto asset, UUID preferredVersionId) {
        importVersionButton.setDisable(asset == null);
        if (asset == null) {
            selectedAssetBadge.setText("No asset selected");
            assetInfoLabel.setText("Select an asset to inspect versions and provenance.");
            versionsTable.getItems().clear();
            onVersionSelected(null);
            return;
        }

        selectedAssetBadge.setText(asset.name() + " (" + asset.category() + ")");
        String desc = asset.description() != null && !asset.description().isBlank()
                ? asset.description()
                : "No description provided.";
        assetInfoLabel.setText(desc);

        List<AssetVersionDto> versions = asset.versions() != null ? asset.versions() : List.of();
        versionsTable.getItems().setAll(versions);

        AssetVersionDto verToSelect = null;
        if (preferredVersionId != null) {
            verToSelect = versions.stream().filter(v -> v.id().equals(preferredVersionId)).findFirst().orElse(null);
        }
        if (verToSelect == null && asset.currentVersionId() != null) {
            verToSelect = versions.stream().filter(v -> v.id().equals(asset.currentVersionId())).findFirst().orElse(null);
        }
        if (verToSelect == null && !versions.isEmpty()) {
            verToSelect = versions.get(versions.size() - 1);
        }
        if (verToSelect != null) {
            versionsTable.getSelectionModel().select(verToSelect);
        } else {
            onVersionSelected(null);
        }
    }

    private void onVersionSelected(AssetVersionDto version) {
        stopActiveAudio();
        boolean hasVersion = version != null;
        approveVersionButton.setDisable(!hasVersion);
        rejectVersionButton.setDisable(!hasVersion);
        loadPreviewButton.setDisable(!hasVersion);

        if (!hasVersion) {
            provenanceArea.clear();
            previewImageView.setImage(null);
            previewStatusLabel.setText("Select an image or audio version to preview.");
            previewStatusLabel.setVisible(true);
            playAudioButton.setDisable(true);
            return;
        }

        provenanceArea.setText(formatProvenance(version));

        String mime = nullSafe(version.mimeType()).toLowerCase(Locale.ROOT);
        if (mime.startsWith("image/")) {
            playAudioButton.setDisable(true);
            loadImagePreview(version);
        } else if (mime.startsWith("audio/")) {
            previewImageView.setImage(null);
            previewStatusLabel.setText("Audio asset: " + nullSafe(version.fileName())
                    + "\n(" + mime + ", " + formatBytes(version.byteSize()) + ")\nClick 'Play WAV' to audition.");
            previewStatusLabel.setVisible(true);
            playAudioButton.setDisable(false);
        } else {
            previewImageView.setImage(null);
            previewStatusLabel.setText("File: " + nullSafe(version.fileName())
                    + "\nMIME: " + mime + "\nSize: " + formatBytes(version.byteSize()));
            previewStatusLabel.setVisible(true);
            playAudioButton.setDisable(true);
        }
    }

    private void loadImagePreview(AssetVersionDto version) {
        if (context == null || currentProject == null) return;
        UUID projectId = currentProject.id();
        UUID versionId = version.id();
        previewImageView.setImage(null);
        previewStatusLabel.setText("Loading image preview...");
        previewStatusLabel.setVisible(true);

        context.runAsync("Loading preview for " + nullSafe(version.fileName()) + "...", () -> {
            Map<String, String> payload = context.client().getAssetVersionContent(projectId, versionId);
            String b64 = payload != null ? payload.get("base64Content") : null;
            if (b64 == null || b64.isBlank()) {
                throw new IllegalStateException("No media content returned for version " + versionId);
            }
            return Base64.getDecoder().decode(b64);
        }, bytes -> {
            AssetVersionDto current = selectedVersion();
            if (current == null || !current.id().equals(versionId)) {
                return;
            }
            Image img = new Image(new ByteArrayInputStream(bytes));
            if (img.isError()) {
                previewStatusLabel.setText("Could not decode image: " + nullSafe(version.fileName()));
                previewStatusLabel.setVisible(true);
            } else {
                previewImageView.setImage(img);
                previewStatusLabel.setVisible(false);
                context.setStatus("Loaded preview for " + nullSafe(version.fileName()));
            }
        }, err -> {
            previewImageView.setImage(null);
            previewStatusLabel.setText("Preview unavailable: " + StudioContext.rootMessage(err));
            previewStatusLabel.setVisible(true);
        });
    }

    private void populateTakeCombos(ProjectDetail project) {
        ShotDto prevShot = takeShotCombo.getValue();
        List<ShotDto> shots = project.shots() != null ? project.shots() : List.of();
        takeShotCombo.getItems().setAll(shots);
        if (prevShot != null) {
            shots.stream().filter(s -> s.id().equals(prevShot.id())).findFirst()
                    .ifPresent(takeShotCombo::setValue);
        }
        if (takeShotCombo.getValue() == null && !shots.isEmpty()) {
            takeShotCombo.setValue(shots.get(0));
        }

        List<AssetVersionChoice> choices = new ArrayList<>();
        if (project.assets() != null) {
            for (AssetDto asset : project.assets()) {
                if (asset.versions() == null) continue;
                for (AssetVersionDto ver : asset.versions()) {
                    String display = asset.name() + " v" + ver.versionNumber()
                            + " [" + nullSafe(ver.mimeType()) + "]"
                            + (ver.label() != null && !ver.label().isBlank() ? " - " + ver.label() : "");
                    choices.add(new AssetVersionChoice(ver.id(), display, ver.mimeType()));
                }
            }
        }
        AssetVersionChoice prevChoice = takeAssetVersionCombo.getValue();
        takeAssetVersionCombo.getItems().setAll(choices);
        if (prevChoice != null) {
            choices.stream().filter(c -> c.versionId().equals(prevChoice.versionId())).findFirst()
                    .ifPresent(takeAssetVersionCombo::setValue);
        }
    }

    private void onTakeSelected(TakeDto take) {
        boolean hasTake = take != null;
        runQcButton.setDisable(!hasTake);
        approveTakeButton.setDisable(!hasTake);
        needsRevisionButton.setDisable(!hasTake);
        rejectTakeButton.setDisable(!hasTake);
        qcFindingsList.getItems().clear();

        if (!hasTake) {
            selectedTakeBadge.setText("No take selected");
            return;
        }

        ShotDto shot = shotsById.get(take.shotId());
        String shotLabel = shot != null ? shot.shotCode() : shortId(take.shotId());
        selectedTakeBadge.setText(shotLabel + " • Take #" + take.takeNumber()
                + " (" + (take.approvalStatus() != null ? take.approvalStatus() : "DRAFT") + ")");

        List<String> items = new ArrayList<>();
        TechnicalQcResultDto latestQc = qcResultsByTakeId.get(take.id());
        if (latestQc != null && latestQc.checks() != null) {
            items.add("Latest Technical QC (" + (latestQc.passed() ? "PASSED" : "FAILED")
                    + " @ " + latestQc.evaluatedAt() + ")");
            for (TechnicalQcCheck check : latestQc.checks()) {
                items.add((check.passed() ? "[PASS] " : "[FAIL] ") + check.name() + " — " + nullSafe(check.detail()));
            }
        }

        if (take.reviews() != null && !take.reviews().isEmpty()) {
            for (ReviewDto review : take.reviews()) {
                String header = "[" + review.reviewType() + " / " + review.decision() + "] "
                        + nullSafe(review.reviewer()) + ": " + nullSafe(review.summary());
                items.add(header);
                if (review.findings() != null) {
                    for (String finding : review.findings()) {
                        items.add("  " + finding);
                    }
                }
            }
        }

        if (items.isEmpty()) {
            items.add("No technical QC runs or reviews yet. Click 'Run Technical QC'.");
        }
        qcFindingsList.getItems().setAll(items);
    }

    // ---- Actions: Assets & Provenance ----

    @FXML
    private void onRefresh() {
        if (context != null) {
            context.reloadCurrentProject();
        }
    }

    @FXML
    private void onNewAsset() {
        if (context == null || currentProject == null) return;

        Dialog<CreateAssetRequest> dialog = new Dialog<>();
        dialog.setTitle("New Asset");
        dialog.setHeaderText("Create a versioned project asset");
        ButtonType createBtn = new ButtonType("Create", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(createBtn, ButtonType.CANCEL);

        ComboBox<AssetCategory> catCombo = new ComboBox<>();
        catCombo.getItems().setAll(AssetCategory.values());
        catCombo.setValue(AssetCategory.GENERAL);

        TextField nameField = new TextField();
        nameField.setPromptText("Asset name (e.g. Layla Reference Sheet)");
        TextField descField = new TextField();
        descField.setPromptText("Short description");
        TextField tagsField = new TextField();
        tagsField.setPromptText("Comma-separated tags (e.g. hero, character, approved)");

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.setPadding(new Insets(12));
        grid.addRow(0, new Label("Category:"), catCombo);
        grid.addRow(1, new Label("Name:"), nameField);
        grid.addRow(2, new Label("Description:"), descField);
        grid.addRow(3, new Label("Tags:"), tagsField);
        dialog.getDialogPane().setContent(grid);

        dialog.setResultConverter(btn -> {
            if (btn != createBtn) return null;
            String name = nameField.getText() == null ? "" : nameField.getText().trim();
            if (name.isEmpty()) return null;
            List<String> tags = Arrays.stream((tagsField.getText() == null ? "" : tagsField.getText()).split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
            return new CreateAssetRequest(catCombo.getValue(), name, descField.getText(), tags);
        });

        dialog.showAndWait().ifPresent(req -> {
            UUID projectId = currentProject.id();
            context.runAsync("Creating asset '" + req.name() + "'...",
                    () -> context.client().createAsset(projectId, req),
                    created -> {
                        context.setStatus("Created asset: " + created.name());
                        context.reloadCurrentProject();
                    });
        });
    }

    @FXML
    private void onImportFileAsVersion() {
        AssetDto asset = selectedAsset();
        if (context == null || currentProject == null || asset == null) return;

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Import File as New Asset Version");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("All Media & Assets", "*.*"),
                new FileChooser.ExtensionFilter("Images", "*.png", "*.jpg", "*.jpeg", "*.webp", "*.bmp"),
                new FileChooser.ExtensionFilter("Audio", "*.wav", "*.mp3", "*.ogg", "*.flac"),
                new FileChooser.ExtensionFilter("Video", "*.mp4", "*.mov", "*.mkv")
        );
        Window owner = assetsTable.getScene() != null ? assetsTable.getScene().getWindow() : null;
        File file = chooser.showOpenDialog(owner);
        if (file == null) return;

        UUID projectId = currentProject.id();
        UUID assetId = asset.id();
        String fileName = file.getName();

        context.runAsync("Importing " + fileName + " as new version...", () -> {
            try {
                byte[] bytes = Files.readAllBytes(file.toPath());
                String mimeType = detectMimeType(file);
                String base64 = Base64.getEncoder().encodeToString(bytes);
                ProvenanceDto provenance = new ProvenanceDto(
                        "IMPORTED",
                        "local-file-import",
                        null,
                        null,
                        null,
                        null,
                        Map.of("sourceFile", fileName, "byteSize", bytes.length),
                        List.of(),
                        null,
                        "PROJECT_OWNED",
                        System.getProperty("user.name", "studio-user"),
                        Instant.now()
                );
                CreateAssetVersionRequest req = new CreateAssetVersionRequest(
                        "Imported " + fileName,
                        mimeType,
                        fileName,
                        base64,
                        provenance
                );
                return context.client().createAssetVersion(projectId, assetId, req);
            } catch (Exception e) {
                throw new RuntimeException("Failed to import file " + fileName + ": " + e.getMessage(), e);
            }
        }, created -> {
            context.setStatus("Uploaded v" + created.versionNumber() + " (" + created.fileName() + ")");
            context.reloadCurrentProject();
        });
    }

    @FXML
    private void onApproveVersion() {
        decideVersionApproval(ApprovalStatus.APPROVED, "Approved in Assets & QC tab");
    }

    @FXML
    private void onRejectVersion() {
        decideVersionApproval(ApprovalStatus.REJECTED, "Rejected in Assets & QC tab");
    }

    private void decideVersionApproval(ApprovalStatus status, String comment) {
        AssetVersionDto ver = selectedVersion();
        if (context == null || currentProject == null || ver == null) return;
        UUID projectId = currentProject.id();
        UUID versionId = ver.id();
        context.runAsync("Updating asset version status to " + status + "...",
                () -> context.client().approveAssetVersion(projectId, versionId, new ApproveArtifactRequest(status, comment)),
                updated -> {
                    context.setStatus("Asset version v" + updated.versionNumber() + " marked " + updated.approvalStatus());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onLoadPreview() {
        AssetVersionDto ver = selectedVersion();
        if (ver != null) {
            onVersionSelected(ver);
        }
    }

    @FXML
    private void onPlayAudio() {
        AssetVersionDto ver = selectedVersion();
        if (context == null || currentProject == null || ver == null) return;
        stopActiveAudio();

        UUID projectId = currentProject.id();
        UUID versionId = ver.id();
        playAudioButton.setDisable(true);
        previewStatusLabel.setText("Downloading audio: " + nullSafe(ver.fileName()) + "...");
        previewStatusLabel.setVisible(true);

        context.runAsync("Downloading audio " + nullSafe(ver.fileName()) + "...", () -> {
            Map<String, String> payload = context.client().getAssetVersionContent(projectId, versionId);
            String b64 = payload != null ? payload.get("base64Content") : null;
            if (b64 == null || b64.isBlank()) {
                throw new IllegalStateException("Audio payload is empty.");
            }
            byte[] bytes = Base64.getDecoder().decode(b64);
            try {
                AudioInputStream ais = AudioSystem.getAudioInputStream(new BufferedInputStream(new ByteArrayInputStream(bytes)));
                Clip clip = AudioSystem.getClip();
                clip.open(ais);
                return clip;
            } catch (Exception e) {
                throw new RuntimeException("Unable to play audio stream (" + ver.mimeType() + "): " + e.getMessage(), e);
            }
        }, clip -> {
            activeAudioClip = clip;
            clip.addLineListener(event -> {
                if (event.getType() == LineEvent.Type.STOP) {
                    clip.close();
                    Platform.runLater(() -> {
                        if (activeAudioClip == clip) {
                            activeAudioClip = null;
                        }
                        stopAudioButton.setDisable(true);
                        AssetVersionDto cur = selectedVersion();
                        boolean isAudio = cur != null && nullSafe(cur.mimeType()).toLowerCase(Locale.ROOT).startsWith("audio/");
                        playAudioButton.setDisable(!isAudio);
                        if (isAudio) {
                            previewStatusLabel.setText("Playback finished: " + nullSafe(cur.fileName()));
                        }
                    });
                }
            });
            stopAudioButton.setDisable(false);
            previewStatusLabel.setText("Playing WAV: " + nullSafe(ver.fileName()));
            context.setStatus("Playing audio: " + nullSafe(ver.fileName()));
            clip.start();
        }, err -> {
            playAudioButton.setDisable(false);
            stopAudioButton.setDisable(true);
            previewStatusLabel.setText("Audio playback failed: " + StudioContext.rootMessage(err));
            context.showError(err);
        });
    }

    @FXML
    private void onStopAudio() {
        stopActiveAudio();
        AssetVersionDto cur = selectedVersion();
        if (cur != null && nullSafe(cur.mimeType()).toLowerCase(Locale.ROOT).startsWith("audio/")) {
            playAudioButton.setDisable(false);
            previewStatusLabel.setText("Playback stopped: " + nullSafe(cur.fileName()));
        }
    }

    private void stopActiveAudio() {
        Clip clip = activeAudioClip;
        activeAudioClip = null;
        if (clip != null) {
            try {
                if (clip.isRunning()) {
                    clip.stop();
                }
                clip.close();
            } catch (Exception ex) {
                LOG.debug("Ignoring clip stop exception", ex);
            }
        }
        if (stopAudioButton != null) {
            stopAudioButton.setDisable(true);
        }
    }

    // ---- Actions: Takes, QC & Approvals ----

    @FXML
    private void onCreateTake() {
        if (context == null || currentProject == null) return;
        ShotDto shot = takeShotCombo.getValue();
        if (shot == null) {
            context.setStatus("Select a shot before creating a take.");
            return;
        }
        AssetVersionChoice versionChoice = takeAssetVersionCombo.getValue();
        String method = takeMethodCombo.getValue() != null ? takeMethodCombo.getValue() : "IMPORTED";
        String label = takeLabelField.getText() == null || takeLabelField.getText().isBlank()
                ? shot.shotCode() + " Take"
                : takeLabelField.getText().trim();
        double duration = parsePositiveDouble(takeDurationField.getText(),
                shot.brief() != null && shot.brief().durationSeconds() > 0 ? shot.brief().durationSeconds() : 4.0);
        String notes = takeNotesField.getText() == null ? "" : takeNotesField.getText().trim();

        Map<String, Object> params = new LinkedHashMap<>();
        if (!notes.isEmpty()) {
            params.put("notes", notes);
        }
        ProvenanceDto provenance = new ProvenanceDto(
                "HUMAN",
                "khayalia-desktop",
                null,
                null,
                null,
                null,
                params,
                versionChoice != null ? List.of(versionChoice.versionId()) : List.of(),
                null,
                "PROJECT_OWNED",
                System.getProperty("user.name", "studio-user"),
                Instant.now()
        );
        CreateTakeRequest req = new CreateTakeRequest(
                shot.id(),
                method,
                label,
                versionChoice != null ? versionChoice.versionId() : null,
                duration,
                provenance
        );
        UUID projectId = currentProject.id();
        context.runAsync("Creating take '" + label + "'...",
                () -> context.client().createTake(projectId, req),
                created -> {
                    takeLabelField.clear();
                    takeNotesField.clear();
                    context.setStatus("Created take #" + created.takeNumber() + " for " + shot.shotCode());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onRunTechnicalQc() {
        TakeDto take = selectedTake();
        if (context == null || currentProject == null || take == null) return;
        UUID projectId = currentProject.id();
        UUID takeId = take.id();
        context.runAsync("Running Technical QC on Take #" + take.takeNumber() + "...",
                () -> context.client().runTechnicalQc(projectId, takeId),
                qcResult -> {
                    qcResultsByTakeId.put(takeId, qcResult);
                    context.setStatus("Technical QC " + (qcResult.passed() ? "PASSED" : "FAILED")
                            + " (" + qcResult.checks().size() + " checks)");
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onApproveTake() {
        decideTakeApproval(ApprovalStatus.APPROVED, "Approved");
    }

    @FXML
    private void onNeedsRevisionTake() {
        decideTakeApproval(ApprovalStatus.REVIEW, "Needs revision");
    }

    @FXML
    private void onRejectTake() {
        decideTakeApproval(ApprovalStatus.REJECTED, "Rejected");
    }

    private void decideTakeApproval(ApprovalStatus status, String defaultComment) {
        TakeDto take = selectedTake();
        if (context == null || currentProject == null || take == null) return;
        String comment = approvalCommentField.getText();
        String finalComment = (comment == null || comment.isBlank()) ? defaultComment : comment.trim();
        UUID projectId = currentProject.id();
        UUID takeId = take.id();

        context.runAsync("Recording decision (" + status + ") for Take #" + take.takeNumber() + "...",
                () -> context.client().approveTake(projectId, takeId, new ApproveArtifactRequest(status, finalComment)),
                updated -> {
                    approvalCommentField.clear();
                    context.setStatus("Take #" + updated.takeNumber() + " updated to " + updated.approvalStatus());
                    context.reloadCurrentProject();
                });
    }

    // ---- Helpers ----

    private AssetDto selectedAsset() {
        return assetsTable != null ? assetsTable.getSelectionModel().getSelectedItem() : null;
    }

    private AssetVersionDto selectedVersion() {
        return versionsTable != null ? versionsTable.getSelectionModel().getSelectedItem() : null;
    }

    private TakeDto selectedTake() {
        return takesTable != null ? takesTable.getSelectionModel().getSelectedItem() : null;
    }

    private String resolveQcStatus(TakeDto take) {
        TechnicalQcResultDto cached = qcResultsByTakeId.get(take.id());
        if (cached != null) {
            return cached.passed() ? "PASS" : "FAIL";
        }
        if (take.reviews() != null) {
            for (int i = take.reviews().size() - 1; i >= 0; i--) {
                ReviewDto r = take.reviews().get(i);
                if (r.reviewType() == ReviewType.TECHNICAL_QC) {
                    boolean failed = "REQUEST_CHANGES".equalsIgnoreCase(r.decision())
                            || "REJECT".equalsIgnoreCase(r.decision())
                            || (r.findings() != null && r.findings().stream().anyMatch(f -> f.startsWith("[FAIL]")));
                    return failed ? "FAIL" : "PASS";
                }
            }
        }
        return "NOT RUN";
    }

    private static String resolveTakeNotes(TakeDto take) {
        if (take.provenance() != null && take.provenance().parameters() != null) {
            Object note = take.provenance().parameters().get("notes");
            if (note != null && !note.toString().isBlank()) {
                return note.toString();
            }
        }
        if (take.reviews() != null && !take.reviews().isEmpty()) {
            ReviewDto latest = take.reviews().get(take.reviews().size() - 1);
            return nullSafe(latest.summary());
        }
        return "";
    }

    private static String formatProvenance(AssetVersionDto v) {
        ProvenanceDto p = v.provenance();
        StringBuilder sb = new StringBuilder();
        sb.append("Version:    v").append(v.versionNumber()).append(" (").append(nullSafe(v.label())).append(")\n");
        sb.append("File Name:  ").append(nullSafe(v.fileName())).append("\n");
        sb.append("MIME Type:  ").append(nullSafe(v.mimeType())).append("\n");
        sb.append("File Size:  ").append(formatBytes(v.byteSize())).append(" (").append(v.byteSize()).append(" bytes)\n");
        sb.append("SHA-256:    ").append(nullSafe(v.sha256())).append("\n");
        sb.append("Created At: ").append(v.createdAt() != null ? v.createdAt() : "n/a").append("\n");
        sb.append("--------------------------------------------------\n");
        if (p == null) {
            sb.append("No provenance metadata recorded.");
        } else {
            sb.append("Origin:     ").append(nullSafe(p.origin())).append("\n");
            sb.append("Provider:   ").append(nullSafe(p.providerId())).append("\n");
            sb.append("Model ID:   ").append(nullSafe(p.modelId())).append("\n");
            sb.append("Seed:       ").append(p.seed() != null ? p.seed() : "n/a").append("\n");
            sb.append("Created By: ").append(nullSafe(p.author())).append("\n");
            sb.append("License:    ").append(nullSafe(p.license())).append("\n");
            sb.append("Generated:  ").append(p.generatedAt() != null ? p.generatedAt() : "n/a").append("\n");
            if (p.prompt() != null && !p.prompt().isBlank()) {
                sb.append("Prompt:\n  ").append(p.prompt()).append("\n");
            }
            if (p.negativePrompt() != null && !p.negativePrompt().isBlank()) {
                sb.append("Negative Prompt:\n  ").append(p.negativePrompt()).append("\n");
            }
            if (p.parameters() != null && !p.parameters().isEmpty()) {
                sb.append("Parameters: ").append(p.parameters()).append("\n");
            }
        }
        return sb.toString();
    }

    private static String detectMimeType(File file) {
        try {
            String probed = Files.probeContentType(file.toPath());
            if (probed != null && !probed.isBlank()) return probed;
        } catch (Exception ignored) {
            // Fall through to extension lookup
        }
        String lower = file.getName().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".wav")) return "audio/wav";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".ogg")) return "audio/ogg";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb);
        return String.format(Locale.US, "%.2f MB", kb / 1024.0);
    }

    private static String shortSha(String sha) {
        if (sha == null || sha.isBlank()) return "";
        return sha.length() <= 12 ? sha : sha.substring(0, 12) + "…";
    }

    private static String shortId(UUID id) {
        if (id == null) return "";
        String s = id.toString();
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    private static double parsePositiveDouble(String text, double fallback) {
        if (text == null || text.isBlank()) return fallback;
        try {
            double val = Double.parseDouble(text.trim());
            return val > 0 ? val : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
