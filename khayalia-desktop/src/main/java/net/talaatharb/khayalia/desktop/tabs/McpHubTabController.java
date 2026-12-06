package net.talaatharb.khayalia.desktop.tabs;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.VBox;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.desktop.StudioTabController;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.McpDtos.*;

/**
 * Direct MCP Client Hub allowing users to configure STDIO / Streamable HTTP / SSE MCP servers,
 * inspect discovered tools, auto-generate schema-driven input forms, and invoke tools directly
 * without any AI model in the loop.
 */
public class McpHubTabController implements StudioTabController {

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"([^\"]*)\"|'([^']*)'|(\\S+)");

    @FXML private Label serverCountBadge;
    @FXML private Label connectionStatusBadge;
    @FXML private ListView<McpServerConfigDto> serverListView;
    @FXML private Label serverStatusDetailLabel;
    @FXML private Button connectButton;
    @FXML private Button disconnectButton;
    @FXML private Button refreshToolsButton;
    @FXML private Button deleteServerButton;

    @FXML private TextField serverNameField;
    @FXML private ComboBox<McpTransportType> transportCombo;
    @FXML private Label commandLabel;
    @FXML private TextField commandField;
    @FXML private Label argsLabel;
    @FXML private TextField argsField;
    @FXML private Label endpointLabel;
    @FXML private TextField endpointUrlField;
    @FXML private Label bearerLabel;
    @FXML private PasswordField bearerTokenField;
    @FXML private TextField descriptionField;
    @FXML private Label keyValueLabel;
    @FXML private TextArea keyValueArea;
    @FXML private CheckBox autoConnectCheck;

    @FXML private Label toolCountBadge;
    @FXML private TextField toolFilterField;
    @FXML private ListView<McpToolInfoDto> toolListView;
    @FXML private TextArea schemaPreviewArea;

    @FXML private CheckBox rawJsonToggle;
    @FXML private Label selectedToolNameLabel;
    @FXML private Label selectedToolDescLabel;
    @FXML private ScrollPane dynamicFormScroll;
    @FXML private VBox dynamicFormContainer;
    @FXML private VBox rawJsonPane;
    @FXML private TextArea rawJsonArea;
    @FXML private CheckBox saveAsAssetCheck;
    @FXML private TextField saveAssetNameField;
    @FXML private Button runToolButton;

    @FXML private Label elapsedBadge;
    @FXML private Label resultStatusBadge;
    @FXML private Label savedAssetInfoLabel;
    @FXML private TextArea outputTextArea;
    @FXML private VBox imagePreviewBox;
    @FXML private Label imagePreviewCaption;
    @FXML private ImageView outputImageView;

    private StudioContext context;
    private final ObservableList<McpToolInfoDto> allTools = FXCollections.observableArrayList();
    private final FilteredList<McpToolInfoDto> filteredTools = new FilteredList<>(allTools, t -> true);
    private final Map<String, FieldBinding> fieldBindings = new LinkedHashMap<>();
    private McpServerConfigDto editingServer;
    private boolean syncingJson;

    private record FieldBinding(String name, String schemaType, boolean required, Control control) {}

    @FXML
    public void initialize() {
        transportCombo.getItems().setAll(McpTransportType.values());
        transportCombo.setValue(McpTransportType.STDIO);
        transportCombo.valueProperty().addListener((obs, oldVal, newVal) -> updateTransportFormFields(newVal));
        updateTransportFormFields(McpTransportType.STDIO);

        serverListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(McpServerConfigDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    String target = item.transportType() == McpTransportType.STDIO
                            ? safe(item.command())
                            : safe(item.endpointUrl());
                    String desc = item.description() != null && !item.description().isBlank()
                            ? " — " + item.description()
                            : "";
                    setText(item.name() + "  [" + item.transportType() + "]\n" + target + desc);
                }
            }
        });
        serverListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> onServerSelected(newVal));

        toolListView.setItems(filteredTools);
        toolListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(McpToolInfoDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String header = item.name();
                    if (item.title() != null && !item.title().isBlank() && !item.title().equals(item.name())) {
                        header += " (" + item.title() + ")";
                    }
                    String desc = item.description() != null && !item.description().isBlank()
                            ? "\n" + truncate(item.description(), 110)
                            : "";
                    setText(header + desc);
                }
            }
        });
        toolListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> onToolSelected(newVal));

        toolFilterField.textProperty().addListener((obs, oldVal, newVal) -> {
            String needle = newVal == null ? "" : newVal.trim().toLowerCase(Locale.ROOT);
            filteredTools.setPredicate(tool -> {
                if (needle.isEmpty()) return true;
                return safe(tool.name()).toLowerCase(Locale.ROOT).contains(needle)
                        || safe(tool.title()).toLowerCase(Locale.ROOT).contains(needle)
                        || safe(tool.description()).toLowerCase(Locale.ROOT).contains(needle);
            });
            toolCountBadge.setText(filteredTools.size() + " / " + allTools.size() + " Tools");
        });

        rawJsonToggle.selectedProperty().addListener((obs, oldVal, rawMode) -> {
            rawJsonPane.setVisible(rawMode);
            rawJsonPane.setManaged(rawMode);
            if (rawMode) {
                syncFormToRawJson();
            }
        });

        saveAssetNameField.disableProperty().bind(saveAsAssetCheck.selectedProperty().not());
        updateServerActionButtons(null, false);
        runToolButton.setDisable(true);
    }

    @Override
    public void bindContext(StudioContext context) {
        this.context = context;
    }

    @Override
    public void onProjectLoaded(ProjectDetail project) {
        // Active project ID is read dynamically from context when saving binary output as an asset.
    }

    @Override
    public void onTabActivated() {
        onRefreshServers();
    }

    private void updateTransportFormFields(McpTransportType type) {
        boolean isStdio = type == null || type == McpTransportType.STDIO;
        commandLabel.setDisable(!isStdio);
        commandField.setDisable(!isStdio);
        argsLabel.setDisable(!isStdio);
        argsField.setDisable(!isStdio);

        endpointLabel.setDisable(isStdio);
        endpointUrlField.setDisable(isStdio);
        bearerLabel.setDisable(isStdio);
        bearerTokenField.setDisable(isStdio);
        if (keyValueLabel != null) {
            keyValueLabel.setText(isStdio
                    ? "Environment Variables (KEY=VALUE per line)"
                    : "HTTP Headers (Header=Value per line)");
        }
    }

    private void updateServerActionButtons(McpServerConfigDto selected, boolean connected) {
        boolean hasServer = selected != null;
        connectButton.setDisable(!hasServer);
        disconnectButton.setDisable(!hasServer || !connected);
        refreshToolsButton.setDisable(!hasServer);
        deleteServerButton.setDisable(!hasServer);
    }

    @FXML
    private void onRefreshServers() {
        if (context == null) return;
        UUID previouslySelected = serverListView.getSelectionModel().getSelectedItem() != null
                ? serverListView.getSelectionModel().getSelectedItem().id()
                : null;
        context.runAsync("Loading configured MCP servers...",
                () -> context.client().listMcpServers(),
                servers -> {
                    serverListView.getItems().setAll(servers);
                    serverCountBadge.setText(servers.size() + (servers.size() == 1 ? " Server" : " Servers"));
                    if (previouslySelected != null) {
                        servers.stream()
                                .filter(s -> s.id().equals(previouslySelected))
                                .findFirst()
                                .ifPresent(s -> serverListView.getSelectionModel().select(s));
                    } else if (!servers.isEmpty()) {
                        serverListView.getSelectionModel().selectFirst();
                    } else {
                        onServerSelected(null);
                    }
                    context.setStatus("Loaded " + servers.size() + " MCP server(s)");
                });
    }

    private void onServerSelected(McpServerConfigDto server) {
        editingServer = server;
        allTools.clear();
        toolCountBadge.setText("0 Tools");
        onToolSelected(null);

        if (server == null) {
            setStatusBadge("DISCONNECTED", false, false);
            serverStatusDetailLabel.setText("Select an MCP server to inspect status or connect.");
            updateServerActionButtons(null, false);
            return;
        }

        populateServerForm(server);
        updateServerActionButtons(server, false);
        refreshServerStatus(server.id(), true);
    }

    private void populateServerForm(McpServerConfigDto server) {
        serverNameField.setText(safe(server.name()));
        transportCombo.setValue(server.transportType() != null ? server.transportType() : McpTransportType.STDIO);
        commandField.setText(safe(server.command()));
        argsField.setText(server.args() != null ? String.join(" ", server.args()) : "");
        endpointUrlField.setText(safe(server.endpointUrl()));
        bearerTokenField.clear();
        bearerTokenField.setPromptText(server.bearerTokenConfigured()
                ? "Token configured (enter new to replace)"
                : "Optional write-only token");
        descriptionField.setText(safe(server.description()));
        Map<String, String> kv = server.transportType() == McpTransportType.STDIO ? server.env() : server.headers();
        keyValueArea.setText(formatKeyValues(kv));
        autoConnectCheck.setSelected(server.autoConnect());
    }

    private void refreshServerStatus(UUID serverId, boolean loadToolsIfConnected) {
        if (context == null || serverId == null) return;
        context.runAsync("Checking MCP server status...",
                () -> context.client().getMcpServerStatus(serverId),
                status -> {
                    applyConnectionStatus(status);
                    if (loadToolsIfConnected && status.connected()) {
                        loadToolsForServer(serverId);
                    }
                });
    }

    private void applyConnectionStatus(McpConnectionStatusDto status) {
        McpServerConfigDto selected = serverListView.getSelectionModel().getSelectedItem();
        if (selected == null || !selected.id().equals(status.serverId())) {
            return;
        }
        boolean hasError = status.lastError() != null && !status.lastError().isBlank();
        if (status.connected()) {
            setStatusBadge("CONNECTED • " + status.toolCount() + " tools", true, false);
            StringBuilder detail = new StringBuilder();
            if (status.serverInfoName() != null && !status.serverInfoName().isBlank()) {
                detail.append(status.serverInfoName());
                if (status.serverInfoVersion() != null && !status.serverInfoVersion().isBlank()) {
                    detail.append(" v").append(status.serverInfoVersion());
                }
            } else {
                detail.append(status.name());
            }
            if (status.serverInstructions() != null && !status.serverInstructions().isBlank()) {
                detail.append(" — ").append(truncate(status.serverInstructions(), 160));
            }
            serverStatusDetailLabel.setText(detail.toString());
        } else if (hasError) {
            setStatusBadge("ERROR", false, true);
            serverStatusDetailLabel.setText("Last error: " + status.lastError());
        } else {
            setStatusBadge("DISCONNECTED", false, false);
            serverStatusDetailLabel.setText("Not connected. Click Connect to initialize MCP session and discover tools.");
        }
        updateServerActionButtons(selected, status.connected());
    }

    private void setStatusBadge(String text, boolean ok, boolean error) {
        connectionStatusBadge.setText(text);
        if (ok) {
            connectionStatusBadge.setStyle("-fx-background-color: #DCFCE7; -fx-text-fill: #166534;");
        } else if (error) {
            connectionStatusBadge.setStyle("-fx-background-color: #FEE2E2; -fx-text-fill: #991B1B;");
        } else {
            connectionStatusBadge.setStyle("");
        }
    }

    @FXML
    private void onConnectServer() {
        McpServerConfigDto selected = serverListView.getSelectionModel().getSelectedItem();
        if (context == null || selected == null) return;
        context.runAsync("Connecting to MCP server '" + selected.name() + "'...",
                () -> context.client().connectMcpServer(selected.id()),
                status -> {
                    applyConnectionStatus(status);
                    if (status.connected()) {
                        loadToolsForServer(selected.id());
                        context.setStatus("Connected to MCP server '" + selected.name() + "'");
                    } else if (status.lastError() != null) {
                        context.setStatus("MCP connect failed: " + status.lastError());
                    }
                });
    }

    @FXML
    private void onDisconnectServer() {
        McpServerConfigDto selected = serverListView.getSelectionModel().getSelectedItem();
        if (context == null || selected == null) return;
        context.runAsync("Disconnecting from MCP server '" + selected.name() + "'...",
                () -> context.client().disconnectMcpServer(selected.id()),
                status -> {
                    applyConnectionStatus(status);
                    allTools.clear();
                    toolCountBadge.setText("0 Tools");
                    onToolSelected(null);
                    context.setStatus("Disconnected from '" + selected.name() + "'");
                });
    }

    @FXML
    private void onRefreshTools() {
        McpServerConfigDto selected = serverListView.getSelectionModel().getSelectedItem();
        if (context == null || selected == null) return;
        loadToolsForServer(selected.id());
    }

    private void loadToolsForServer(UUID serverId) {
        if (context == null || serverId == null) return;
        context.runAsync("Discovering MCP tools...",
                () -> context.client().listMcpServerTools(serverId),
                tools -> {
                    allTools.setAll(tools);
                    toolCountBadge.setText(filteredTools.size() + " Tools");
                    if (!filteredTools.isEmpty()) {
                        toolListView.getSelectionModel().selectFirst();
                    } else {
                        onToolSelected(null);
                    }
                    context.setStatus("Discovered " + tools.size() + " tool(s)");
                });
    }

    @FXML
    private void onDeleteServer() {
        McpServerConfigDto selected = serverListView.getSelectionModel().getSelectedItem();
        if (context == null || selected == null) return;
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Delete MCP Server");
        confirm.setHeaderText("Delete '" + selected.name() + "'?");
        confirm.setContentText("This disconnects and removes the MCP server configuration.");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        context.runAsync("Deleting MCP server '" + selected.name() + "'...",
                () -> {
                    context.client().deleteMcpServer(selected.id());
                    return null;
                },
                ignored -> {
                    onClearServerForm();
                    onRefreshServers();
                    context.setStatus("Deleted MCP server '" + selected.name() + "'");
                });
    }

    @FXML
    private void onClearServerForm() {
        editingServer = null;
        serverNameField.clear();
        transportCombo.setValue(McpTransportType.STDIO);
        commandField.clear();
        argsField.clear();
        endpointUrlField.clear();
        bearerTokenField.clear();
        bearerTokenField.setPromptText("Optional write-only token");
        descriptionField.clear();
        keyValueArea.clear();
        autoConnectCheck.setSelected(false);
    }

    @FXML
    private void onPresetKhayalia() {
        editingServer = null;
        serverListView.getSelectionModel().clearSelection();
        serverNameField.setText("Khayalia Built-in MCP");
        transportCombo.setValue(McpTransportType.STDIO);
        commandField.setText("java");
        argsField.setText("-jar, khayalia-mcp/target/khayalia-mcp-0.1.0-SNAPSHOT.jar");
        endpointUrlField.clear();
        bearerTokenField.clear();
        descriptionField.setText("Khayalia Studio's own MCP server via stdio");
        String serverUrl = context != null ? context.serverUrl() : "http://127.0.0.1:8780";
        keyValueArea.setText("KHAYALIA_SERVER_URL=" + serverUrl);
        autoConnectCheck.setSelected(true);
    }

    @FXML
    private void onSaveServer() {
        if (context == null) return;
        String name = trimToEmpty(serverNameField.getText());
        if (name.isEmpty()) {
            showWarn("Validation", "MCP server name is required.");
            return;
        }
        McpTransportType transport = transportCombo.getValue() != null
                ? transportCombo.getValue()
                : McpTransportType.STDIO;
        String command = trimToNull(commandField.getText());
        String endpoint = trimToNull(endpointUrlField.getText());
        if (transport == McpTransportType.STDIO && command == null) {
            showWarn("Validation", "Command is required for STDIO MCP servers.");
            return;
        }
        if (transport != McpTransportType.STDIO && endpoint == null) {
            showWarn("Validation", "Endpoint URL is required for HTTP/SSE MCP servers.");
            return;
        }

        List<String> args = parseArgs(argsField.getText());
        String bearer = trimToNull(bearerTokenField.getText());
        Map<String, String> parsedKv = parseKeyValues(keyValueArea.getText());
        Map<String, String> env = transport == McpTransportType.STDIO ? parsedKv : Map.of();
        Map<String, String> headers = transport != McpTransportType.STDIO ? parsedKv : Map.of();

        SaveMcpServerRequest req = new SaveMcpServerRequest(
                name,
                transport,
                endpoint,
                command,
                args,
                env,
                headers,
                bearer,
                autoConnectCheck.isSelected(),
                trimToNull(descriptionField.getText())
        );

        context.runAsync("Saving MCP server '" + name + "'...",
                () -> context.client().saveMcpServer(req),
                saved -> {
                    bearerTokenField.clear();
                    onRefreshServers();
                    context.setStatus("Saved MCP server '" + saved.name() + "'");
                });
    }

    private void onToolSelected(McpToolInfoDto tool) {
        fieldBindings.clear();
        dynamicFormContainer.getChildren().clear();

        if (tool == null) {
            selectedToolNameLabel.setText("No tool selected");
            selectedToolDescLabel.setText("Connect an MCP server and choose a discovered tool to auto-generate its input form.");
            schemaPreviewArea.clear();
            rawJsonArea.setText("{}");
            runToolButton.setDisable(true);
            return;
        }

        String header = tool.name();
        if (tool.title() != null && !tool.title().isBlank() && !tool.title().equals(tool.name())) {
            header += " — " + tool.title();
        }
        selectedToolNameLabel.setText(header);
        selectedToolDescLabel.setText(tool.description() != null && !tool.description().isBlank()
                ? tool.description()
                : "No description provided by server.");
        runToolButton.setDisable(false);

        Map<String, Object> schema = tool.inputSchema() != null ? tool.inputSchema() : Map.of();
        try {
            schemaPreviewArea.setText(JSON.writeValueAsString(schema));
        } catch (Exception e) {
            schemaPreviewArea.setText(schema.toString());
        }

        buildDynamicForm(schema);
        syncFormToRawJson();
    }

    @SuppressWarnings("unchecked")
    private void buildDynamicForm(Map<String, Object> schema) {
        Object propsObj = schema.get("properties");
        Set<String> requiredSet = new LinkedHashSet<>();
        Object reqObj = schema.get("required");
        if (reqObj instanceof List<?> reqList) {
            for (Object item : reqList) {
                if (item != null) requiredSet.add(item.toString());
            }
        }

        if (!(propsObj instanceof Map<?, ?> rawProps) || rawProps.isEmpty()) {
            Label empty = new Label("This tool takes no structured properties. Click 'Run Tool Directly' or use Raw JSON Arguments.");
            empty.setWrapText(true);
            empty.setStyle("-fx-text-fill: #64748B; -fx-font-style: italic;");
            dynamicFormContainer.getChildren().add(empty);
            return;
        }

        for (Map.Entry<?, ?> entry : rawProps.entrySet()) {
            String propName = String.valueOf(entry.getKey());
            Map<String, Object> propSchema = entry.getValue() instanceof Map<?, ?> m
                    ? (Map<String, Object>) m
                    : Map.of();
            String type = resolveSchemaType(propSchema);
            boolean required = requiredSet.contains(propName);
            String desc = propSchema.get("description") != null ? String.valueOf(propSchema.get("description")) : "";
            Object defaultVal = propSchema.get("default");
            Object enumObj = propSchema.get("enum");

            VBox fieldBox = new VBox(3);
            String labelText = propName + (required ? " *" : "") + "  (" + type + ")";
            Label lbl = new Label(labelText);
            lbl.setStyle(required
                    ? "-fx-font-weight: bold; -fx-text-fill: #07152F;"
                    : "-fx-font-weight: normal; -fx-text-fill: #1E293B;");

            Control control;
            if (enumObj instanceof List<?> enumList && !enumList.isEmpty()) {
                ComboBox<String> combo = new ComboBox<>();
                if (!required) {
                    combo.getItems().add("");
                }
                for (Object item : enumList) {
                    if (item != null) combo.getItems().add(String.valueOf(item));
                }
                if (defaultVal != null && combo.getItems().contains(String.valueOf(defaultVal))) {
                    combo.setValue(String.valueOf(defaultVal));
                } else if (required && !combo.getItems().isEmpty()) {
                    combo.setValue(combo.getItems().get(0));
                }
                combo.setMaxWidth(Double.MAX_VALUE);
                combo.valueProperty().addListener((o, ov, nv) -> syncFormToRawJsonIfLive());
                control = combo;
                fieldBox.getChildren().add(lbl);
                if (!desc.isBlank()) {
                    fieldBox.getChildren().add(helperLabel(desc));
                }
                fieldBox.getChildren().add(combo);
            } else switch (type) {
                case "boolean" -> {
                    CheckBox cb = new CheckBox(desc.isBlank() ? propName : desc);
                    if (defaultVal instanceof Boolean b) {
                        cb.setSelected(b);
                    }
                    cb.selectedProperty().addListener((o, ov, nv) -> syncFormToRawJsonIfLive());
                    control = cb;
                    fieldBox.getChildren().addAll(lbl, cb);
                }
                case "object", "array" -> {
                    TextArea ta = new TextArea();
                    ta.setPrefRowCount(3);
                    ta.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 12px;");
                    ta.setPromptText(type.equals("array") ? "[\"item1\", \"item2\"]" : "{\"key\": \"value\"}");
                    if (defaultVal != null) {
                        try {
                            ta.setText(JSON.writeValueAsString(defaultVal));
                        } catch (Exception ignored) {
                            ta.setText(String.valueOf(defaultVal));
                        }
                    }
                    ta.textProperty().addListener((o, ov, nv) -> syncFormToRawJsonIfLive());
                    control = ta;
                    fieldBox.getChildren().add(lbl);
                    if (!desc.isBlank()) {
                        fieldBox.getChildren().add(helperLabel(desc));
                    }
                    fieldBox.getChildren().add(ta);
                }
                default -> {
                    TextField tf = new TextField();
                    String prompt = switch (type) {
                        case "integer" -> "Integer value";
                        case "number" -> "Numeric value";
                        default -> "String value";
                    };
                    if (enumObj instanceof List<?> enumList && !enumList.isEmpty()) {
                        prompt = "Allowed: " + enumList;
                    }
                    tf.setPromptText(prompt);
                    if (defaultVal != null) {
                        tf.setText(String.valueOf(defaultVal));
                    }
                    tf.textProperty().addListener((o, ov, nv) -> syncFormToRawJsonIfLive());
                    control = tf;
                    fieldBox.getChildren().add(lbl);
                    if (!desc.isBlank()) {
                        fieldBox.getChildren().add(helperLabel(desc));
                    }
                    fieldBox.getChildren().add(tf);
                }
            }

            if (!desc.isBlank()) {
                control.setTooltip(new Tooltip(desc));
            }
            fieldBindings.put(propName, new FieldBinding(propName, type, required, control));
            dynamicFormContainer.getChildren().add(fieldBox);
        }
    }

    private Label helperLabel(String text) {
        Label helper = new Label(text);
        helper.setWrapText(true);
        helper.setStyle("-fx-text-fill: #64748B; -fx-font-size: 11px;");
        return helper;
    }

    private String resolveSchemaType(Map<String, Object> propSchema) {
        Object t = propSchema.get("type");
        if (t instanceof String s && !s.isBlank()) {
            return s.toLowerCase(Locale.ROOT);
        }
        if (t instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !"null".equalsIgnoreCase(item.toString())) {
                    return item.toString().toLowerCase(Locale.ROOT);
                }
            }
        }
        return "string";
    }

    private void syncFormToRawJsonIfLive() {
        if (!syncingJson && !rawJsonToggle.isSelected()) {
            syncFormToRawJson();
        }
    }

    @FXML
    private void onSyncFormToJson() {
        syncFormToRawJson();
    }

    private void syncFormToRawJson() {
        syncingJson = true;
        try {
            Map<String, Object> map = collectArgumentsFromForm(false);
            rawJsonArea.setText(JSON.writeValueAsString(map));
        } catch (Exception e) {
            // Keep existing raw JSON if an intermediate edit is incomplete.
        } finally {
            syncingJson = false;
        }
    }

    @FXML
    private void onSyncJsonToForm() {
        String text = trimToEmpty(rawJsonArea.getText());
        if (text.isEmpty()) text = "{}";
        try {
            Map<String, Object> map = JSON.readValue(text, new TypeReference<>() {});
            applyMapToForm(map);
        } catch (Exception e) {
            showWarn("Invalid JSON", "Could not parse Raw JSON Arguments: " + e.getMessage());
        }
    }

    private void applyMapToForm(Map<String, Object> map) {
        syncingJson = true;
        try {
            for (FieldBinding binding : fieldBindings.values()) {
                Object val = map.get(binding.name());
                if (binding.control() instanceof CheckBox cb) {
                    cb.setSelected(Boolean.TRUE.equals(val));
                } else if (binding.control() instanceof ComboBox<?> rawCombo) {
                    @SuppressWarnings("unchecked")
                    ComboBox<String> combo = (ComboBox<String>) rawCombo;
                    combo.setValue(val == null ? "" : String.valueOf(val));
                } else if (binding.control() instanceof TextArea ta) {
                    if (val == null) {
                        ta.clear();
                    } else if (val instanceof String s) {
                        ta.setText(s);
                    } else {
                        try {
                            ta.setText(JSON.writeValueAsString(val));
                        } catch (Exception ignored) {
                            ta.setText(String.valueOf(val));
                        }
                    }
                } else if (binding.control() instanceof TextField tf) {
                    tf.setText(val == null ? "" : String.valueOf(val));
                }
            }
        } finally {
            syncingJson = false;
        }
    }

    private Map<String, Object> collectArgumentsFromForm(boolean strict) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        for (FieldBinding binding : fieldBindings.values()) {
            if (binding.control() instanceof CheckBox cb) {
                args.put(binding.name(), cb.isSelected());
            } else if (binding.control() instanceof ComboBox<?> rawCombo) {
                Object selected = rawCombo.getValue();
                String text = selected == null ? "" : String.valueOf(selected).trim();
                if (text.isEmpty()) {
                    if (strict && binding.required()) {
                        throw new IllegalArgumentException("Required field '" + binding.name() + "' is empty.");
                    }
                    continue;
                }
                args.put(binding.name(), text);
            } else if (binding.control() instanceof TextArea ta) {
                String text = trimToEmpty(ta.getText());
                if (text.isEmpty()) {
                    if (strict && binding.required()) {
                        throw new IllegalArgumentException("Required field '" + binding.name() + "' is empty.");
                    }
                    continue;
                }
                args.put(binding.name(), JSON.readValue(text, Object.class));
            } else if (binding.control() instanceof TextField tf) {
                String text = trimToEmpty(tf.getText());
                if (text.isEmpty()) {
                    if (strict && binding.required()) {
                        throw new IllegalArgumentException("Required field '" + binding.name() + "' is empty.");
                    }
                    continue;
                }
                switch (binding.schemaType()) {
                    case "integer" -> args.put(binding.name(), Long.parseLong(text));
                    case "number" -> args.put(binding.name(), Double.parseDouble(text));
                    default -> args.put(binding.name(), text);
                }
            }
        }
        return args;
    }

    @FXML
    private void onRunTool() {
        McpServerConfigDto server = serverListView.getSelectionModel().getSelectedItem();
        McpToolInfoDto tool = toolListView.getSelectionModel().getSelectedItem();
        if (context == null || server == null || tool == null) return;

        Map<String, Object> arguments;
        try {
            if (rawJsonToggle.isSelected()) {
                String raw = trimToEmpty(rawJsonArea.getText());
                arguments = raw.isEmpty()
                        ? Map.of()
                        : JSON.readValue(raw, new TypeReference<Map<String, Object>>() {});
            } else {
                arguments = collectArgumentsFromForm(true);
                syncFormToRawJson();
            }
        } catch (Exception e) {
            showWarn("Invalid Arguments", e.getMessage());
            return;
        }

        UUID saveProjectId = saveAsAssetCheck.isSelected() ? context.currentProjectId() : null;
        if (saveAsAssetCheck.isSelected() && saveProjectId == null) {
            showWarn("No Active Project", "Open or create a project first to save binary output as an asset.");
            return;
        }
        String assetName = saveAsAssetCheck.isSelected() ? trimToNull(saveAssetNameField.getText()) : null;

        McpToolCallRequest request = new McpToolCallRequest(
                tool.name(),
                arguments,
                saveProjectId,
                assetName
        );

        runToolButton.setDisable(true);
        resultStatusBadge.setText("RUNNING...");
        resultStatusBadge.setStyle("");
        context.runAsync("Running MCP tool '" + tool.name() + "'...",
                () -> context.client().callMcpServerTool(server.id(), request),
                result -> {
                    runToolButton.setDisable(false);
                    renderToolResult(result);
                    if (result.savedAssetId() != null) {
                        context.reloadCurrentProject();
                    }
                    context.setStatus("Tool '" + result.toolName() + "' completed in " + result.elapsedMillis() + " ms");
                },
                err -> {
                    runToolButton.setDisable(false);
                    resultStatusBadge.setText("FAILED");
                    resultStatusBadge.setStyle("-fx-background-color: #FEE2E2; -fx-text-fill: #991B1B;");
                    context.showError(err);
                });
    }

    private void renderToolResult(McpToolCallResultDto result) {
        elapsedBadge.setText(result.elapsedMillis() + " ms");
        if (result.isError()) {
            resultStatusBadge.setText("TOOL ERROR");
            resultStatusBadge.setStyle("-fx-background-color: #FEE2E2; -fx-text-fill: #991B1B;");
        } else {
            resultStatusBadge.setText("SUCCESS");
            resultStatusBadge.setStyle("-fx-background-color: #DCFCE7; -fx-text-fill: #166534;");
        }

        if (result.savedAssetId() != null) {
            savedAssetInfoLabel.setText("Saved binary output to project asset " + result.savedAssetId()
                    + (result.savedAssetVersionId() != null ? " (version " + result.savedAssetVersionId() + ")" : ""));
            savedAssetInfoLabel.setVisible(true);
            savedAssetInfoLabel.setManaged(true);
        } else {
            savedAssetInfoLabel.setVisible(false);
            savedAssetInfoLabel.setManaged(false);
        }

        StringBuilder sb = new StringBuilder();
        Image decodedImage = null;
        String imageMime = null;

        List<McpContentItemDto> items = result.content() != null ? result.content() : List.of();
        for (int i = 0; i < items.size(); i++) {
            McpContentItemDto item = items.get(i);
            String itemType = item.type() != null ? item.type().toLowerCase(Locale.ROOT) : "text";
            if (i > 0) sb.append("\n\n---\n\n");
            switch (itemType) {
                case "text" -> sb.append(prettyIfJson(safe(item.text())));
                case "image" -> {
                    byte[] bytes = decodeBase64(item.base64Data());
                    sb.append("[Image content: ").append(safe(item.mimeType()))
                            .append(", ").append(bytes.length).append(" bytes]");
                    if (decodedImage == null && bytes.length > 0) {
                        decodedImage = new Image(new ByteArrayInputStream(bytes));
                        imageMime = item.mimeType();
                    }
                }
                case "audio" -> {
                    byte[] bytes = decodeBase64(item.base64Data());
                    sb.append("[Audio content: ").append(safe(item.mimeType()))
                            .append(", ").append(bytes.length).append(" bytes]");
                }
                case "resource" -> {
                    sb.append("[Resource: ").append(safe(item.resourceUri())).append("]");
                    if (item.mimeType() != null && !item.mimeType().isBlank()) {
                        sb.append(" (").append(item.mimeType()).append(")");
                    }
                    if (item.text() != null && !item.text().isBlank()) {
                        sb.append("\n").append(prettyIfJson(item.text()));
                    }
                }
                default -> sb.append("[").append(itemType).append("] ").append(safe(item.text()));
            }
        }

        outputTextArea.setText(sb.isEmpty() ? "(Empty response)" : sb.toString());

        if (decodedImage != null && !decodedImage.isError()) {
            outputImageView.setImage(decodedImage);
            imagePreviewCaption.setText("Returned Image" + (imageMime != null ? " (" + imageMime + ")" : ""));
            imagePreviewBox.setVisible(true);
            imagePreviewBox.setManaged(true);
        } else {
            outputImageView.setImage(null);
            imagePreviewBox.setVisible(false);
            imagePreviewBox.setManaged(false);
        }
    }

    private static String prettyIfJson(String text) {
        String trimmed = text.trim();
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            try {
                Object obj = JSON.readValue(trimmed, Object.class);
                return JSON.writeValueAsString(obj);
            } catch (Exception ignored) {
                return text;
            }
        }
        return text;
    }

    private static byte[] decodeBase64(String data) {
        if (data == null || data.isBlank()) return new byte[0];
        String cleaned = data.trim();
        int commaIdx = cleaned.indexOf(',');
        if (cleaned.startsWith("data:") && commaIdx > 0) {
            cleaned = cleaned.substring(commaIdx + 1);
        }
        try {
            return Base64.getMimeDecoder().decode(cleaned);
        } catch (IllegalArgumentException e) {
            return new byte[0];
        }
    }

    private static List<String> parseArgs(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        String trimmed = raw.trim();
        List<String> out = new ArrayList<>();
        if (trimmed.contains(",")) {
            for (String part : trimmed.split(",")) {
                String p = part.trim();
                if (!p.isEmpty()) out.add(p);
            }
            return out;
        }
        Matcher m = TOKEN_PATTERN.matcher(trimmed);
        while (m.find()) {
            if (m.group(1) != null) out.add(m.group(1));
            else if (m.group(2) != null) out.add(m.group(2));
            else if (m.group(3) != null) out.add(m.group(3));
        }
        return out;
    }

    private void showWarn(String header, String content) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        alert.setTitle("MCP Hub");
        alert.setHeaderText(header);
        alert.setContentText(content);
        alert.show();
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
