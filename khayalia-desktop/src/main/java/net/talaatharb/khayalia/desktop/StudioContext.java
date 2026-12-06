package net.talaatharb.khayalia.desktop;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import net.talaatharb.khayalia.connector.StudioClient;
import net.talaatharb.khayalia.desktop.audio.DesktopAudioRecorder;
import net.talaatharb.khayalia.dto.ApiDtos.CapabilitiesResponse;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectSummary;
import net.talaatharb.khayalia.dto.MediaDtos.ProviderConfigDto;

/**
 * Shared client-side state and background task coordinator passed to every stage/tab controller.
 * All HTTP calls execute on a background thread pool; UI callbacks run on the JavaFX Application Thread.
 */
public final class StudioContext implements AutoCloseable {
    public record SttDictationSettings(String providerId, String modelId, String language, boolean replaceSelection) {
        public static final SttDictationSettings DEFAULT =
                new SttDictationSettings("local-audio", "auto", "auto", true);

        public static SttDictationSettings defaults() {
            return DEFAULT;
        }
    }

    private final StudioClient client;
    private final String serverUrl;
    private final boolean localManaged;
    private final DesktopAudioRecorder audioRecorder = new DesktopAudioRecorder();
    private final ExecutorService executor = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "khayalia-ui-worker");
        t.setDaemon(true);
        return t;
    });

    private volatile CapabilitiesResponse capabilities;
    private volatile List<ProjectSummary> projects = List.of();
    private volatile ProjectDetail currentProject;
    private volatile SttDictationSettings sttSettings = SttDictationSettings.DEFAULT;

    private final List<Consumer<List<ProjectSummary>>> projectsListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<ProjectDetail>> projectListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<String>> statusListeners = new CopyOnWriteArrayList<>();

    public StudioContext(StudioClient client, String serverUrl, boolean localManaged) {
        this.client = client;
        this.serverUrl = serverUrl;
        this.localManaged = localManaged;
    }

    public StudioClient client() {
        return client;
    }

    public String serverUrl() {
        return serverUrl;
    }

    public boolean isLocalManaged() {
        return localManaged;
    }

    public CapabilitiesResponse capabilities() {
        return capabilities;
    }

    public List<ProjectSummary> projects() {
        return projects;
    }

    public ProjectDetail currentProject() {
        return currentProject;
    }

    public DesktopAudioRecorder audioRecorder() {
        return audioRecorder;
    }

    public SttDictationSettings sttSettings() {
        return sttSettings;
    }

    public String activeSttSummary() {
        SttDictationSettings s = sttSettings;
        return s.providerId() + " / " + s.modelId() + " [" + s.language() + "]";
    }

    public void updateSttSettingsFromConfig(ProviderConfigDto cfg) {
        if (cfg == null) return;
        var map = cfg.settings() != null ? cfg.settings() : java.util.Map.<String, String>of();
        String prov = map.getOrDefault("sttProvider", "local-audio");
        if (prov == null || prov.isBlank()) prov = "local-audio";
        String model = cfg.defaultModel() != null && !cfg.defaultModel().isBlank() ? cfg.defaultModel() : "auto";
        String lang = map.getOrDefault("language", "auto");
        if (lang == null || lang.isBlank()) lang = "auto";
        boolean replace = Boolean.parseBoolean(map.getOrDefault("replaceSelection", "true"));
        this.sttSettings = new SttDictationSettings(prov, model, lang, replace);
    }

    public UUID currentProjectId() {
        return currentProject != null ? currentProject.id() : null;
    }

    public void onProjectsChanged(Consumer<List<ProjectSummary>> listener) {
        projectsListeners.add(listener);
    }

    public void onProjectChanged(Consumer<ProjectDetail> listener) {
        projectListeners.add(listener);
    }

    public void onStatus(Consumer<String> listener) {
        statusListeners.add(listener);
    }

    public void setStatus(String message) {
        Runnable task = () -> statusListeners.forEach(l -> l.accept(message));
        if (Platform.isFxApplicationThread()) task.run();
        else Platform.runLater(task);
    }

    public <T> void runAsync(String statusLabel, Supplier<T> work, Consumer<T> onSuccess) {
        runAsync(statusLabel, work, onSuccess, this::showError);
    }

    public <T> void runAsync(String statusLabel, Supplier<T> work, Consumer<T> onSuccess, Consumer<Throwable> onError) {
        if (statusLabel != null && !statusLabel.isBlank()) {
            setStatus(statusLabel);
        }
        executor.submit(() -> {
            try {
                T result = work.get();
                Platform.runLater(() -> {
                    if (onSuccess != null) onSuccess.accept(result);
                });
            } catch (Throwable t) {
                Platform.runLater(() -> {
                    setStatus("Error: " + rootMessage(t));
                    if (onError != null) onError.accept(t);
                });
            }
        });
    }

    public void bootstrap() {
        runAsync("Loading Khayalia Studio workspace...", () -> {
            capabilities = client.capabilities();
            try {
                client.listProviders().stream()
                        .filter(p -> "stt-dictation".equalsIgnoreCase(p.providerId()))
                        .findFirst()
                        .ifPresent(this::updateSttSettingsFromConfig);
            } catch (Exception ignored) {
                // Keep default dictation settings if provider list is unavailable.
            }
            List<ProjectSummary> list = client.listProjects();
            ProjectDetail first = list.isEmpty() ? client.createSampleProject() : client.getProject(list.get(0).id());
            if (list.isEmpty()) {
                list = client.listProjects();
            }
            projects = list;
            currentProject = first;
            return first;
        }, detail -> {
            projectsListeners.forEach(l -> l.accept(projects));
            projectListeners.forEach(l -> l.accept(detail));
            setStatus("Ready (" + (localManaged ? "Local Server " : "Remote ") + serverUrl + ")");
        });
    }

    public void refreshProjects(UUID selectId) {
        runAsync("Refreshing projects...", () -> {
            List<ProjectSummary> list = client.listProjects();
            projects = list;
            UUID target = selectId != null ? selectId
                    : (currentProject != null ? currentProject.id()
                    : (list.isEmpty() ? null : list.get(0).id()));
            ProjectDetail detail = target != null ? client.getProject(target) : null;
            currentProject = detail;
            return detail;
        }, detail -> {
            projectsListeners.forEach(l -> l.accept(projects));
            if (detail != null) {
                projectListeners.forEach(l -> l.accept(detail));
            }
            setStatus("Loaded " + projects.size() + " project(s)");
        });
    }

    public void selectProject(UUID projectId) {
        if (projectId == null) return;
        runAsync("Opening project...", () -> {
            ProjectDetail detail = client.getProject(projectId);
            currentProject = detail;
            return detail;
        }, detail -> {
            projectListeners.forEach(l -> l.accept(detail));
            setStatus("Active project: " + detail.title());
        });
    }

    public void reloadCurrentProject() {
        UUID id = currentProjectId();
        if (id != null) {
            selectProject(id);
        }
    }

    public void showError(Throwable t) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Khayalia Studio");
        alert.setHeaderText("Action could not be completed");
        alert.setContentText(rootMessage(t));
        alert.show();
    }

    public static String rootMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getMessage() != null ? cur.getMessage() : cur.getClass().getSimpleName();
    }

    @Override
    public void close() {
        audioRecorder.cancel();
        executor.shutdownNow();
    }
}
