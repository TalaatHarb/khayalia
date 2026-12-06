package net.talaatharb.khayalia.desktop.tabs;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.desktop.audio.DictationControl;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateSceneRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateShotRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateStoryboardPanelRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.SceneDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotBriefDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotState;
import net.talaatharb.khayalia.dto.ProductionDtos.TransitionShotStateRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.UpdateShotRequest;

/**
 * Vertical stage controller for managing Scenes, Shots, Shot Briefs, and Shot Lifecycle transitions.
 */
public class ScenesShotsTabController implements StudioTabController {

    @FXML private Label sceneCountBadge;
    @FXML private ListView<SceneDto> sceneListView;
    @FXML private Button deleteSceneButton;
    @FXML private TextField sceneNumberField;
    @FXML private TextField sceneHeadingField;
    @FXML private TextField sceneLocationField;
    @FXML private TextField sceneTimeField;
    @FXML private TextField sceneCharactersField;
    @FXML private ProgressBar sceneSynopsisMeter;
    @FXML private Button dictateSceneSynopsisButton;
    @FXML private TextArea sceneSynopsisArea;

    @FXML private Label shotCountBadge;
    @FXML private CheckBox showAllScenesCheck;
    @FXML private Label shotFilterLabel;
    @FXML private ListView<ShotDto> shotListView;
    @FXML private TextField newShotCodeField;
    @FXML private TextField newShotTitleField;
    @FXML private TextField newShotDurationField;

    @FXML private Label shotStateBadge;
    @FXML private Label selectedShotLabel;
    @FXML private ComboBox<ShotState> targetStateCombo;
    @FXML private TextField transitionRationaleField;
    @FXML private Button transitionStateButton;

    @FXML private TextField briefTitleField;
    @FXML private TextField briefFramingField;
    @FXML private TextField briefAngleField;
    @FXML private TextField briefMovementField;
    @FXML private TextField briefDurationField;
    @FXML private TextField briefAspectRatioField;
    @FXML private ProgressBar briefNarrativeMeter;
    @FXML private Button dictateBriefNarrativeButton;
    @FXML private TextArea briefNarrativeArea;
    @FXML private ProgressBar briefVisualReqMeter;
    @FXML private Button dictateBriefVisualReqButton;
    @FXML private TextArea briefVisualReqArea;
    @FXML private ProgressBar briefContinuityMeter;
    @FXML private Button dictateBriefContinuityButton;
    @FXML private TextArea briefContinuityArea;
    @FXML private Button saveBriefButton;
    @FXML private Button createStoryboardPanelButton;

    private StudioContext context;
    private List<SceneDto> allScenes = List.of();
    private List<ShotDto> allShots = List.of();
    private UUID pendingSceneId;
    private UUID pendingShotId;
    private boolean updatingUi;

    @FXML
    public void initialize() {
        sceneListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(SceneDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String time = item.timeOfDay() != null && !item.timeOfDay().isBlank()
                            ? " [" + item.timeOfDay() + "]"
                            : "";
                    setText("#" + item.sceneNumber() + "  " + item.heading() + time);
                }
            }
        });

        shotListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ShotDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    double dur = item.brief() != null ? item.brief().durationSeconds() : 0.0;
                    String durLabel = dur > 0 ? String.format(Locale.US, " (%.1fs)", dur) : "";
                    setText(item.shotCode() + " • " + item.title() + durLabel + "  [" + item.state() + "]");
                }
            }
        });

        targetStateCombo.getItems().setAll(ShotState.values());

        sceneListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            deleteSceneButton.setDisable(newVal == null);
            if (!updatingUi) {
                refreshShotsList(null);
                suggestNextShotCode(newVal);
            }
        });

        showAllScenesCheck.selectedProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingUi) {
                ShotDto currentShot = shotListView.getSelectionModel().getSelectedItem();
                refreshShotsList(currentShot != null ? currentShot.id() : null);
            }
        });

        shotListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingUi) {
                populateShotEditor(newVal);
            }
        });

        deleteSceneButton.setDisable(true);
        setShotEditorEnabled(false);

        DictationControl.attach(() -> context, dictateSceneSynopsisButton, sceneSynopsisMeter, sceneSynopsisArea);
        DictationControl.attach(() -> context, dictateBriefNarrativeButton, briefNarrativeMeter, briefNarrativeArea);
        DictationControl.attach(() -> context, dictateBriefVisualReqButton, briefVisualReqMeter, briefVisualReqArea);
        DictationControl.attach(() -> context, dictateBriefContinuityButton, briefContinuityMeter, briefContinuityArea);
    }

    @Override
    public void bindContext(StudioContext context) {
        this.context = context;
        if (context.currentProject() != null) {
            onProjectLoaded(context.currentProject());
        }
    }

    @Override
    public void onProjectLoaded(ProjectDetail project) {
        if (project == null) {
            return;
        }
        updatingUi = true;
        try {
            allScenes = project.scenes() != null
                    ? project.scenes().stream().sorted(Comparator.comparingInt(SceneDto::sceneNumber)).toList()
                    : List.of();
            allShots = project.shots() != null
                    ? project.shots().stream().sorted(Comparator.comparingInt(ShotDto::orderIndex)
                    .thenComparing(s -> nullSafe(s.shotCode()))).toList()
                    : List.of();

            UUID targetSceneId = pendingSceneId != null
                    ? pendingSceneId
                    : (sceneListView.getSelectionModel().getSelectedItem() != null
                    ? sceneListView.getSelectionModel().getSelectedItem().id()
                    : null);
            UUID targetShotId = pendingShotId != null
                    ? pendingShotId
                    : (shotListView.getSelectionModel().getSelectedItem() != null
                    ? shotListView.getSelectionModel().getSelectedItem().id()
                    : null);
            pendingSceneId = null;
            pendingShotId = null;

            sceneListView.getItems().setAll(allScenes);
            sceneCountBadge.setText(allScenes.size() + (allScenes.size() == 1 ? " scene" : " scenes"));

            SceneDto selectedScene = null;
            if (targetSceneId != null) {
                selectedScene = allScenes.stream().filter(s -> targetSceneId.equals(s.id())).findFirst().orElse(null);
            }
            if (selectedScene == null && !allScenes.isEmpty()) {
                selectedScene = allScenes.get(0);
            }
            if (selectedScene != null) {
                sceneListView.getSelectionModel().select(selectedScene);
            } else {
                sceneListView.getSelectionModel().clearSelection();
            }
            deleteSceneButton.setDisable(selectedScene == null);

            suggestNextSceneNumber();
            refreshShotsList(targetShotId);
            suggestNextShotCode(selectedScene);
        } finally {
            updatingUi = false;
        }
    }

    private void refreshShotsList(UUID selectShotId) {
        SceneDto selectedScene = sceneListView.getSelectionModel().getSelectedItem();
        boolean showAll = showAllScenesCheck.isSelected() || selectedScene == null;

        List<ShotDto> visibleShots;
        if (showAll) {
            visibleShots = allShots;
            shotFilterLabel.setText(selectedScene == null && !showAllScenesCheck.isSelected()
                    ? "All scenes (none selected)"
                    : "All scenes");
        } else {
            UUID sceneId = selectedScene.id();
            visibleShots = allShots.stream().filter(s -> sceneId.equals(s.sceneId())).toList();
            shotFilterLabel.setText("Scene #" + selectedScene.sceneNumber());
        }

        shotListView.getItems().setAll(visibleShots);
        shotCountBadge.setText(visibleShots.size() + (visibleShots.size() == 1 ? " shot" : " shots"));

        ShotDto selectedShot = null;
        if (selectShotId != null) {
            selectedShot = visibleShots.stream().filter(s -> selectShotId.equals(s.id())).findFirst().orElse(null);
        }
        if (selectedShot == null && !visibleShots.isEmpty()) {
            selectedShot = visibleShots.get(0);
        }

        if (selectedShot != null) {
            shotListView.getSelectionModel().select(selectedShot);
        } else {
            shotListView.getSelectionModel().clearSelection();
        }
        populateShotEditor(selectedShot);
    }

    private void populateShotEditor(ShotDto shot) {
        if (shot == null) {
            shotStateBadge.setText("NO SHOT");
            selectedShotLabel.setText("Select a shot to edit its brief and lifecycle");
            targetStateCombo.setValue(null);
            transitionRationaleField.clear();
            briefTitleField.clear();
            briefFramingField.clear();
            briefAngleField.clear();
            briefMovementField.clear();
            briefDurationField.clear();
            briefAspectRatioField.clear();
            briefNarrativeArea.clear();
            briefVisualReqArea.clear();
            briefContinuityArea.clear();
            setShotEditorEnabled(false);
            return;
        }

        setShotEditorEnabled(true);
        ShotState state = shot.state() != null ? shot.state() : ShotState.DRAFT;
        shotStateBadge.setText(state.name());
        selectedShotLabel.setText(shot.shotCode() + " — " + shot.title());
        targetStateCombo.setValue(suggestNextState(state));
        transitionRationaleField.clear();

        briefTitleField.setText(nullSafe(shot.title()));
        ShotBriefDto brief = shot.brief();
        if (brief != null) {
            briefNarrativeArea.setText(nullSafe(brief.narrativePurpose()));
            briefFramingField.setText(nullSafe(brief.cameraFraming()));
            briefAngleField.setText(nullSafe(brief.cameraAngle()));
            briefMovementField.setText(nullSafe(brief.cameraMovement()));
            briefDurationField.setText(brief.durationSeconds() > 0
                    ? String.format(Locale.US, "%.1f", brief.durationSeconds())
                    : "4.0");
            briefAspectRatioField.setText(brief.aspectRatio() != null && !brief.aspectRatio().isBlank()
                    ? brief.aspectRatio()
                    : defaultAspectRatio());
            briefVisualReqArea.setText(brief.visualRequirements() != null
                    ? String.join(", ", brief.visualRequirements())
                    : "");
            briefContinuityArea.setText(nullSafe(brief.continuityNotes()));
        } else {
            briefNarrativeArea.clear();
            briefFramingField.clear();
            briefAngleField.clear();
            briefMovementField.clear();
            briefDurationField.setText("4.0");
            briefAspectRatioField.setText(defaultAspectRatio());
            briefVisualReqArea.clear();
            briefContinuityArea.clear();
        }
    }

    private void setShotEditorEnabled(boolean enabled) {
        targetStateCombo.setDisable(!enabled);
        transitionRationaleField.setDisable(!enabled);
        transitionStateButton.setDisable(!enabled);
        briefTitleField.setDisable(!enabled);
        briefFramingField.setDisable(!enabled);
        briefAngleField.setDisable(!enabled);
        briefMovementField.setDisable(!enabled);
        briefDurationField.setDisable(!enabled);
        briefAspectRatioField.setDisable(!enabled);
        briefNarrativeArea.setDisable(!enabled);
        briefVisualReqArea.setDisable(!enabled);
        briefContinuityArea.setDisable(!enabled);
        if (dictateBriefNarrativeButton != null) dictateBriefNarrativeButton.setDisable(!enabled);
        if (dictateBriefVisualReqButton != null) dictateBriefVisualReqButton.setDisable(!enabled);
        if (dictateBriefContinuityButton != null) dictateBriefContinuityButton.setDisable(!enabled);
        saveBriefButton.setDisable(!enabled);
        createStoryboardPanelButton.setDisable(!enabled);
    }

    @FXML
    private void onCreateScene() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        String heading = trim(sceneHeadingField.getText());
        if (heading.isBlank()) {
            showWarning("Create Scene", "Scene heading is required (e.g. INT. STUDIO - DAY).");
            return;
        }
        int sceneNumber = parsePositiveInt(sceneNumberField.getText(), nextSceneNumber());
        UUID projectId = context.currentProjectId();

        CreateSceneRequest req = new CreateSceneRequest(
                sceneNumber,
                heading,
                trim(sceneLocationField.getText()),
                trim(sceneTimeField.getText()),
                nullSafe(sceneSynopsisArea.getText()).trim(),
                parseList(sceneCharactersField.getText()),
                List.of());

        context.runAsync("Creating scene #" + sceneNumber + "...",
                () -> context.client().createScene(projectId, req),
                created -> {
                    pendingSceneId = created.id();
                    sceneHeadingField.clear();
                    sceneLocationField.clear();
                    sceneTimeField.clear();
                    sceneCharactersField.clear();
                    sceneSynopsisArea.clear();
                    context.setStatus("Created scene #" + created.sceneNumber() + ": " + created.heading());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onDeleteScene() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        SceneDto selected = sceneListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        UUID projectId = context.currentProjectId();
        context.runAsync("Deleting scene #" + selected.sceneNumber() + "...", () -> {
            context.client().deleteScene(projectId, selected.id());
            return selected;
        }, deleted -> {
            context.setStatus("Deleted scene #" + deleted.sceneNumber() + ": " + deleted.heading());
            context.reloadCurrentProject();
        });
    }

    @FXML
    private void onAddShot() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        SceneDto selectedScene = sceneListView.getSelectionModel().getSelectedItem();
        if (selectedScene == null) {
            showWarning("Add Shot", "Please select a scene on the left before adding a shot.");
            return;
        }
        String shotCode = trim(newShotCodeField.getText());
        String title = trim(newShotTitleField.getText());
        if (shotCode.isBlank() || title.isBlank()) {
            showWarning("Add Shot", "Shot code and title are required.");
            return;
        }
        double duration = parsePositiveDouble(newShotDurationField.getText(), 4.0);
        int nextOrderIndex = allShots.stream()
                .filter(s -> selectedScene.id().equals(s.sceneId()))
                .mapToInt(ShotDto::orderIndex)
                .max()
                .orElse(0) + 1;

        ShotBriefDto initialBrief = new ShotBriefDto(
                "",
                "Medium",
                "Eye-Level",
                "Static",
                duration,
                defaultAspectRatio(),
                List.of(),
                "",
                List.of());

        UUID projectId = context.currentProjectId();
        CreateShotRequest req = new CreateShotRequest(
                selectedScene.id(),
                shotCode,
                nextOrderIndex,
                title,
                initialBrief,
                List.of());

        context.runAsync("Adding shot " + shotCode + "...",
                () -> context.client().createShot(projectId, req),
                created -> {
                    pendingSceneId = selectedScene.id();
                    pendingShotId = created.id();
                    newShotTitleField.clear();
                    newShotDurationField.setText("4.0");
                    context.setStatus("Added shot " + created.shotCode() + ": " + created.title());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onTransitionState() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        ShotDto selectedShot = shotListView.getSelectionModel().getSelectedItem();
        ShotState targetState = targetStateCombo.getValue();
        if (selectedShot == null || targetState == null) {
            showWarning("Transition Shot State", "Select a shot and a target state.");
            return;
        }
        UUID projectId = context.currentProjectId();
        TransitionShotStateRequest req = new TransitionShotStateRequest(
                targetState,
                trim(transitionRationaleField.getText()));

        context.runAsync("Transitioning " + selectedShot.shotCode() + " to " + targetState + "...",
                () -> context.client().transitionShotState(projectId, selectedShot.id(), req),
                updated -> {
                    pendingSceneId = updated.sceneId();
                    pendingShotId = updated.id();
                    context.setStatus("Shot " + updated.shotCode() + " transitioned to " + updated.state());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onSaveShotBrief() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        ShotDto selectedShot = shotListView.getSelectionModel().getSelectedItem();
        if (selectedShot == null) {
            showWarning("Save Shot Brief", "Select a shot to save.");
            return;
        }
        String title = trim(briefTitleField.getText());
        if (title.isBlank()) {
            title = selectedShot.title();
        }
        double duration = parsePositiveDouble(briefDurationField.getText(), 4.0);
        String aspectRatio = trim(briefAspectRatioField.getText());
        if (aspectRatio.isBlank()) {
            aspectRatio = defaultAspectRatio();
        }
        List<String> existingMethods = selectedShot.brief() != null && selectedShot.brief().preferredMethods() != null
                ? selectedShot.brief().preferredMethods()
                : List.of();

        ShotBriefDto updatedBrief = new ShotBriefDto(
                nullSafe(briefNarrativeArea.getText()).trim(),
                trim(briefFramingField.getText()),
                trim(briefAngleField.getText()),
                trim(briefMovementField.getText()),
                duration,
                aspectRatio,
                parseList(briefVisualReqArea.getText()),
                nullSafe(briefContinuityArea.getText()).trim(),
                existingMethods);

        UUID projectId = context.currentProjectId();
        UpdateShotRequest req = new UpdateShotRequest(
                title,
                selectedShot.orderIndex(),
                updatedBrief,
                selectedShot.linkedAssetVersionIds());

        context.runAsync("Saving shot brief for " + selectedShot.shotCode() + "...",
                () -> context.client().updateShot(projectId, selectedShot.id(), req),
                updated -> {
                    pendingSceneId = updated.sceneId();
                    pendingShotId = updated.id();
                    context.setStatus("Saved shot brief for " + updated.shotCode());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onCreateStoryboardPanel() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        ShotDto selectedShot = shotListView.getSelectionModel().getSelectedItem();
        if (selectedShot == null) {
            showWarning("Create Storyboard Panel", "Select a shot first.");
            return;
        }
        UUID projectId = context.currentProjectId();
        ProjectDetail project = context.currentProject();
        int nextOrder = project != null && project.storyboardPanels() != null
                ? project.storyboardPanels().size() + 1
                : 1;

        ShotBriefDto brief = selectedShot.brief();
        String visualPrompt = buildVisualPrompt(selectedShot);
        String cameraNotes = brief == null ? "" : Arrays.asList(
                brief.cameraFraming(), brief.cameraAngle(), brief.cameraMovement()).stream()
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.joining(" | "));
        String dialogueNotes = brief != null ? nullSafe(brief.continuityNotes()) : "";
        double duration = brief != null && brief.durationSeconds() > 0 ? brief.durationSeconds() : 4.0;

        CreateStoryboardPanelRequest req = new CreateStoryboardPanelRequest(
                selectedShot.sceneId(),
                selectedShot.id(),
                nextOrder,
                selectedShot.shotCode() + " - " + selectedShot.title(),
                visualPrompt,
                cameraNotes,
                dialogueNotes,
                duration,
                null);

        context.runAsync("Creating storyboard panel for " + selectedShot.shotCode() + "...",
                () -> context.client().createStoryboardPanel(projectId, req),
                panel -> {
                    pendingSceneId = selectedShot.sceneId();
                    pendingShotId = selectedShot.id();
                    context.setStatus("Created storyboard panel: " + panel.title());
                    context.reloadCurrentProject();
                });
    }

    private static String buildVisualPrompt(ShotDto shot) {
        ShotBriefDto brief = shot.brief();
        if (brief == null) {
            return nullSafe(shot.title());
        }
        String base = brief.narrativePurpose() != null && !brief.narrativePurpose().isBlank()
                ? brief.narrativePurpose().trim()
                : nullSafe(shot.title());
        if (brief.visualRequirements() != null && !brief.visualRequirements().isEmpty()) {
            return base + ". " + String.join(", ", brief.visualRequirements());
        }
        return base;
    }

    private void suggestNextSceneNumber() {
        sceneNumberField.setText(String.valueOf(nextSceneNumber()));
    }

    private int nextSceneNumber() {
        return allScenes.stream().mapToInt(SceneDto::sceneNumber).max().orElse(0) + 1;
    }

    private void suggestNextShotCode(SceneDto scene) {
        if (scene == null) {
            newShotCodeField.setText("");
            return;
        }
        long countInScene = allShots.stream().filter(s -> scene.id().equals(s.sceneId())).count();
        newShotCodeField.setText(String.format(Locale.US, "SC%02d-SH%02d", scene.sceneNumber(), countInScene + 1));
    }

    private String defaultAspectRatio() {
        if (context != null && context.currentProject() != null
                && context.currentProject().settings() != null
                && context.currentProject().settings().aspectRatio() != null
                && !context.currentProject().settings().aspectRatio().isBlank()) {
            return context.currentProject().settings().aspectRatio();
        }
        return "16:9";
    }

    private static ShotState suggestNextState(ShotState current) {
        return switch (current) {
            case DRAFT -> ShotState.BRIEF_READY;
            case BRIEF_READY -> ShotState.READY_TO_PRODUCE;
            case WAITING_FOR_ASSETS -> ShotState.READY_TO_PRODUCE;
            case READY_TO_PRODUCE -> ShotState.PRODUCING;
            case PRODUCING -> ShotState.CANDIDATE_REVIEW;
            case CANDIDATE_REVIEW -> ShotState.APPROVED;
            case APPROVED -> ShotState.READY_FOR_ASSEMBLY;
            case READY_FOR_ASSEMBLY -> ShotState.READY_FOR_ASSEMBLY;
        };
    }

    private static List<String> parseList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split("[,\\r\\n]+"))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .distinct()
                .toList();
    }

    private static int parsePositiveInt(String text, int fallback) {
        try {
            int val = Integer.parseInt(trim(text));
            return val > 0 ? val : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parsePositiveDouble(String text, double fallback) {
        try {
            double val = Double.parseDouble(trim(text));
            return val > 0 ? val : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static void showWarning(String header, String content) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        alert.setTitle("Khayalia Studio");
        alert.setHeaderText(header);
        alert.setContentText(content);
        alert.show();
    }
}
