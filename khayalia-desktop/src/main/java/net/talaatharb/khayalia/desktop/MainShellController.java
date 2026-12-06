package net.talaatharb.khayalia.desktop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.TextAlignment;
import javafx.util.StringConverter;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.dto.ApiDtos.CreateProjectRequest;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectSummary;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * Main shell controller hosting Khayalia's 8 vertical stage tabs (horizontal label with icon underneath)
 * and project toolbar.
 */
@Slf4j
public class MainShellController {
    @FXML private ImageView logoImageView;
    @FXML private ComboBox<ProjectSummary> projectSelector;
    @FXML private Label connectionBadge;
    @FXML private VBox stageTabRail;
    @FXML private StackPane stageContentHost;
    @FXML private Label statusLabel;
    @FXML private Label projectMetaLabel;

    private StudioContext context;
    private final List<StudioTabController> tabControllers = new ArrayList<>();
    private final ToggleGroup stageToggleGroup = new ToggleGroup();
    private boolean updatingSelector;

    private record StageSpec(String label, String iconLiteral, String fxmlResource) {
    }

    private static final List<StageSpec> STAGES = List.of(
            new StageSpec("Story & Bible", "mdi2b-book-open-page-variant", "tabs/StoryTab.fxml"),
            new StageSpec("Scenes & Shots", "mdi2m-movie-open-outline", "tabs/ScenesShotsTab.fxml"),
            new StageSpec("Storyboards & Art", "mdi2i-image-edit-outline", "tabs/StoryboardImageTab.fxml"),
            new StageSpec("Audio Studio", "mdi2m-microphone-outline", "tabs/AudioStudioTab.fxml"),
            new StageSpec("Assets & QC", "mdi2c-check-decagram-outline", "tabs/AssetsTakesTab.fxml"),
            new StageSpec("Timeline & Export", "mdi2f-filmstrip-box-multiple", "tabs/TimelineExportTab.fxml"),
            new StageSpec("MCP Hub", "mdi2p-power-plug-outline", "tabs/McpHubTab.fxml"),
            new StageSpec("AI & Settings", "mdi2r-robot-outline", "tabs/AiSettingsTab.fxml")
    );

    @FXML
    public void initialize() {
        var logoStream = getClass().getResourceAsStream("img/Logo.png");
        if (logoStream != null) {
            logoImageView.setImage(new Image(logoStream));
        }

        projectSelector.setConverter(new StringConverter<>() {
            @Override
            public String toString(ProjectSummary p) {
                return p == null ? "" : p.title() + " (rev " + p.revision() + ")";
            }

            @Override
            public ProjectSummary fromString(String s) {
                return null;
            }
        });
        projectSelector.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingSelector && newVal != null && context != null) {
                if (context.currentProjectId() == null || !context.currentProjectId().equals(newVal.id())) {
                    context.selectProject(newVal.id());
                }
            }
        });

        stageToggleGroup.selectedToggleProperty().addListener((obs, oldToggle, newToggle) -> {
            if (newToggle == null && oldToggle != null) {
                oldToggle.setSelected(true);
            }
        });
    }

    public void bindContext(StudioContext ctx) {
        this.context = ctx;
        connectionBadge.setText((ctx.isLocalManaged() ? "LOCAL" : "CONNECTED") + " • " + ctx.serverUrl());

        ctx.onStatus(statusLabel::setText);
        ctx.onProjectsChanged(this::updateProjectsCombo);
        ctx.onProjectChanged(this::onProjectLoaded);

        loadVerticalStageTabs();
    }

    private void loadVerticalStageTabs() {
        stageTabRail.getChildren().clear();
        stageContentHost.getChildren().clear();
        stageToggleGroup.getToggles().clear();
        tabControllers.clear();

        ToggleButton firstButton = null;
        for (StageSpec spec : STAGES) {
            Node content;
            StudioTabController controller = null;
            try {
                FXMLLoader loader = new FXMLLoader(getClass().getResource(spec.fxmlResource()));
                content = loader.load();
                Object ctrl = loader.getController();
                if (ctrl instanceof StudioTabController stc) {
                    stc.bindContext(context);
                    tabControllers.add(stc);
                    controller = stc;
                }
            } catch (IOException e) {
                log.error("Failed to load tab FXML {}", spec.fxmlResource(), e);
                content = new Label("Failed to load " + spec.label() + ": " + e.getMessage());
            }

            ToggleButton tabBtn = new ToggleButton();
            tabBtn.setToggleGroup(stageToggleGroup);
            tabBtn.setMaxWidth(Double.MAX_VALUE);
            tabBtn.setGraphic(createVerticalTabHeader(spec.iconLiteral(), spec.label()));
            tabBtn.setTooltip(new Tooltip(spec.label()));
            tabBtn.getStyleClass().add("vertical-stage-tab");

            final Node stageNode = content;
            final StudioTabController stageCtrl = controller;
            tabBtn.selectedProperty().addListener((obs, wasSelected, isSelected) -> {
                if (isSelected) {
                    stageContentHost.getChildren().setAll(stageNode);
                    if (stageCtrl != null) {
                        stageCtrl.onTabActivated();
                    }
                }
            });

            stageTabRail.getChildren().add(tabBtn);
            if (firstButton == null) {
                firstButton = tabBtn;
            }
        }

        if (firstButton != null) {
            firstButton.setSelected(true);
        }
    }

    private Node createVerticalTabHeader(String iconLiteral, String labelText) {
        Label lbl = new Label(labelText);
        lbl.setWrapText(true);
        lbl.setTextAlignment(TextAlignment.CENTER);
        lbl.setAlignment(Pos.CENTER);
        lbl.getStyleClass().add("vertical-tab-label");

        FontIcon icon = new FontIcon(iconLiteral);
        icon.setIconSize(20);
        icon.setIconColor(Color.web("#E9B66D"));

        VBox box = new VBox(5, lbl, icon);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(4, 2, 4, 2));
        return box;
    }

    private void updateProjectsCombo(List<ProjectSummary> projects) {
        updatingSelector = true;
        try {
            projectSelector.getItems().setAll(projects);
            if (context.currentProjectId() != null) {
                projects.stream()
                        .filter(p -> p.id().equals(context.currentProjectId()))
                        .findFirst()
                        .ifPresent(projectSelector::setValue);
            }
        } finally {
            updatingSelector = false;
        }
    }

    private void onProjectLoaded(ProjectDetail detail) {
        if (detail == null) return;
        projectMetaLabel.setText(String.format(
                "%s  |  %d Bible  •  %d Scenes  •  %d Shots  •  %d Assets  •  %d Takes",
                detail.title(),
                detail.storyBible().size(),
                detail.scenes().size(),
                detail.shots().size(),
                detail.assets().size(),
                detail.takes().size()));
        for (StudioTabController ctrl : tabControllers) {
            ctrl.onProjectLoaded(detail);
        }
        updateProjectsCombo(context.projects());
    }

    @FXML
    private void onNewProject() {
        TextInputDialog dialog = new TextInputDialog("Untitled Short Film");
        dialog.setTitle("New Khayalia Project");
        dialog.setHeaderText("Create a new creative production project");
        dialog.setContentText("Project title:");
        Optional<String> res = dialog.showAndWait();
        res.map(String::trim).filter(s -> !s.isBlank()).ifPresent(title ->
                context.runAsync("Creating project '" + title + "'...",
                        () -> context.client().createProject(new CreateProjectRequest(title, "Created in Khayalia Studio", null)),
                        created -> context.refreshProjects(created.id())));
    }

    @FXML
    private void onCreateSampleProject() {
        context.runAsync("Creating sample short film 'The Golden Lantern'...",
                () -> context.client().createSampleProject(),
                created -> context.refreshProjects(created.id()));
    }

    @FXML
    private void onExportProjectZip() {
        if (context.currentProjectId() == null) return;
        context.runAsync("Exporting portable project package...",
                () -> context.client().exportProjectPackage(context.currentProjectId()),
                pkg -> {
                    context.setStatus("Exported package: " + pkg.archivePath());
                    Alert info = new Alert(Alert.AlertType.INFORMATION);
                    info.setTitle("Export Complete");
                    info.setHeaderText("Portable Khayalia Package Created");
                    info.setContentText("Archive: " + pkg.archivePath()
                            + "\nFiles: " + pkg.artifactCount()
                            + "\nBytes: " + pkg.byteSize()
                            + "\nSHA-256: " + pkg.sha256());
                    info.show();
                });
    }

    @FXML
    private void onRefreshProject() {
        context.refreshProjects(context.currentProjectId());
    }
}
