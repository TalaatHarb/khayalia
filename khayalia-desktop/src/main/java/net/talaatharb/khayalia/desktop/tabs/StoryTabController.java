package net.talaatharb.khayalia.desktop.tabs;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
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
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.StringConverter;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.desktop.audio.DictationControl;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateSceneRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.SceneDto;
import net.talaatharb.khayalia.dto.StoryDtos.CreateStoryBibleEntryRequest;
import net.talaatharb.khayalia.dto.StoryDtos.SaveScreenplayRequest;
import net.talaatharb.khayalia.dto.StoryDtos.ScreenplayDto;
import net.talaatharb.khayalia.dto.StoryDtos.ScreenplayRevisionDto;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleCategory;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleEntryDto;

/**
 * Vertical stage controller for the Story Bible and Fountain Screenplay editor.
 */
public class StoryTabController implements StudioTabController {
    private static final String ALL_CATEGORIES = "All Categories";
    private static final Pattern SCENE_HEADING_PATTERN = Pattern.compile(
            "^(?:(?:INT\\.?/EXT\\.?|EXT\\.?/INT\\.?|I/E\\.?|INT\\.?|EXT\\.?|EST\\.?)\\s+.+|\\.[^.\\s].*)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADING_PREFIX_PATTERN = Pattern.compile(
            "^(?:INT\\.?/EXT\\.?|EXT\\.?/INT\\.?|I/E\\.?|INT\\.?|EXT\\.?|EST\\.?)\\s+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CHARACTER_CUE_PATTERN = Pattern.compile(
            "^[A-Z][A-Z0-9 .'-]{1,35}(?:\\s*\\([^)]+\\))?$");

    @FXML private Label bibleCountBadge;
    @FXML private ComboBox<String> categoryFilterCombo;
    @FXML private ListView<StoryBibleEntryDto> bibleListView;
    @FXML private ComboBox<StoryBibleCategory> entryCategoryCombo;
    @FXML private TextField entryNameField;
    @FXML private TextField entrySummaryField;
    @FXML private TextField entryTagsField;
    @FXML private ProgressBar entryDetailsMeter;
    @FXML private Button dictateEntryDetailsButton;
    @FXML private TextArea entryDetailsArea;
    @FXML private TextArea entryAttributesArea;
    @FXML private Button updateBibleButton;
    @FXML private Button deleteBibleButton;

    @FXML private Label revisionBadge;
    @FXML private ComboBox<ScreenplayRevisionDto> revisionSelector;
    @FXML private TextField screenplayTitleField;
    @FXML private ProgressBar fountainMeter;
    @FXML private Button dictateFountainButton;
    @FXML private TextArea fountainTextArea;
    @FXML private TextField changeSummaryField;
    @FXML private CheckBox approveRevisionCheck;

    private StudioContext context;
    private List<StoryBibleEntryDto> allBibleEntries = List.of();
    private UUID pendingSelectEntryId;
    private boolean updatingUi;

    @FXML
    public void initialize() {
        List<String> filterItems = new ArrayList<>();
        filterItems.add(ALL_CATEGORIES);
        for (StoryBibleCategory category : StoryBibleCategory.values()) {
            filterItems.add(category.name());
        }
        categoryFilterCombo.getItems().setAll(filterItems);
        categoryFilterCombo.setValue(ALL_CATEGORIES);
        categoryFilterCombo.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingUi) {
                applyBibleFilter(null);
            }
        });

        entryCategoryCombo.getItems().setAll(StoryBibleCategory.values());
        entryCategoryCombo.setValue(StoryBibleCategory.CHARACTER);

        bibleListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(StoryBibleEntryDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String summary = item.summary() != null && !item.summary().isBlank()
                            ? " — " + item.summary()
                            : "";
                    setText("[" + item.category() + "] " + item.name() + summary);
                }
            }
        });

        bibleListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingUi) {
                populateEntryEditor(newVal);
            }
        });

        revisionSelector.setConverter(new StringConverter<>() {
            @Override
            public String toString(ScreenplayRevisionDto rev) {
                if (rev == null) {
                    return "";
                }
                String summary = rev.changeSummary() != null && !rev.changeSummary().isBlank()
                        ? " — " + rev.changeSummary()
                        : "";
                return "Rev " + rev.revisionNumber() + " (" + rev.status() + ")" + summary;
            }

            @Override
            public ScreenplayRevisionDto fromString(String s) {
                return null;
            }
        });

        revisionSelector.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingUi && newVal != null) {
                screenplayTitleField.setText(nullSafe(newVal.title()));
                fountainTextArea.setText(nullSafe(newVal.fountainText()));
                revisionBadge.setText("Rev " + newVal.revisionNumber() + " • " + newVal.status());
                if (context != null) {
                    context.setStatus("Inspecting screenplay revision " + newVal.revisionNumber());
                }
            }
        });

        updateBibleSelectionButtons(null);
        DictationControl.attach(() -> context, dictateEntryDetailsButton, entryDetailsMeter, entryDetailsArea);
        DictationControl.attach(() -> context, dictateFountainButton, fountainMeter, fountainTextArea);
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
            allBibleEntries = project.storyBible() != null ? List.copyOf(project.storyBible()) : List.of();
            UUID targetEntryId = pendingSelectEntryId != null
                    ? pendingSelectEntryId
                    : (bibleListView.getSelectionModel().getSelectedItem() != null
                    ? bibleListView.getSelectionModel().getSelectedItem().id()
                    : null);
            pendingSelectEntryId = null;

            applyBibleFilter(targetEntryId);
            populateScreenplay(project.screenplay(), project.title());
        } finally {
            updatingUi = false;
        }
    }

    private void applyBibleFilter(UUID selectId) {
        String filter = categoryFilterCombo.getValue();
        List<StoryBibleEntryDto> filtered = allBibleEntries.stream()
                .filter(e -> filter == null || ALL_CATEGORIES.equals(filter)
                        || (e.category() != null && e.category().name().equals(filter)))
                .toList();

        bibleListView.getItems().setAll(filtered);
        bibleCountBadge.setText(filtered.size() == allBibleEntries.size()
                ? allBibleEntries.size() + " entries"
                : filtered.size() + " / " + allBibleEntries.size() + " entries");

        StoryBibleEntryDto match = null;
        if (selectId != null) {
            match = filtered.stream().filter(e -> selectId.equals(e.id())).findFirst().orElse(null);
        }
        if (match != null) {
            bibleListView.getSelectionModel().select(match);
            populateEntryEditor(match);
        } else {
            bibleListView.getSelectionModel().clearSelection();
            updateBibleSelectionButtons(null);
        }
    }

    private void populateEntryEditor(StoryBibleEntryDto entry) {
        updateBibleSelectionButtons(entry);
        if (entry == null) {
            return;
        }
        entryCategoryCombo.setValue(entry.category() != null ? entry.category() : StoryBibleCategory.CHARACTER);
        entryNameField.setText(nullSafe(entry.name()));
        entrySummaryField.setText(nullSafe(entry.summary()));
        entryDetailsArea.setText(nullSafe(entry.details()));
        entryTagsField.setText(entry.tags() != null ? String.join(", ", entry.tags()) : "");
        entryAttributesArea.setText(formatAttributes(entry.attributes()));
    }

    private void updateBibleSelectionButtons(StoryBibleEntryDto entry) {
        boolean hasSelection = entry != null;
        updateBibleButton.setDisable(!hasSelection);
        deleteBibleButton.setDisable(!hasSelection);
    }

    private void populateScreenplay(ScreenplayDto sp, String fallbackTitle) {
        if (sp == null) {
            screenplayTitleField.setText(nullSafe(fallbackTitle));
            fountainTextArea.clear();
            revisionBadge.setText("No revisions");
            revisionSelector.getItems().clear();
            revisionSelector.setValue(null);
            changeSummaryField.clear();
            approveRevisionCheck.setSelected(false);
            return;
        }

        screenplayTitleField.setText(nullSafe(sp.title()));
        fountainTextArea.setText(nullSafe(sp.fountainText()));
        revisionBadge.setText("Rev " + sp.currentRevision() + " • " + (sp.status() != null ? sp.status() : "DRAFT"));

        List<ScreenplayRevisionDto> revisions = sp.revisions() != null
                ? sp.revisions().stream()
                .sorted(Comparator.comparingInt(ScreenplayRevisionDto::revisionNumber).reversed())
                .toList()
                : List.of();
        revisionSelector.getItems().setAll(revisions);
        revisions.stream()
                .filter(r -> r.revisionNumber() == sp.currentRevision())
                .findFirst()
                .or(() -> revisions.stream().findFirst())
                .ifPresent(revisionSelector::setValue);

        changeSummaryField.clear();
        approveRevisionCheck.setSelected(false);
    }

    @FXML
    private void onNewBibleEntry() {
        bibleListView.getSelectionModel().clearSelection();
        String filter = categoryFilterCombo.getValue();
        if (filter != null && !ALL_CATEGORIES.equals(filter)) {
            entryCategoryCombo.setValue(StoryBibleCategory.valueOf(filter));
        } else {
            entryCategoryCombo.setValue(StoryBibleCategory.CHARACTER);
        }
        entryNameField.clear();
        entrySummaryField.clear();
        entryTagsField.clear();
        entryDetailsArea.clear();
        entryAttributesArea.clear();
        updateBibleSelectionButtons(null);
        entryNameField.requestFocus();
    }

    @FXML
    private void onCreateBibleEntry() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        String name = trim(entryNameField.getText());
        StoryBibleCategory category = entryCategoryCombo.getValue();
        if (category == null || name.isBlank()) {
            showWarning("Story Bible Entry", "Please select a category and enter a name.");
            return;
        }
        UUID projectId = context.currentProjectId();
        CreateStoryBibleEntryRequest req = new CreateStoryBibleEntryRequest(
                category,
                name,
                trim(entrySummaryField.getText()),
                nullSafe(entryDetailsArea.getText()),
                parseTags(entryTagsField.getText()),
                parseAttributes(entryAttributesArea.getText()),
                null);

        context.runAsync("Creating Story Bible entry '" + name + "'...",
                () -> context.client().createStoryBibleEntry(projectId, req),
                created -> {
                    pendingSelectEntryId = created.id();
                    context.setStatus("Created Story Bible entry: " + created.name());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onUpdateBibleEntry() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        StoryBibleEntryDto selected = bibleListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showWarning("Update Entry", "Select a Story Bible entry to update.");
            return;
        }
        String name = trim(entryNameField.getText());
        StoryBibleCategory category = entryCategoryCombo.getValue();
        if (category == null || name.isBlank()) {
            showWarning("Story Bible Entry", "Please select a category and enter a name.");
            return;
        }
        UUID projectId = context.currentProjectId();
        CreateStoryBibleEntryRequest req = new CreateStoryBibleEntryRequest(
                category,
                name,
                trim(entrySummaryField.getText()),
                nullSafe(entryDetailsArea.getText()),
                parseTags(entryTagsField.getText()),
                parseAttributes(entryAttributesArea.getText()),
                selected.primaryAssetVersionId());

        context.runAsync("Updating Story Bible entry '" + name + "'...",
                () -> context.client().updateStoryBibleEntry(projectId, selected.id(), req),
                updated -> {
                    pendingSelectEntryId = updated.id();
                    context.setStatus("Updated Story Bible entry: " + updated.name());
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onDeleteBibleEntry() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        StoryBibleEntryDto selected = bibleListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        UUID projectId = context.currentProjectId();
        context.runAsync("Deleting Story Bible entry '" + selected.name() + "'...", () -> {
            context.client().deleteStoryBibleEntry(projectId, selected.id());
            return selected.name();
        }, deletedName -> {
            onNewBibleEntry();
            context.setStatus("Deleted Story Bible entry: " + deletedName);
            context.reloadCurrentProject();
        });
    }

    @FXML
    private void onSaveRevision() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        String title = trim(screenplayTitleField.getText());
        String text = nullSafe(fountainTextArea.getText());
        if (title.isBlank() || text.isBlank()) {
            showWarning("Save Screenplay Revision", "Title and Fountain screenplay text are required.");
            return;
        }
        UUID projectId = context.currentProjectId();
        SaveScreenplayRequest req = new SaveScreenplayRequest(
                title,
                text,
                trim(changeSummaryField.getText()),
                approveRevisionCheck.isSelected());

        context.runAsync("Saving screenplay revision...",
                () -> context.client().saveScreenplayRevision(projectId, req),
                saved -> {
                    context.setStatus("Saved screenplay revision " + saved.currentRevision() + " (" + saved.status() + ")");
                    context.reloadCurrentProject();
                });
    }

    @FXML
    private void onExportFountain() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        UUID projectId = context.currentProjectId();
        context.runAsync("Preparing .fountain export...",
                () -> context.client().exportScreenplayFountain(projectId),
                export -> {
                    FileChooser chooser = new FileChooser();
                    chooser.setTitle("Export Fountain Screenplay");
                    chooser.setInitialFileName(export.filename() != null && !export.filename().isBlank()
                            ? export.filename()
                            : "screenplay.fountain");
                    chooser.getExtensionFilters().addAll(
                            new FileChooser.ExtensionFilter("Fountain Screenplay (*.fountain)", "*.fountain"),
                            new FileChooser.ExtensionFilter("All Files (*.*)", "*.*"));

                    Window window = fountainTextArea.getScene() != null ? fountainTextArea.getScene().getWindow() : null;
                    File target = chooser.showSaveDialog(window);
                    if (target == null) {
                        context.setStatus("Fountain export cancelled");
                        return;
                    }
                    try {
                        Files.writeString(target.toPath(), nullSafe(export.content()), StandardCharsets.UTF_8);
                        context.setStatus("Exported Fountain screenplay to " + target.getAbsolutePath());
                    } catch (IOException e) {
                        context.showError(e);
                    }
                });
    }

    @FXML
    private void onAutoParseScenes() {
        if (context == null || context.currentProjectId() == null) {
            return;
        }
        String fountainText = nullSafe(fountainTextArea.getText());
        List<ParsedScene> parsed = parseFountainScenes(fountainText);
        if (parsed.isEmpty()) {
            showWarning("Auto-Parse Scenes",
                    "No Fountain scene headings (e.g. INT. / EXT.) were found in the screenplay.");
            return;
        }

        ProjectDetail project = context.currentProject();
        List<SceneDto> existingScenes = project != null && project.scenes() != null ? project.scenes() : List.of();
        Set<String> existingHeadings = new LinkedHashSet<>();
        int maxSceneNumber = 0;
        for (SceneDto existing : existingScenes) {
            if (existing.heading() != null) {
                existingHeadings.add(existing.heading().trim().toUpperCase(Locale.ROOT));
            }
            if (existing.sceneNumber() > maxSceneNumber) {
                maxSceneNumber = existing.sceneNumber();
            }
        }

        List<CreateSceneRequest> toCreate = new ArrayList<>();
        int nextNumber = maxSceneNumber + 1;
        for (ParsedScene scene : parsed) {
            if (existingHeadings.contains(scene.heading().toUpperCase(Locale.ROOT))) {
                continue;
            }
            existingHeadings.add(scene.heading().toUpperCase(Locale.ROOT));
            toCreate.add(new CreateSceneRequest(
                    nextNumber++,
                    scene.heading(),
                    scene.locationName(),
                    scene.timeOfDay(),
                    scene.synopsis(),
                    scene.characterNames(),
                    List.of()));
        }

        if (toCreate.isEmpty()) {
            context.setStatus("All " + parsed.size() + " parsed scene heading(s) already exist in Production.");
            return;
        }

        UUID projectId = context.currentProjectId();
        context.runAsync("Creating " + toCreate.size() + " scene(s) from Fountain screenplay...", () -> {
            int createdCount = 0;
            for (CreateSceneRequest req : toCreate) {
                context.client().createScene(projectId, req);
                createdCount++;
            }
            return createdCount;
        }, createdCount -> {
            context.setStatus("Auto-parsed and created " + createdCount + " scene(s) in Production.");
            context.reloadCurrentProject();
        });
    }

    private record ParsedScene(
            String heading,
            String locationName,
            String timeOfDay,
            String synopsis,
            List<String> characterNames
    ) {}

    private static List<ParsedScene> parseFountainScenes(String fountainText) {
        String[] lines = fountainText.replace("\r\n", "\n").split("\n");
        List<Integer> headingIndices = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (!trimmed.isEmpty() && SCENE_HEADING_PATTERN.matcher(trimmed).matches()) {
                headingIndices.add(i);
            }
        }

        List<ParsedScene> scenes = new ArrayList<>();
        for (int h = 0; h < headingIndices.size(); h++) {
            int start = headingIndices.get(h);
            int end = (h + 1 < headingIndices.size()) ? headingIndices.get(h + 1) : lines.length;

            String rawHeading = lines[start].trim();
            String heading = rawHeading.startsWith(".") ? rawHeading.substring(1).trim() : rawHeading;
            String withoutPrefix = HEADING_PREFIX_PATTERN.matcher(heading).replaceFirst("").trim();

            String location = withoutPrefix;
            String timeOfDay = "DAY";
            int dashIdx = withoutPrefix.lastIndexOf(" - ");
            if (dashIdx > 0 && dashIdx + 3 < withoutPrefix.length()) {
                location = withoutPrefix.substring(0, dashIdx).trim();
                timeOfDay = withoutPrefix.substring(dashIdx + 3).trim();
            }

            StringBuilder synopsisBuilder = new StringBuilder();
            Set<String> characters = new LinkedHashSet<>();
            boolean prevBlank = true;
            for (int i = start + 1; i < end; i++) {
                String line = lines[i].trim();
                if (line.isEmpty()) {
                    prevBlank = true;
                    continue;
                }
                if (prevBlank && i + 1 < end && !lines[i + 1].trim().isEmpty()
                        && !line.endsWith(":")
                        && !line.startsWith(">")
                        && CHARACTER_CUE_PATTERN.matcher(line).matches()) {
                    String charName = line.replaceAll("\\s*\\([^)]+\\)$", "").trim();
                    if (!charName.isEmpty()) {
                        characters.add(charName);
                    }
                    prevBlank = false;
                    continue;
                }
                if (synopsisBuilder.length() < 240 && !line.startsWith(">") && !line.startsWith("/*")) {
                    if (synopsisBuilder.length() > 0) {
                        synopsisBuilder.append(' ');
                    }
                    synopsisBuilder.append(line);
                }
                prevBlank = false;
            }

            String synopsis = synopsisBuilder.toString().trim();
            if (synopsis.length() > 240) {
                synopsis = synopsis.substring(0, 237) + "...";
            }
            scenes.add(new ParsedScene(heading, location, timeOfDay, synopsis, List.copyOf(characters)));
        }
        return scenes;
    }

    private static Map<String, String> parseAttributes(String raw) {
        Map<String, String> attrs = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return attrs;
        }
        for (String line : raw.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                String key = trimmed.substring(0, eq).trim();
                String value = trimmed.substring(eq + 1).trim();
                if (!key.isEmpty()) {
                    attrs.put(key, value);
                }
            }
        }
        return attrs;
    }

    private static String formatAttributes(Map<String, String> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return "";
        }
        return attributes.entrySet().stream()
                .map(e -> e.getKey() + "=" + nullSafe(e.getValue()))
                .collect(Collectors.joining("\n"));
    }

    private static List<String> parseTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .distinct()
                .toList();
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
