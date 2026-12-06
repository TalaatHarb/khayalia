package net.talaatharb.khayalia.desktop.tabs;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditMode;
import net.talaatharb.khayalia.dto.MediaDtos.ImageEditRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageGenerateRequest;
import net.talaatharb.khayalia.dto.MediaDtos.ImageModelInfo;
import net.talaatharb.khayalia.dto.MediaDtos.ImageResultDto;
import net.talaatharb.khayalia.dto.ProductionDtos.AssetCategory;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateStoryboardPanelRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.StoryboardPanelDto;

/**
 * Controller for the Storyboards & Art tab (image-gen inspired Image Studio).
 */
public class StoryboardImageTabController implements StudioTabController {

    private static final List<Integer> PRESET_SIZES = List.of(512, 640, 768, 1024);

    @FXML private Label panelCountBadge;
    @FXML private ListView<StoryboardPanelDto> panelListView;
    @FXML private Label selectedPanelHintLabel;

    @FXML private Label modelLocalityBadge;
    @FXML private ComboBox<ImageModelInfo> modelComboBox;
    @FXML private Label modelNotesLabel;

    @FXML private TextArea promptTextArea;
    @FXML private TextField negativePromptField;
    @FXML private ComboBox<Integer> widthComboBox;
    @FXML private ComboBox<Integer> heightComboBox;
    @FXML private Spinner<Integer> stepsSpinner;
    @FXML private Spinner<Double> guidanceSpinner;
    @FXML private TextField seedField;
    @FXML private ComboBox<AssetCategory> assetCategoryComboBox;
    @FXML private TextField assetNameField;
    @FXML private CheckBox saveAsAssetCheck;
    @FXML private CheckBox attachToPanelCheck;

    @FXML private TabPane modeTabPane;
    @FXML private Tab generateModeTab;
    @FXML private Tab editModeTab;
    @FXML private Button generateButton;

    @FXML private ComboBox<ImageEditMode> editModeComboBox;
    @FXML private Slider strengthSlider;
    @FXML private Label strengthValueLabel;
    @FXML private Label editInputStatusLabel;
    @FXML private VBox maskControlsBox;
    @FXML private Button pickMaskButton;
    @FXML private Button clearMaskButton;
    @FXML private Label maskStatusLabel;
    @FXML private Button editButton;

    @FXML private Label previewSizeBadge;
    @FXML private ScrollPane previewScrollPane;
    @FXML private Label previewPlaceholderLabel;
    @FXML private ImageView previewImageView;
    @FXML private Label metadataLabel;
    @FXML private Button savePngButton;

    private StudioContext context;
    private ProjectDetail currentProject;
    private boolean modelsLoaded;

    private byte[] lastResultBytes;
    private UUID lastSavedVersionId;

    private byte[] editInputBytes;
    private UUID editInputAssetVersionId;
    private byte[] editMaskBytes;

    @FXML
    public void initialize() {
        setupPanelList();
        setupModelCombo();
        setupGenerationControls();
        setupEditControls();
        setupPreviewScaling();
    }

    private void setupPanelList() {
        panelListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(StoryboardPanelDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    String status = item.imageAssetVersionId() != null ? "[Linked Image]" : "[No Image]";
                    String caption = item.title() != null ? item.title() : "Untitled Panel";
                    String promptSnippet = item.visualPrompt() != null && !item.visualPrompt().isBlank()
                            ? "\n" + truncate(item.visualPrompt(), 70)
                            : "";
                    setText(String.format("#%d  %s  %s%s", item.orderIndex(), caption, status, promptSnippet));
                }
            }
        });

        panelListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null) {
                onPanelSelected(selected);
            }
        });
    }

    private void setupModelCombo() {
        modelComboBox.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ImageModelInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : formatImageModel(item));
            }
        });
        modelComboBox.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(ImageModelInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? "Select image model..." : formatImageModel(item));
            }
        });
        modelComboBox.valueProperty().addListener((obs, oldVal, model) -> {
            if (model != null) {
                applyModelDefaults(model);
            }
        });
    }

    private void setupGenerationControls() {
        widthComboBox.getItems().setAll(PRESET_SIZES);
        widthComboBox.setValue(768);
        heightComboBox.getItems().setAll(PRESET_SIZES);
        heightComboBox.setValue(512);

        stepsSpinner.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(1, 100, 20, 1));
        guidanceSpinner.setValueFactory(new SpinnerValueFactory.DoubleSpinnerValueFactory(0.0, 20.0, 7.5, 0.5));

        assetCategoryComboBox.getItems().setAll(AssetCategory.values());
        assetCategoryComboBox.setValue(AssetCategory.STORYBOARD);

        attachToPanelCheck.selectedProperty().addListener((obs, oldVal, isSelected) -> {
            if (isSelected && !saveAsAssetCheck.isSelected()) {
                saveAsAssetCheck.setSelected(true);
            }
        });
    }

    private void setupEditControls() {
        editModeComboBox.getItems().setAll(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT, ImageEditMode.INSTRUCTION);
        editModeComboBox.setValue(ImageEditMode.IMG2IMG);
        editModeComboBox.valueProperty().addListener((obs, oldVal, mode) -> updateMaskControlState(mode));
        updateMaskControlState(editModeComboBox.getValue());

        strengthSlider.valueProperty().addListener((obs, oldVal, newVal) ->
                strengthValueLabel.setText(String.format(Locale.ROOT, "%.2f", newVal.doubleValue())));
        strengthValueLabel.setText(String.format(Locale.ROOT, "%.2f", strengthSlider.getValue()));
    }

    private void setupPreviewScaling() {
        previewScrollPane.viewportBoundsProperty().addListener((obs, oldBounds, bounds) -> {
            if (bounds != null) {
                double availW = Math.max(200, bounds.getWidth() - 28);
                double availH = Math.max(200, bounds.getHeight() - 28);
                previewImageView.setFitWidth(availW);
                previewImageView.setFitHeight(availH);
            }
        });
    }

    private void updateMaskControlState(ImageEditMode mode) {
        boolean inpaint = mode == ImageEditMode.INPAINT;
        pickMaskButton.setDisable(!inpaint);
        clearMaskButton.setDisable(!inpaint || editMaskBytes == null);
        maskControlsBox.setOpacity(inpaint ? 1.0 : 0.65);
    }

    @Override
    public void bindContext(StudioContext context) {
        this.context = context;
    }

    @Override
    public void onProjectLoaded(ProjectDetail project) {
        this.currentProject = project;
        if (project == null) {
            panelListView.getItems().clear();
            panelCountBadge.setText("0");
            return;
        }

        UUID previousSelectionId = Optional.ofNullable(panelListView.getSelectionModel().getSelectedItem())
                .map(StoryboardPanelDto::id)
                .orElse(null);

        List<StoryboardPanelDto> sortedPanels = project.storyboardPanels().stream()
                .sorted(Comparator.comparingInt(StoryboardPanelDto::orderIndex))
                .toList();
        panelListView.getItems().setAll(sortedPanels);
        panelCountBadge.setText(String.valueOf(sortedPanels.size()));

        if (previousSelectionId != null) {
            sortedPanels.stream()
                    .filter(p -> p.id().equals(previousSelectionId))
                    .findFirst()
                    .ifPresent(p -> panelListView.getSelectionModel().select(p));
        }

        if (!modelsLoaded) {
            loadImageModels();
        }
    }

    @Override
    public void onTabActivated() {
        if (!modelsLoaded && context != null) {
            loadImageModels();
        }
    }

    private void loadImageModels() {
        if (context == null) return;
        context.runAsync("Loading image models...",
                () -> context.client().listImageModels(),
                models -> {
                    modelsLoaded = true;
                    ImageModelInfo previous = modelComboBox.getValue();
                    modelComboBox.getItems().setAll(models);
                    if (previous != null) {
                        models.stream()
                                .filter(m -> m.providerId().equals(previous.providerId()) && m.id().equals(previous.id()))
                                .findFirst()
                                .ifPresentOrElse(modelComboBox::setValue, () -> selectDefaultModel(models));
                    } else {
                        selectDefaultModel(models);
                    }
                    context.setStatus("Loaded " + models.size() + " image model(s)");
                });
    }

    private void selectDefaultModel(List<ImageModelInfo> models) {
        chooseDefaultModel(models).ifPresent(modelComboBox::setValue);
    }

    public static Optional<ImageModelInfo> chooseDefaultModel(List<ImageModelInfo> models) {
        if (models == null || models.isEmpty()) {
            return Optional.empty();
        }
        return models.stream()
                .filter(m -> "local-sdcpp".equalsIgnoreCase(m.providerId()) && m.installed() && "sdxs-512".equalsIgnoreCase(m.id()))
                .findFirst()
                .or(() -> models.stream()
                        .filter(m -> "local-sdcpp".equalsIgnoreCase(m.providerId()) && m.installed() && "sd15-lcm".equalsIgnoreCase(m.id()))
                        .findFirst())
                .or(() -> models.stream()
                        .filter(m -> "local-sdcpp".equalsIgnoreCase(m.providerId()) && m.installed())
                        .findFirst())
                .or(() -> models.stream()
                        .filter(m -> "local-sketch".equalsIgnoreCase(m.providerId()) && m.installed())
                        .findFirst())
                .or(() -> models.stream()
                        .filter(ImageModelInfo::installed)
                        .findFirst())
                .or(() -> Optional.of(models.get(0)));
    }

    private void applyModelDefaults(ImageModelInfo model) {
        modelLocalityBadge.setText(model.locality() + (model.installed() ? " • INSTALLED" : " • NOT INSTALLED"));
        List<ImageEditMode> supportedModes = model.supportedEditModes() == null
                ? List.of()
                : model.supportedEditModes().stream()
                        .filter(m -> m != null && m != ImageEditMode.NONE)
                        .toList();
        String baseNotes = (model.license() != null ? "[" + model.license() + "] " : "")
                + (model.notes() != null ? model.notes() : "");
        if (supportedModes.isEmpty() && "local-sdcpp".equalsIgnoreCase(model.providerId())) {
            modelNotesLabel.setText(baseNotes
                    + (baseNotes.isBlank() ? "" : " ")
                    + "(Text-to-image only; select sd15-lcm, flux2-klein-4b, or local-sketch for editing)");
        } else {
            modelNotesLabel.setText(baseNotes);
        }

        if (model.defaultWidth() > 0) {
            selectOrAddSize(widthComboBox, model.defaultWidth());
        }
        if (model.defaultHeight() > 0) {
            selectOrAddSize(heightComboBox, model.defaultHeight());
        }
        if (model.defaultSteps() > 0 && stepsSpinner.getValueFactory() != null) {
            stepsSpinner.getValueFactory().setValue(Math.min(100, Math.max(1, model.defaultSteps())));
        }
        if (model.defaultGuidance() >= 0 && guidanceSpinner.getValueFactory() != null) {
            guidanceSpinner.getValueFactory().setValue(Math.min(20.0, model.defaultGuidance()));
        }

        if (editModeComboBox != null) {
            ImageEditMode previousMode = editModeComboBox.getValue();
            List<ImageEditMode> modesToShow = supportedModes.isEmpty()
                    ? List.of(ImageEditMode.IMG2IMG, ImageEditMode.INPAINT, ImageEditMode.INSTRUCTION)
                    : supportedModes;
            editModeComboBox.getItems().setAll(modesToShow);
            ImageEditMode nextMode = modesToShow.contains(previousMode) ? previousMode : modesToShow.get(0);
            editModeComboBox.setValue(nextMode);
            updateMaskControlState(nextMode);
        }
    }

    private void selectOrAddSize(ComboBox<Integer> combo, int size) {
        if (!combo.getItems().contains(size)) {
            combo.getItems().add(size);
            combo.getItems().sort(Integer::compareTo);
        }
        combo.setValue(size);
    }

    private void onPanelSelected(StoryboardPanelDto panel) {
        String prompt = (panel.visualPrompt() != null && !panel.visualPrompt().isBlank())
                ? panel.visualPrompt()
                : panel.title();
        promptTextArea.setText(prompt != null ? prompt : "");
        assetNameField.setText(String.format("Panel %02d - %s", panel.orderIndex(),
                panel.title() != null ? panel.title() : "Frame"));
        selectedPanelHintLabel.setText(String.format("Selected #%d: %s (%s)",
                panel.orderIndex(),
                panel.title(),
                panel.imageAssetVersionId() != null ? "image linked" : "no image yet"));

        if (panel.imageAssetVersionId() != null && context != null && currentProject != null) {
            UUID projectId = currentProject.id();
            UUID versionId = panel.imageAssetVersionId();
            context.runAsync("Loading linked panel image...",
                    () -> context.client().getAssetVersionContent(projectId, versionId),
                    content -> displayLinkedPanelImage(panel, versionId, content),
                    err -> {
                        previewImageView.setImage(null);
                        previewPlaceholderLabel.setVisible(true);
                        previewPlaceholderLabel.setText("Linked image file unavailable (" + StudioContext.rootMessage(err)
                                + ").\nClick Generate Image to render a new frame for this panel.");
                        metadataLabel.setText(String.format("Panel #%d: %s — media file not found on disk.",
                                panel.orderIndex(), panel.title()));
                        context.setStatus("Panel #" + panel.orderIndex() + " image missing on disk; ready to regenerate.");
                    });
        } else {
            previewImageView.setImage(null);
            previewPlaceholderLabel.setVisible(true);
            previewPlaceholderLabel.setText("No image linked to Panel #" + panel.orderIndex()
                    + " yet.\nUse Generate Image to create and attach artwork.");
            previewSizeBadge.setText("—");
            savePngButton.setDisable(true);
        }
    }

    private void displayLinkedPanelImage(StoryboardPanelDto panel, UUID versionId, Map<String, String> content) {
        String base64 = content != null ? content.get("base64Content") : null;
        if (base64 == null || base64.isBlank()) {
            return;
        }
        byte[] bytes = Base64.getDecoder().decode(base64);
        Image img = new Image(new ByteArrayInputStream(bytes));
        showImageInPreview(img, bytes, versionId);
        String fileName = content.getOrDefault("fileName", "panel.png");
        metadataLabel.setText(String.format("Panel #%d: %s\nLinked Asset Version: %s\nFile: %s (%dx%d)",
                panel.orderIndex(), panel.title(), versionId, fileName,
                (int) img.getWidth(), (int) img.getHeight()));
        context.setStatus("Loaded panel #" + panel.orderIndex() + " image preview");
    }

    @FXML
    private void onRefreshModels() {
        loadImageModels();
    }

    @FXML
    private void onNewPanel() {
        if (context == null || currentProject == null) {
            showInfo("Open or create a project before adding a storyboard panel.");
            return;
        }

        Dialog<CreateStoryboardPanelRequest> dialog = new Dialog<>();
        dialog.setTitle("New Storyboard Panel");
        dialog.setHeaderText("Add a storyboard panel to " + currentProject.title());

        ButtonType createBtn = new ButtonType("Create Panel", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(createBtn, ButtonType.CANCEL);

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.setPadding(new Insets(12));

        int nextOrder = panelListView.getItems().stream()
                .mapToInt(StoryboardPanelDto::orderIndex)
                .max()
                .orElse(0) + 1;

        TextField titleField = new TextField("Panel " + nextOrder);
        TextArea visualPromptField = new TextArea();
        visualPromptField.setPrefRowCount(3);
        visualPromptField.setWrapText(true);
        visualPromptField.setPromptText("Visual prompt / framing description...");
        TextField cameraNotesField = new TextField("Medium shot");
        TextField durationField = new TextField("3.0");

        grid.add(new Label("Title:"), 0, 0);
        grid.add(titleField, 1, 0);
        grid.add(new Label("Visual Prompt:"), 0, 1);
        grid.add(visualPromptField, 1, 1);
        grid.add(new Label("Camera Notes:"), 0, 2);
        grid.add(cameraNotesField, 1, 2);
        grid.add(new Label("Duration (s):"), 0, 3);
        grid.add(durationField, 1, 3);

        dialog.getDialogPane().setContent(grid);

        UUID defaultSceneId = currentProject.scenes().isEmpty() ? null : currentProject.scenes().get(0).id();

        dialog.setResultConverter(btn -> {
            if (btn != createBtn) return null;
            String title = titleField.getText() == null ? "" : titleField.getText().trim();
            if (title.isBlank()) title = "Panel " + nextOrder;
            double duration = parseDouble(durationField.getText(), 3.0);
            return new CreateStoryboardPanelRequest(
                    defaultSceneId,
                    null,
                    nextOrder,
                    title,
                    visualPromptField.getText() == null ? "" : visualPromptField.getText().trim(),
                    cameraNotesField.getText() == null ? "" : cameraNotesField.getText().trim(),
                    "",
                    duration,
                    null);
        });

        dialog.showAndWait().ifPresent(req -> {
            UUID projectId = currentProject.id();
            context.runAsync("Creating storyboard panel '" + req.title() + "'...",
                    () -> context.client().createStoryboardPanel(projectId, req),
                    created -> {
                        context.setStatus("Created storyboard panel #" + created.orderIndex() + ": " + created.title());
                        context.reloadCurrentProject();
                    });
        });
    }

    @FXML
    private void onGenerateImage() {
        if (context == null) return;
        String prompt = promptTextArea.getText() == null ? "" : promptTextArea.getText().trim();
        if (prompt.isBlank()) {
            showInfo("Please enter a prompt before generating an image.");
            return;
        }

        ImageModelInfo selectedModel = modelComboBox.getValue();
        String providerId = selectedModel != null ? selectedModel.providerId() : "local-sketch";
        String modelId = selectedModel != null ? selectedModel.id() : "default";

        UUID projectId = context.currentProjectId();
        boolean saveAsAsset = saveAsAssetCheck.isSelected() && projectId != null;
        StoryboardPanelDto selectedPanel = panelListView.getSelectionModel().getSelectedItem();
        UUID panelId = (saveAsAsset && attachToPanelCheck.isSelected() && selectedPanel != null)
                ? selectedPanel.id()
                : null;

        int width = widthComboBox.getValue() != null ? widthComboBox.getValue() : 768;
        int height = heightComboBox.getValue() != null ? heightComboBox.getValue() : 512;
        int steps = stepsSpinner.getValue() != null ? stepsSpinner.getValue() : 20;
        double guidance = guidanceSpinner.getValue() != null ? guidanceSpinner.getValue() : 7.5;
        long seed = parseLong(seedField.getText(), -1L);
        String assetName = assetNameField.getText() == null || assetNameField.getText().isBlank()
                ? "Generated Frame"
                : assetNameField.getText().trim();
        AssetCategory category = assetCategoryComboBox.getValue() != null
                ? assetCategoryComboBox.getValue()
                : AssetCategory.STORYBOARD;

        ImageGenerateRequest req = new ImageGenerateRequest(
                projectId,
                providerId,
                modelId,
                prompt,
                negativePromptField.getText() == null ? "" : negativePromptField.getText().trim(),
                width,
                height,
                steps,
                guidance,
                seed,
                saveAsAsset,
                assetName,
                category,
                panelId);

        setBusy(true);
        context.runAsync("Generating image via " + providerId + " / " + modelId + "...",
                () -> context.client().generateImage(req),
                result -> {
                    setBusy(false);
                    handleImageResult(result, saveAsAsset);
                },
                err -> {
                    setBusy(false);
                    context.showError(err);
                });
    }

    @FXML
    private void onEditImage() {
        if (context == null) return;
        String prompt = promptTextArea.getText() == null ? "" : promptTextArea.getText().trim();
        if (prompt.isBlank()) {
            showInfo("Please enter an edit prompt or instruction.");
            return;
        }

        byte[] sourceBytes = editInputBytes != null ? editInputBytes : lastResultBytes;
        UUID sourceVersionId = editInputBytes != null ? editInputAssetVersionId : lastSavedVersionId;
        if ((sourceBytes == null || sourceBytes.length == 0) && sourceVersionId == null) {
            showInfo("Select an input PNG or generate/preview an image first.");
            return;
        }

        ImageModelInfo selectedModel = modelComboBox.getValue();
        String providerId = selectedModel != null ? selectedModel.providerId() : "local-sketch";
        String modelId = selectedModel != null ? selectedModel.id() : "default";
        ImageEditMode mode = editModeComboBox.getValue() != null ? editModeComboBox.getValue() : ImageEditMode.IMG2IMG;

        UUID projectId = context.currentProjectId();
        boolean saveAsAsset = saveAsAssetCheck.isSelected() && projectId != null;
        StoryboardPanelDto selectedPanel = panelListView.getSelectionModel().getSelectedItem();
        UUID panelId = (saveAsAsset && attachToPanelCheck.isSelected() && selectedPanel != null)
                ? selectedPanel.id()
                : null;

        String inputBase64 = sourceBytes != null ? Base64.getEncoder().encodeToString(sourceBytes) : null;
        String maskBase64 = (mode == ImageEditMode.INPAINT && editMaskBytes != null)
                ? Base64.getEncoder().encodeToString(editMaskBytes)
                : null;

        int width = widthComboBox.getValue() != null ? widthComboBox.getValue() : 768;
        int height = heightComboBox.getValue() != null ? heightComboBox.getValue() : 512;
        int steps = stepsSpinner.getValue() != null ? stepsSpinner.getValue() : 20;
        double guidance = guidanceSpinner.getValue() != null ? guidanceSpinner.getValue() : 7.5;
        long seed = parseLong(seedField.getText(), -1L);
        String assetName = assetNameField.getText() == null || assetNameField.getText().isBlank()
                ? "Edited Frame"
                : assetNameField.getText().trim();

        ImageEditRequest req = new ImageEditRequest(
                projectId,
                providerId,
                modelId,
                prompt,
                negativePromptField.getText() == null ? "" : negativePromptField.getText().trim(),
                mode,
                inputBase64,
                sourceVersionId,
                maskBase64,
                strengthSlider.getValue(),
                width,
                height,
                steps,
                guidance,
                seed,
                saveAsAsset,
                assetName,
                panelId);

        setBusy(true);
        context.runAsync("Running " + mode + " edit via " + providerId + " / " + modelId + "...",
                () -> context.client().editImage(req),
                result -> {
                    setBusy(false);
                    handleImageResult(result, saveAsAsset);
                },
                err -> {
                    setBusy(false);
                    context.showError(err);
                });
    }

    private void handleImageResult(ImageResultDto result, boolean savedAsAsset) {
        if (result == null || result.imageBase64() == null || result.imageBase64().isBlank()) {
            showInfo("Server returned an empty image payload.");
            return;
        }
        byte[] pngBytes = Base64.getDecoder().decode(result.imageBase64());
        Image image = new Image(new ByteArrayInputStream(pngBytes));
        showImageInPreview(image, pngBytes, result.savedAssetVersionId());

        StringBuilder meta = new StringBuilder();
        meta.append("Provider: ").append(result.providerId())
                .append("  |  Model: ").append(result.modelId())
                .append("\nSize: ").append(result.width()).append("x").append(result.height())
                .append("  |  Seed: ").append(result.effectiveSeed())
                .append("  |  Elapsed: ").append(result.elapsedMillis()).append(" ms");
        if (result.savedAssetVersionId() != null) {
            meta.append("\nSaved Asset Version: ").append(result.savedAssetVersionId());
        }
        if (result.notes() != null && !result.notes().isBlank()) {
            meta.append("\nNotes: ").append(result.notes());
        }
        metadataLabel.setText(meta.toString());
        context.setStatus(String.format("Image ready (%dx%d, %d ms)", result.width(), result.height(), result.elapsedMillis()));

        if (savedAsAsset || result.savedAssetVersionId() != null) {
            context.reloadCurrentProject();
        }
    }

    private void showImageInPreview(Image image, byte[] pngBytes, UUID versionId) {
        this.lastResultBytes = pngBytes;
        this.lastSavedVersionId = versionId;
        previewImageView.setImage(image);
        previewPlaceholderLabel.setVisible(false);
        previewSizeBadge.setText(String.format("%dx%d • %d KB",
                (int) image.getWidth(), (int) image.getHeight(), Math.max(1, pngBytes.length / 1024)));
        savePngButton.setDisable(false);
    }

    @FXML
    private void onUseCurrentPreviewAsInput() {
        if (lastResultBytes == null || lastResultBytes.length == 0) {
            showInfo("No preview image is currently loaded.");
            return;
        }
        editInputBytes = lastResultBytes;
        editInputAssetVersionId = lastSavedVersionId;
        editInputStatusLabel.setText(String.format("Input: Current preview (%d KB%s)",
                Math.max(1, editInputBytes.length / 1024),
                editInputAssetVersionId != null ? ", version " + editInputAssetVersionId : ""));
    }

    @FXML
    private void onPickInputPng() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select Input Image");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG Images (*.png)", "*.png"));
        File file = chooser.showOpenDialog(window());
        if (file == null) return;
        try {
            editInputBytes = Files.readAllBytes(file.toPath());
            editInputAssetVersionId = null;
            editInputStatusLabel.setText(String.format("Input file: %s (%d KB)",
                    file.getName(), Math.max(1, editInputBytes.length / 1024)));
        } catch (IOException e) {
            if (context != null) context.showError(e);
        }
    }

    @FXML
    private void onPickMaskPng() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select Inpaint Mask PNG");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG Mask (*.png)", "*.png"));
        File file = chooser.showOpenDialog(window());
        if (file == null) return;
        try {
            editMaskBytes = Files.readAllBytes(file.toPath());
            maskStatusLabel.setText(String.format("Mask file: %s (%d KB)",
                    file.getName(), Math.max(1, editMaskBytes.length / 1024)));
            updateMaskControlState(editModeComboBox.getValue());
        } catch (IOException e) {
            if (context != null) context.showError(e);
        }
    }

    @FXML
    private void onClearMaskPng() {
        editMaskBytes = null;
        maskStatusLabel.setText("No mask loaded.");
        updateMaskControlState(editModeComboBox.getValue());
    }

    @FXML
    private void onSavePngToDisk() {
        if (lastResultBytes == null || lastResultBytes.length == 0) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save Generated Image");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG Image (*.png)", "*.png"));
        String baseName = assetNameField.getText() == null || assetNameField.getText().isBlank()
                ? "khayalia-frame"
                : assetNameField.getText().trim().replaceAll("[^A-Za-z0-9._-]", "_");
        chooser.setInitialFileName(baseName.endsWith(".png") ? baseName : baseName + ".png");
        File target = chooser.showSaveDialog(window());
        if (target == null) return;
        try {
            Files.write(target.toPath(), lastResultBytes);
            if (context != null) {
                context.setStatus("Saved PNG to " + target.getAbsolutePath());
            }
        } catch (IOException e) {
            if (context != null) context.showError(e);
        }
    }

    private void setBusy(boolean busy) {
        generateButton.setDisable(busy);
        editButton.setDisable(busy);
    }

    private Window window() {
        return previewImageView.getScene() != null ? previewImageView.getScene().getWindow() : null;
    }

    private void showInfo(String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Image Studio");
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.show();
    }

    private static String formatImageModel(ImageModelInfo m) {
        String loc = m.locality() != null ? m.locality() : "LOCAL";
        String installed = m.installed() ? "installed" : "not installed";
        String display = m.displayName() != null && !m.displayName().isBlank() ? " — " + m.displayName() : "";
        return String.format("[%s] %s / %s (%s)%s", loc, m.providerId(), m.id(), installed, display);
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseDouble(String value, double fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) return s;
        return s.substring(0, maxLen - 3) + "...";
    }
}
