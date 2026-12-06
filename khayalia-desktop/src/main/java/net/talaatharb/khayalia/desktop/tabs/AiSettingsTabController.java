package net.talaatharb.khayalia.desktop.tabs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.dto.AiDtos.*;
import net.talaatharb.khayalia.dto.ApiDtos.CapabilitiesResponse;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ApiDtos.ProviderCapability;
import net.talaatharb.khayalia.dto.MediaDtos.ProviderConfigDto;
import net.talaatharb.khayalia.dto.MediaDtos.SaveProviderConfigRequest;

/**
 * Controller for AI Co-Director & Draft Proposals, Model/API Provider configuration,
 * and Server Capabilities + First-Class Agent MCP integration instructions.
 */
public class AiSettingsTabController implements StudioTabController {

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private static final List<String> CONTEXT_SECTIONS =
            List.of("STORY", "SCENES", "SHOTS", "STORYBOARD", "REVIEW", "TIMELINE");
    private static final List<String> PROVIDER_CATEGORIES =
            List.of("IMAGE", "AUDIO", "VIDEO", "LLM", "3D");
    private static final List<String> PROVIDER_LOCALITIES =
            List.of("LOCAL", "EXTERNAL");

    @FXML private TabPane settingsSubTabPane;

    // Sub-tab 1: AI Co-Director & Proposals
    @FXML private Label activeLlmBadge;
    @FXML private ComboBox<String> contextSectionCombo;
    @FXML private TextField aiProviderField;
    @FXML private TextField aiModelField;
    @FXML private TextArea aiPromptArea;
    @FXML private CheckBox stageProposalCheck;
    @FXML private Button askAiButton;
    @FXML private TextArea transcriptArea;

    @FXML private Label proposalCountBadge;
    @FXML private ListView<AiProposalDto> proposalListView;
    @FXML private Label proposalTitleLabel;
    @FXML private Label proposalStatusBadge;
    @FXML private Label proposalMetaLabel;
    @FXML private TextArea proposalDetailArea;
    @FXML private TextField proposalCommentField;
    @FXML private Button acceptProposalButton;
    @FXML private Button rejectProposalButton;

    // Sub-tab 2: Model & API Providers
    @FXML private Label providerCountBadge;
    @FXML private ListView<ProviderConfigDto> providerListView;
    @FXML private TextField providerIdField;
    @FXML private TextField providerDisplayNameField;
    @FXML private ComboBox<String> providerCategoryCombo;
    @FXML private ComboBox<String> providerLocalityCombo;
    @FXML private TextField providerEndpointField;
    @FXML private TextField providerDefaultModelField;
    @FXML private PasswordField providerApiKeyField;
    @FXML private Label apiKeyStatusLabel;
    @FXML private Label providerHintLabel;
    @FXML private TextArea providerSettingsArea;
    @FXML private CheckBox providerEnabledCheck;

    // Grouped Dictation / STT (Whisper & Whistle) settings inside Model & API Providers
    @FXML private Label sttStatusBadge;
    @FXML private ComboBox<String> sttProviderCombo;
    @FXML private ComboBox<String> sttModelCombo;
    @FXML private TextField sttLanguageField;
    @FXML private TextField sttWhisperCliField;
    @FXML private TextField sttWhisperModelField;
    @FXML private TextField sttMcpBridgeUrlField;
    @FXML private CheckBox sttReplaceSelectionCheck;

    // Sub-tab 3: Server Capabilities & Agent MCP
    @FXML private Label serverUrlLabel;
    @FXML private Label deploymentModeLabel;
    @FXML private Label ffmpegBadge;
    @FXML private Label blenderBadge;
    @FXML private Label capabilityCountBadge;
    @FXML private ListView<ProviderCapability> capabilityListView;
    @FXML private Label mcpHintLabel;
    @FXML private TextArea mcpInstructionsArea;

    private StudioContext context;
    private ProviderConfigDto editingProvider;
    private String detectedOllamaModel;

    @FXML
    public void initialize() {
        contextSectionCombo.getItems().setAll(CONTEXT_SECTIONS);
        contextSectionCombo.setValue("STORY");

        providerCategoryCombo.getItems().setAll(PROVIDER_CATEGORIES);
        providerCategoryCombo.setValue("LLM");

        providerLocalityCombo.getItems().setAll(PROVIDER_LOCALITIES);
        providerLocalityCombo.setValue("LOCAL");

        sttProviderCombo.getItems().setAll("local-audio", "external-http-audio");
        sttProviderCombo.setValue("local-audio");
        sttModelCombo.getItems().setAll("auto", "whistle-stt", "whisper-cpp", "whisper-1", "gpt-4o-mini-transcribe", "local-energy-stt");
        sttModelCombo.setValue("auto");
        sttLanguageField.setText("auto");
        sttWhisperCliField.setText("whisper-cli");
        sttReplaceSelectionCheck.setSelected(true);

        proposalListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(AiProposalDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String type = item.type() != null ? item.type().name() : "PROPOSAL";
                    String status = item.status() != null ? item.status() : "PENDING";
                    String summary = item.summary() != null && !item.summary().isBlank()
                            ? "\n" + truncate(item.summary(), 120)
                            : "";
                    setText("[" + status + "] " + item.title() + "  (" + type + ")" + summary);
                }
            }
        });
        proposalListView.getSelectionModel().selectedItemProperty()
                .addListener((obs, oldVal, newVal) -> onProposalSelected(newVal));

        providerListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ProviderConfigDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String state = item.enabled() ? "ENABLED" : "DISABLED";
                    String keyInfo = item.apiKeyConfigured() ? " • API Key Set" : "";
                    String title = item.displayName() != null && !item.displayName().isBlank()
                            ? item.displayName() + " (" + item.providerId() + ")"
                            : item.providerId();
                    String model = item.defaultModel() != null && !item.defaultModel().isBlank()
                            ? " • model: " + item.defaultModel()
                            : "";
                    setText(title + "\n" + item.category() + " | " + item.locality()
                            + " | " + state + keyInfo + model);
                }
            }
        });
        providerListView.getSelectionModel().selectedItemProperty()
                .addListener((obs, oldVal, newVal) -> onProviderSelected(newVal));

        capabilityListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ProviderCapability item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String tasks = item.taskTypes() != null ? String.join(", ", item.taskTypes()) : "";
                    String avail = item.available() ? "AVAILABLE" : "UNAVAILABLE";
                    String cfg = item.configured() ? "Configured" : "Not Configured";
                    String notes = item.notes() != null && !item.notes().isBlank() ? "\n" + item.notes() : "";
                    setText(item.displayName() + " (" + item.providerId() + ")  [" + item.locality() + " • " + avail + " • " + cfg + "]"
                            + "\nTasks: " + tasks
                            + (item.modelFamily() != null && !item.modelFamily().isBlank() ? " | Family: " + item.modelFamily() : "")
                            + (item.license() != null && !item.license().isBlank() ? " | License: " + item.license() : "")
                            + notes);
                }
            }
        });

        onProposalSelected(null);
    }

    @Override
    public void bindContext(StudioContext context) {
        this.context = context;
        serverUrlLabel.setText("Server URL: " + context.serverUrl()
                + (context.isLocalManaged() ? " (Local Managed)" : " (Remote)"));
        mcpInstructionsArea.setText(buildMcpInstructions(context.serverUrl(), null));
    }

    @Override
    public void onProjectLoaded(ProjectDetail project) {
        if (context == null) return;
        if (project != null) {
            onRefreshProposals();
        }
        if (context.capabilities() != null) {
            renderCapabilities(context.capabilities());
        }
    }

    @Override
    public void onTabActivated() {
        if (context == null) return;
        if (context.currentProjectId() != null) {
            onRefreshProposals();
        }
        onRefreshProviders();
        onRefreshCapabilities();
    }

    // ==================== Sub-tab 1: AI Co-Director & Proposals ====================

    @FXML
    private void onAskAi() {
        if (context == null) return;
        String prompt = trimToEmpty(aiPromptArea.getText());
        if (prompt.isEmpty()) {
            showWarn("AI Co-Director", "Enter a prompt before asking the AI Co-Director.");
            return;
        }
        UUID projectId = context.currentProjectId();
        String section = contextSectionCombo.getValue() != null ? contextSectionCombo.getValue() : "STORY";
        AiAssistRequest req = new AiAssistRequest(
                projectId,
                trimToNull(aiProviderField.getText()),
                trimToNull(aiModelField.getText()),
                prompt,
                section,
                stageProposalCheck.isSelected()
        );

        askAiButton.setDisable(true);
        context.runAsync("Asking AI Co-Director (" + section + ")...",
                () -> context.client().aiAssist(req),
                resp -> {
                    askAiButton.setDisable(false);
                    appendTranscript(section, prompt, resp);
                    if (resp.proposals() != null && !resp.proposals().isEmpty()) {
                        onRefreshProposals();
                    }
                    context.setStatus("AI Co-Director responded via "
                            + safe(resp.providerId()) + "/" + safe(resp.modelId()));
                },
                err -> {
                    askAiButton.setDisable(false);
                    context.showError(err);
                });
    }

    private void appendTranscript(String section, String prompt, AiAssistResponse resp) {
        StringBuilder sb = new StringBuilder();
        if (!transcriptArea.getText().isBlank()) {
            sb.append("\n\n========================================\n\n");
        }
        String ts = resp.respondedAt() != null ? TIME_FMT.format(resp.respondedAt()) : "now";
        sb.append("[").append(ts).append(" | ").append(section).append("]\n");
        sb.append("YOU: ").append(prompt).append("\n\n");
        sb.append("AI (").append(safe(resp.providerId())).append(" / ").append(safe(resp.modelId())).append("):\n");
        sb.append(safe(resp.reply()));
        if (resp.proposals() != null && !resp.proposals().isEmpty()) {
            sb.append("\n\nStaged ").append(resp.proposals().size()).append(" draft proposal(s):");
            for (AiProposalDto p : resp.proposals()) {
                sb.append("\n  • ").append(p.title()).append(" [").append(p.type()).append(" / ").append(p.status()).append("]");
            }
        }
        transcriptArea.appendText(sb.toString());
        transcriptArea.positionCaret(transcriptArea.getLength());
    }

    @FXML
    private void onClearTranscript() {
        transcriptArea.clear();
    }

    @FXML
    private void onRefreshProposals() {
        if (context == null || context.currentProjectId() == null) return;
        UUID projectId = context.currentProjectId();
        UUID selectedId = proposalListView.getSelectionModel().getSelectedItem() != null
                ? proposalListView.getSelectionModel().getSelectedItem().id()
                : null;
        context.runAsync("Loading AI draft proposals...",
                () -> context.client().listProposals(projectId),
                proposals -> {
                    proposalListView.getItems().setAll(proposals);
                    long pending = proposals.stream()
                            .filter(p -> "PENDING".equalsIgnoreCase(p.status()))
                            .count();
                    proposalCountBadge.setText(pending + " Pending / " + proposals.size() + " Total");
                    if (selectedId != null) {
                        proposals.stream()
                                .filter(p -> p.id().equals(selectedId))
                                .findFirst()
                                .ifPresent(p -> proposalListView.getSelectionModel().select(p));
                    } else if (!proposals.isEmpty()) {
                        proposalListView.getSelectionModel().selectFirst();
                    } else {
                        onProposalSelected(null);
                    }
                });
    }

    private void onProposalSelected(AiProposalDto proposal) {
        if (proposal == null) {
            proposalTitleLabel.setText("Select a proposal to review");
            proposalStatusBadge.setText("—");
            proposalStatusBadge.setStyle("");
            proposalMetaLabel.setText("");
            proposalDetailArea.clear();
            acceptProposalButton.setDisable(true);
            rejectProposalButton.setDisable(true);
            return;
        }

        proposalTitleLabel.setText(proposal.title());
        String status = proposal.status() != null ? proposal.status() : "PENDING";
        proposalStatusBadge.setText(status);
        if ("ACCEPTED".equalsIgnoreCase(status)) {
            proposalStatusBadge.setStyle("-fx-background-color: #DCFCE7; -fx-text-fill: #166534;");
        } else if ("REJECTED".equalsIgnoreCase(status)) {
            proposalStatusBadge.setStyle("-fx-background-color: #FEE2E2; -fx-text-fill: #991B1B;");
        } else {
            proposalStatusBadge.setStyle("-fx-background-color: #FEF3C7; -fx-text-fill: #92400E;");
        }

        StringBuilder meta = new StringBuilder();
        meta.append("Type: ").append(proposal.type());
        if (proposal.providerId() != null) {
            meta.append("  •  Provider: ").append(proposal.providerId());
        }
        if (proposal.modelId() != null) {
            meta.append("/").append(proposal.modelId());
        }
        if (proposal.createdAt() != null) {
            meta.append("  •  Created: ").append(TIME_FMT.format(proposal.createdAt()));
        }
        if (proposal.decidedAt() != null) {
            meta.append("  •  Decided: ").append(TIME_FMT.format(proposal.decidedAt()));
        }
        proposalMetaLabel.setText(meta.toString());

        StringBuilder detail = new StringBuilder();
        if (proposal.summary() != null && !proposal.summary().isBlank()) {
            detail.append("Summary:\n").append(proposal.summary()).append("\n\n");
        }
        if (proposal.rationale() != null && !proposal.rationale().isBlank()) {
            detail.append("Rationale:\n").append(proposal.rationale()).append("\n\n");
        }
        if (proposal.payload() != null && !proposal.payload().isEmpty()) {
            detail.append("Staged Payload:\n");
            try {
                detail.append(JSON.writeValueAsString(proposal.payload()));
            } catch (Exception e) {
                detail.append(proposal.payload());
            }
        }
        proposalDetailArea.setText(detail.toString().trim());

        boolean isPending = "PENDING".equalsIgnoreCase(status);
        acceptProposalButton.setDisable(!isPending);
        rejectProposalButton.setDisable(!isPending);
    }

    @FXML
    private void onAcceptProposal() {
        decideSelectedProposal(true);
    }

    @FXML
    private void onRejectProposal() {
        decideSelectedProposal(false);
    }

    private void decideSelectedProposal(boolean accept) {
        AiProposalDto selected = proposalListView.getSelectionModel().getSelectedItem();
        if (context == null || context.currentProjectId() == null || selected == null) return;

        UUID projectId = context.currentProjectId();
        ProposalDecisionRequest req = new ProposalDecisionRequest(
                accept,
                trimToNull(proposalCommentField.getText())
        );

        acceptProposalButton.setDisable(true);
        rejectProposalButton.setDisable(true);

        context.runAsync((accept ? "Applying" : "Rejecting") + " proposal '" + selected.title() + "'...",
                () -> context.client().decideProposal(projectId, selected.id(), req),
                decided -> {
                    proposalCommentField.clear();
                    onRefreshProposals();
                    if (accept) {
                        context.reloadCurrentProject();
                        context.setStatus("Accepted & applied draft proposal: " + decided.title());
                    } else {
                        context.setStatus("Rejected proposal: " + decided.title());
                    }
                },
                err -> {
                    onProposalSelected(selected);
                    context.showError(err);
                });
    }

    // ==================== Sub-tab 2: Model & API Providers ====================

    @FXML
    private void onRefreshProviders() {
        if (context == null) return;
        String selectedId = providerListView.getSelectionModel().getSelectedItem() != null
                ? providerListView.getSelectionModel().getSelectedItem().providerId()
                : null;
        context.runAsync("Loading configured model & API providers...",
                () -> context.client().listProviders(),
                providers -> {
                    providerListView.getItems().setAll(providers);
                    providerCountBadge.setText(providers.size() + (providers.size() == 1 ? " Provider" : " Providers"));
                    providers.stream()
                            .filter(p -> "stt-dictation".equalsIgnoreCase(p.providerId()))
                            .findFirst()
                            .ifPresent(this::populateSttSettingsForm);
                    if (selectedId != null) {
                        providers.stream()
                                .filter(p -> p.providerId().equals(selectedId))
                                .findFirst()
                                .ifPresent(p -> providerListView.getSelectionModel().select(p));
                    } else if (!providers.isEmpty()) {
                        providerListView.getSelectionModel().selectFirst();
                    }
                });
    }

    private void onProviderSelected(ProviderConfigDto provider) {
        editingProvider = provider;
        if (provider == null) return;
        providerIdField.setText(safe(provider.providerId()));
        providerDisplayNameField.setText(safe(provider.displayName()));
        if (provider.category() != null && !provider.category().isBlank()) {
            if (!providerCategoryCombo.getItems().contains(provider.category())) {
                providerCategoryCombo.getItems().add(provider.category());
            }
            providerCategoryCombo.setValue(provider.category());
        }
        if (provider.locality() != null && !provider.locality().isBlank()) {
            providerLocalityCombo.setValue(provider.locality());
        }
        providerEndpointField.setText(safe(provider.endpointUrl()));
        providerDefaultModelField.setText(safe(provider.defaultModel()));
        providerApiKeyField.clear();
        apiKeyStatusLabel.setText(provider.apiKeyConfigured()
                ? "API key is configured on the server (leave blank to preserve existing key)."
                : "No API key stored for this provider.");
        providerSettingsArea.setText(formatKeyValues(provider.settings()));
        providerEnabledCheck.setSelected(provider.enabled());
    }

    @FXML
    private void onPresetOllamaLocal() {
        String defaultModel = (detectedOllamaModel != null && !detectedOllamaModel.isBlank())
                ? detectedOllamaModel
                : "qwen2.5:3b";
        selectOrPresetProvider(
                "ollama-local",
                "Local Ollama LLM",
                "LLM",
                "LOCAL",
                "http://127.0.0.1:11434/v1",
                defaultModel,
                Map.of(),
                "Local Ollama OpenAI-compatible chat LLM (http://127.0.0.1:11434/v1). Auto-detected when Ollama is running."
        );
    }

    @FXML
    private void onPresetExternalImage() {
        selectOrPresetProvider(
                "external-http-image",
                "External HTTP Image API (OpenAI-compatible)",
                "IMAGE",
                "EXTERNAL",
                "https://api.openai.com/v1",
                "gpt-image-1",
                Map.of(),
                "OpenAI-compatible Image API (/v1/images/generations & /v1/images/edits). Enter API key above."
        );
    }

    @FXML
    private void onPresetExternalAudio() {
        selectOrPresetProvider(
                "external-http-audio",
                "External HTTP Audio API (OpenAI / ElevenLabs)",
                "AUDIO",
                "EXTERNAL",
                "https://api.openai.com/v1",
                "gpt-4o-mini-tts",
                Map.of("responseFormat", "wav"),
                "OpenAI or ElevenLabs Audio API (TTS, Voice Clone, Music/SFX, STT). Set apiStyle=elevenlabs for ElevenLabs."
        );
    }

    @FXML
    private void onPresetExternalLlm() {
        selectOrPresetProvider(
                "external-llm",
                "External OpenAI-Compatible Chat LLM",
                "LLM",
                "EXTERNAL",
                "https://api.openai.com/v1",
                "gpt-4o-mini",
                Map.of(),
                "OpenAI-compatible Chat LLM for AI Studio Assistant (also supports local Ollama at http://127.0.0.1:11434/v1)."
        );
    }

    @FXML
    private void onPresetLocalSdCpp() {
        Path defaultDir = Path.of(System.getProperty("user.home", "."), ".khayalia", "models", "image");
        selectOrPresetProvider(
                "local-sdcpp",
                "Local stable-diffusion.cpp (sd-cli)",
                "IMAGE",
                "LOCAL",
                "",
                "sdxs-512",
                Map.of("sdCliPath", "sd-cli", "modelsDir", defaultDir.toString()),
                "Local image-gen diffusion via sd-cli. Configure sdCliPath and modelsDir in Settings below."
        );
    }

    @FXML
    private void onPresetLocalAudio() {
        Path defaultDir = Path.of(System.getProperty("user.home", "."), ".khayalia", "models", "audio");
        selectOrPresetProvider(
                "local-audio",
                "Local Audio Engine (stt-tts)",
                "AUDIO",
                "LOCAL",
                "",
                "local-synth",
                Map.of(
                        "modelsDir", defaultDir.toString(),
                        "sttTtsMcpUrl", "http://127.0.0.1:8790/mcp",
                        "useWindowsSpeech", "true"
                ),
                "Local stt-tts audio engine. Configure modelsDir and optional sttTtsMcpUrl bridge URL in Settings below."
        );
    }

    @FXML
    private void onPresetSttDictation() {
        Path defaultModel = Path.of(System.getProperty("user.home", "."), ".khayalia", "models", "audio", "whisper", "ggml-base.en.bin");
        selectOrPresetProvider(
                "stt-dictation",
                "Dictation STT (Whisper / Whistle)",
                "AUDIO",
                "LOCAL",
                "",
                "auto",
                Map.of(
                        "sttProvider", "local-audio",
                        "language", "auto",
                        "whisperCliPath", "whisper-cli",
                        "whisperModelPath", defaultModel.toString(),
                        "replaceSelection", "true"
                ),
                "Shared dictation STT profile used by Story & Scene microphone buttons. Model 'auto' prefers installed Whistle/Whisper models before falling back. Set sttProvider=external-http-audio for OpenAI Whisper API."
        );
    }

    private void populateSttSettingsForm(ProviderConfigDto cfg) {
        if (cfg == null) return;
        if (context != null) {
            context.updateSttSettingsFromConfig(cfg);
        }
        Map<String, String> settings = cfg.settings() != null ? cfg.settings() : Map.of();
        String backend = settings.getOrDefault("sttProvider", "local-audio");
        if (!sttProviderCombo.getItems().contains(backend)) {
            sttProviderCombo.getItems().add(backend);
        }
        sttProviderCombo.setValue(backend);
        String model = cfg.defaultModel() != null && !cfg.defaultModel().isBlank() ? cfg.defaultModel() : "auto";
        sttModelCombo.setValue(model);
        sttLanguageField.setText(settings.getOrDefault("language", "auto"));
        sttWhisperCliField.setText(settings.getOrDefault("whisperCliPath", "whisper-cli"));
        sttWhisperModelField.setText(settings.getOrDefault("whisperModelPath", ""));
        sttMcpBridgeUrlField.setText(settings.getOrDefault("sttTtsMcpUrl", ""));
        sttReplaceSelectionCheck.setSelected(Boolean.parseBoolean(settings.getOrDefault("replaceSelection", "true")));
        sttStatusBadge.setText(backend + " / " + model);
    }

    @FXML
    private void onSaveSttSettings() {
        if (context == null) return;
        String backend = sttProviderCombo.getValue() != null && !sttProviderCombo.getValue().isBlank()
                ? sttProviderCombo.getValue().trim() : "local-audio";
        String model = sttModelCombo.getEditor() != null && !sttModelCombo.getEditor().getText().isBlank()
                ? sttModelCombo.getEditor().getText().trim()
                : (sttModelCombo.getValue() != null ? sttModelCombo.getValue().trim() : "auto");
        String lang = trimToEmpty(sttLanguageField.getText());
        if (lang.isEmpty()) lang = "auto";

        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("sttProvider", backend);
        settings.put("language", lang);
        settings.put("replaceSelection", Boolean.toString(sttReplaceSelectionCheck.isSelected()));
        String cli = trimToNull(sttWhisperCliField.getText());
        if (cli != null) settings.put("whisperCliPath", cli);
        String modelPath = trimToNull(sttWhisperModelField.getText());
        if (modelPath != null) settings.put("whisperModelPath", modelPath);
        String mcpUrl = trimToNull(sttMcpBridgeUrlField.getText());
        if (mcpUrl != null) settings.put("sttTtsMcpUrl", mcpUrl);

        String locality = "external-http-audio".equalsIgnoreCase(backend) ? "EXTERNAL" : "LOCAL";
        SaveProviderConfigRequest req = new SaveProviderConfigRequest(
                "stt-dictation",
                "Dictation STT (Whisper / Whistle)",
                "AUDIO",
                locality,
                null,
                model,
                null,
                true,
                settings
        );

        context.runAsync("Saving dictation STT settings...",
                () -> context.client().saveProvider(req),
                saved -> {
                    populateSttSettingsForm(saved);
                    onRefreshProviders();
                    context.setStatus("Saved dictation STT settings (" + backend + " / " + model + ")");
                });
    }

    private void selectOrPresetProvider(
            String providerId,
            String displayName,
            String category,
            String locality,
            String endpointUrl,
            String defaultModel,
            Map<String, String> defaultSettings,
            String hint
    ) {
        if (providerHintLabel != null) {
            providerHintLabel.setText(hint);
        }
        Optional<ProviderConfigDto> existing = providerListView.getItems().stream()
                .filter(p -> providerId.equalsIgnoreCase(p.providerId()))
                .findFirst();
        if (existing.isPresent()) {
            providerListView.getSelectionModel().select(existing.get());
            onProviderSelected(existing.get());
            if ((existing.get().settings() == null || existing.get().settings().isEmpty()) && !defaultSettings.isEmpty()) {
                providerSettingsArea.setText(formatKeyValues(defaultSettings));
            }
            return;
        }
        editingProvider = null;
        providerListView.getSelectionModel().clearSelection();
        providerIdField.setText(providerId);
        providerDisplayNameField.setText(displayName);
        providerCategoryCombo.setValue(category);
        providerLocalityCombo.setValue(locality);
        providerEndpointField.setText(endpointUrl);
        providerDefaultModelField.setText(defaultModel);
        providerApiKeyField.clear();
        apiKeyStatusLabel.setText("No API key stored.");
        providerSettingsArea.setText(formatKeyValues(defaultSettings));
        providerEnabledCheck.setSelected(true);
    }

    @FXML
    private void onClearProviderForm() {
        editingProvider = null;
        providerListView.getSelectionModel().clearSelection();
        providerIdField.clear();
        providerDisplayNameField.clear();
        providerCategoryCombo.setValue("LLM");
        providerLocalityCombo.setValue("LOCAL");
        providerEndpointField.clear();
        providerDefaultModelField.clear();
        providerApiKeyField.clear();
        apiKeyStatusLabel.setText("No API key stored.");
        providerSettingsArea.clear();
        providerEnabledCheck.setSelected(true);
    }

    @FXML
    private void onSaveProvider() {
        if (context == null) return;
        String providerId = trimToEmpty(providerIdField.getText());
        if (providerId.isEmpty()) {
            showWarn("Validation", "Provider ID is required.");
            return;
        }
        String category = providerCategoryCombo.getValue() != null ? providerCategoryCombo.getValue() : "LLM";
        String locality = providerLocalityCombo.getValue() != null ? providerLocalityCombo.getValue() : "LOCAL";
        Map<String, String> settings = parseKeyValues(providerSettingsArea.getText());

        SaveProviderConfigRequest req = new SaveProviderConfigRequest(
                providerId,
                trimToNull(providerDisplayNameField.getText()),
                category,
                locality,
                trimToNull(providerEndpointField.getText()),
                trimToNull(providerDefaultModelField.getText()),
                trimToNull(providerApiKeyField.getText()),
                providerEnabledCheck.isSelected(),
                settings
        );

        context.runAsync("Saving provider '" + providerId + "'...",
                () -> context.client().saveProvider(req),
                saved -> {
                    providerApiKeyField.clear();
                    if ("stt-dictation".equalsIgnoreCase(saved.providerId())) {
                        populateSttSettingsForm(saved);
                    }
                    onRefreshProviders();
                    onRefreshCapabilities();
                    context.setStatus("Saved provider '" + saved.providerId() + "'");
                });
    }

    // ==================== Sub-tab 3: Server Capabilities & Agent MCP ====================

    @FXML
    private void onRefreshCapabilities() {
        if (context == null) return;
        context.runAsync("Fetching server capabilities...",
                () -> context.client().capabilities(),
                this::renderCapabilities);
    }

    private void renderCapabilities(CapabilitiesResponse caps) {
        if (caps == null) return;
        serverUrlLabel.setText("Server URL: " + context.serverUrl()
                + (context.isLocalManaged() ? " (Local Managed)" : " (Remote)"));
        deploymentModeLabel.setText(String.format("%s  •  API %s  •  Deployment Mode: %s",
                safe(caps.applicationName()),
                safe(caps.apiVersion()),
                safe(caps.deploymentMode())));

        styleAvailabilityBadge(ffmpegBadge, "FFmpeg", caps.ffmpegAvailable());
        styleAvailabilityBadge(blenderBadge, "Blender", caps.blenderAvailable());

        List<ProviderCapability> providers = caps.providers() != null ? caps.providers() : List.of();
        capabilityListView.getItems().setAll(providers);
        capabilityCountBadge.setText(providers.size() + " Capabilities");
        updateActiveLlmBadge(caps);

        if (caps.mcpEndpointHint() != null && !caps.mcpEndpointHint().isBlank()) {
            mcpHintLabel.setText("Server MCP Hint: " + caps.mcpEndpointHint());
        }
        mcpInstructionsArea.setText(buildMcpInstructions(context.serverUrl(), caps.mcpEndpointHint()));
    }

    private void updateActiveLlmBadge(CapabilitiesResponse caps) {
        Optional<String> ollamaModel = extractDetectedOllamaModel(caps);
        detectedOllamaModel = ollamaModel.orElse(null);
        if (activeLlmBadge == null) {
            return;
        }
        if (ollamaModel.isPresent()) {
            activeLlmBadge.setText("Ollama: " + ollamaModel.get());
            activeLlmBadge.setStyle("-fx-background-color: #DCFCE7; -fx-text-fill: #166534;");
        } else {
            activeLlmBadge.setText("Local Studio Copilot");
            activeLlmBadge.setStyle("");
        }
    }

    public static Optional<String> extractDetectedOllamaModel(CapabilitiesResponse caps) {
        if (caps == null || caps.providers() == null) {
            return Optional.empty();
        }
        return caps.providers().stream()
                .filter(p -> "ollama-local".equalsIgnoreCase(p.providerId()) && p.available())
                .map(ProviderCapability::modelFamily)
                .filter(f -> f != null && !f.isBlank())
                .map(f -> f.split(",")[0].trim())
                .filter(s -> !s.isBlank())
                .findFirst();
    }

    private void styleAvailabilityBadge(Label badge, String name, boolean available) {
        if (available) {
            badge.setText(name + ": Available");
            badge.setStyle("-fx-background-color: #DCFCE7; -fx-text-fill: #166534;");
        } else {
            badge.setText(name + ": Not Found");
            badge.setStyle("-fx-background-color: #FEF3C7; -fx-text-fill: #92400E;");
        }
    }

    private String buildMcpInstructions(String serverUrl, String endpointHint) {
        String url = serverUrl != null && !serverUrl.isBlank() ? serverUrl : "http://127.0.0.1:8780";
        String tokenPath = Path.of(System.getProperty("user.home", "~"), ".khayalia", "local-api-token")
                .toString().replace("\\", "\\\\");
        return """
                # Connect External AI Agents to Khayalia Studio (STDIO MCP Server)
                # Compatible with Claude Desktop, GitHub Copilot CLI, Codex, and Cursor.
                # Local API token file: ~/.khayalia/local-api-token
                #
                # 1) Claude Desktop / Copilot CLI / Codex MCP config:
                {
                  "mcpServers": {
                    "khayalia": {
                      "command": "java",
                      "args": [
                        "-jar",
                        "khayalia-mcp/target/khayalia-mcp-0.1.0-SNAPSHOT.jar"
                      ],
                      "env": {
                        "KHAYALIA_SERVER_URL": "%s",
                        "KHAYALIA_TOKEN_FILE": "%s"
                      }
                    }
                  }
                }

                # 2) VS Code Copilot (.vscode/mcp.json):
                {
                  "servers": {
                    "khayalia": {
                      "type": "stdio",
                      "command": "java",
                      "args": [
                        "-jar",
                        "khayalia-mcp/target/khayalia-mcp-0.1.0-SNAPSHOT.jar"
                      ],
                      "env": {
                        "KHAYALIA_SERVER_URL": "%s",
                        "KHAYALIA_TOKEN_FILE": "%s"
                      }
                    }
                  }
                }
                %s""".formatted(
                url,
                tokenPath,
                url,
                tokenPath,
                endpointHint != null && !endpointHint.isBlank() ? "\n# Server hint: " + endpointHint + "\n" : ""
        );
    }

    @FXML
    private void onCopyMcpSnippet() {
        String url = context != null && context.serverUrl() != null ? context.serverUrl() : "http://127.0.0.1:8780";
        String tokenPath = Path.of(System.getProperty("user.home", "~"), ".khayalia", "local-api-token")
                .toString().replace("\\", "\\\\");
        String jsonSnippet = """
                {
                  "mcpServers": {
                    "khayalia": {
                      "command": "java",
                      "args": [
                        "-jar",
                        "khayalia-mcp/target/khayalia-mcp-0.1.0-SNAPSHOT.jar"
                      ],
                      "env": {
                        "KHAYALIA_SERVER_URL": "%s",
                        "KHAYALIA_TOKEN_FILE": "%s"
                      }
                    }
                  }
                }""".formatted(url, tokenPath);

        ClipboardContent content = new ClipboardContent();
        content.putString(jsonSnippet);
        Clipboard.getSystemClipboard().setContent(content);
        if (context != null) {
            context.setStatus("Copied khayalia-mcp JSON configuration to clipboard");
        }
    }

    private static Map<String, String> parseKeyValues(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return map;
        for (String line : raw.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                String k = trimmed.substring(0, eq).trim();
                String v = trimmed.substring(eq + 1).trim();
                if (!k.isEmpty()) map.put(k, v);
            }
        }
        return map;
    }

    private static String formatKeyValues(Map<String, String> map) {
        if (map == null || map.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (!sb.isEmpty()) sb.append('\n');
            sb.append(e.getKey()).append('=').append(safe(e.getValue()));
        }
        return sb.toString();
    }

    private void showWarn(String header, String content) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        alert.setTitle("Khayalia AI & Settings");
        alert.setHeaderText(header);
        alert.setContentText(content);
        alert.show();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) return safe(s);
        return s.substring(0, max - 1) + "…";
    }
}
