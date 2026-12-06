package net.talaatharb.khayalia.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.talaatharb.khayalia.connector.ConnectorException;
import net.talaatharb.khayalia.connector.StudioClient;
import net.talaatharb.khayalia.dto.AiDtos.AiAssistRequest;
import net.talaatharb.khayalia.dto.AiDtos.AiAssistResponse;
import net.talaatharb.khayalia.dto.AiDtos.AiProposalDto;
import net.talaatharb.khayalia.dto.AiDtos.AiProposalType;
import net.talaatharb.khayalia.dto.AiDtos.ProposalDecisionRequest;
import net.talaatharb.khayalia.dto.ApiDtos.ApiError;
import net.talaatharb.khayalia.dto.ApiDtos.CapabilitiesResponse;
import net.talaatharb.khayalia.dto.ApiDtos.CreateProjectRequest;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectSettings;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectSummary;
import net.talaatharb.khayalia.dto.McpDtos.McpContentItemDto;
import net.talaatharb.khayalia.dto.McpDtos.McpToolCallRequest;
import net.talaatharb.khayalia.dto.McpDtos.McpToolCallResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.AudioResultDto;
import net.talaatharb.khayalia.dto.MediaDtos.AudioTaskType;
import net.talaatharb.khayalia.dto.MediaDtos.ImageResultDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ApprovalStatus;
import net.talaatharb.khayalia.dto.ProductionDtos.ApproveArtifactRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.SceneDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotDto;
import net.talaatharb.khayalia.dto.ProductionDtos.ShotState;
import net.talaatharb.khayalia.dto.ProductionDtos.TakeDto;
import net.talaatharb.khayalia.dto.ProductionDtos.TechnicalQcCheck;
import net.talaatharb.khayalia.dto.ProductionDtos.TechnicalQcResultDto;
import net.talaatharb.khayalia.dto.ProductionDtos.TimelineDto;
import net.talaatharb.khayalia.dto.ProductionDtos.TransitionShotStateRequest;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleCategory;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleEntryDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StudioMcpToolsTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private static final Set<String> EXPECTED_READ_TOOLS = Set.of(
            "khayalia_capabilities",
            "khayalia_list_projects",
            "khayalia_get_project",
            "khayalia_list_story_bible",
            "khayalia_get_screenplay",
            "khayalia_list_image_models",
            "khayalia_list_audio_models",
            "khayalia_list_mcp_connections",
            "khayalia_list_mcp_tools",
            "khayalia_list_ai_proposals"
    );

    private static final Set<String> EXPECTED_WRITE_TOOLS = Set.of(
            "khayalia_create_project",
            "khayalia_create_sample_project",
            "khayalia_export_project",
            "khayalia_create_story_bible_entry",
            "khayalia_save_screenplay",
            "khayalia_create_scene",
            "khayalia_create_shot",
            "khayalia_update_shot_status",
            "khayalia_create_storyboard_panel",
            "khayalia_generate_image",
            "khayalia_edit_image",
            "khayalia_generate_tts",
            "khayalia_clone_voice",
            "khayalia_generate_music_or_sfx",
            "khayalia_transcribe_audio",
            "khayalia_create_take",
            "khayalia_run_technical_qc",
            "khayalia_decide_take_approval",
            "khayalia_save_timeline",
            "khayalia_export_timeline",
            "khayalia_invoke_mcp_tool",
            "khayalia_ai_chat",
            "khayalia_decide_ai_proposal"
    );

    @Test
    void fullCatalogRegistersAll33ToolsWithValidJsonSchemas() {
        var stub = new StubStudioClient();
        var specs = new StudioMcpTools(stub.client(), MAPPER, McpPolicy.full()).specifications();
        var byName = indexByName(specs);

        assertThat(byName).hasSize(33);
        assertThat(byName.keySet()).containsAll(EXPECTED_READ_TOOLS);
        assertThat(byName.keySet()).containsAll(EXPECTED_WRITE_TOOLS);

        for (SyncToolSpecification spec : specs) {
            McpSchema.Tool tool = spec.tool();
            assertThat(tool.name()).startsWith("khayalia_");
            assertThat(tool.description()).isNotBlank();
            assertThat(tool.inputSchema()).isNotNull();
            assertThat(tool.inputSchema().type()).isEqualTo("object");
            assertThat(tool.inputSchema().additionalProperties()).isEqualTo(Boolean.FALSE);
            assertThat(tool.annotations()).isNotNull();
            boolean expectedReadOnly = EXPECTED_READ_TOOLS.contains(tool.name());
            assertThat(tool.annotations().readOnlyHint())
                    .as("readOnlyHint for %s", tool.name())
                    .isEqualTo(expectedReadOnly);
        }
    }

    @Test
    void readOnlyPolicyBlocksMutatingToolsAndAllowsReadTools() {
        var stub = new StubStudioClient();
        var specs = new StudioMcpTools(stub.client(), MAPPER, McpPolicy.readOnly()).specifications();
        var byName = indexByName(specs);

        assertThat(byName.keySet()).containsExactlyInAnyOrderElementsOf(EXPECTED_READ_TOOLS);
        for (String writeTool : EXPECTED_WRITE_TOOLS) {
            assertThat(byName).doesNotContainKey(writeTool);
        }
        assertThat(stub.calls()).isEmpty();
    }

    @Test
    void policySupportsEnvVarsAllowAndDenyLists() {
        Map<String, String> env = Map.of(
                McpPolicy.ENV_READ_ONLY, "false",
                McpPolicy.ENV_ALLOW, "khayalia_capabilities, khayalia_list_*, khayalia_create_project",
                McpPolicy.ENV_DENY, "khayalia_list_mcp_tools"
        );
        McpPolicy policy = McpPolicy.fromEnvironment(env::get);
        var specs = new StudioMcpTools(new StubStudioClient().client(), MAPPER, policy).specifications();
        var names = indexByName(specs).keySet();

        assertThat(names).contains("khayalia_capabilities", "khayalia_list_projects", "khayalia_create_project");
        assertThat(names).doesNotContain("khayalia_list_mcp_tools", "khayalia_export_project", "khayalia_ai_chat");
    }

    @Test
    void toolExecutionDelegatesToStudioClientAndReturnsStructuredJson() throws Exception {
        UUID projectId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID sceneId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID shotId = UUID.fromString("33333333-3333-3333-3333-333333333333");
        UUID takeId = UUID.fromString("44444444-4444-4444-4444-444444444444");
        UUID serverId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        UUID proposalId = UUID.fromString("66666666-6666-6666-6666-666666666666");
        Instant now = Instant.parse("2026-12-06T12:00:00Z");

        var stub = new StubStudioClient()
                .on("capabilities", a -> new CapabilitiesResponse(
                        "Khayalia Studio", "1.0", "LOCAL", true, false, List.of(), "stdio"))
                .on("createProject", a -> new ProjectDetail(
                        projectId, "Desert Mirage", "Sci-fi short", 1, ProjectSettings.defaults(),
                        false, now, now, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), null))
                .on("createStoryBibleEntry", a -> new StoryBibleEntryDto(
                        UUID.randomUUID(), projectId, StoryBibleCategory.CHARACTER, "Nadia",
                        "Lead navigator", "Details", List.of("protagonist"), Map.of("age", "32"), null, 1, now))
                .on("createScene", a -> new SceneDto(
                        sceneId, projectId, 1, "EXT. DUNES - DAWN", "Dunes", "DAWN", "Opening",
                        List.of("Nadia"), List.of("Compass"), now))
                .on("transitionShotState", a -> new ShotDto(
                        shotId, projectId, sceneId, "SH010", 0, "Wide desert shot", ShotState.APPROVED,
                        null, List.of(), takeId, now))
                .on("generateImage", a -> new ImageResultDto(
                        "local-sdxl", "sdxl-turbo", "image/png", 1024, 1024, 42L, 1200L, "iVBORw==",
                        null, null, null, "ok"))
                .on("synthesizeSpeech", a -> new AudioResultDto(
                        "local-kokoro", "kokoro-82m", AudioTaskType.TTS, "audio/wav", 24000, 2.5, 400L, "UklGRg==",
                        null, null, null, "ok"))
                .on("runTechnicalQc", a -> new TechnicalQcResultDto(
                        takeId, true, List.of(new TechnicalQcCheck("resolution", true, "1920x1080")), now))
                .on("approveTake", a -> new TakeDto(
                        takeId, projectId, shotId, 1, "IMAGE_GEN", "Take 1", null, 3.0,
                        ApprovalStatus.APPROVED, null, List.of(), now))
                .on("saveTimeline", a -> new TimelineDto(projectId, 2, 4.5, List.of(), now))
                .on("callMcpServerTool", a -> new McpToolCallResultDto(
                        serverId, "render_frame", false, 350L,
                        List.of(new McpContentItemDto("text", "rendered", null, null, null)), null, null))
                .on("aiAssist", a -> new AiAssistResponse(
                        "ollama", "qwen2.5", "Suggested opening shot", List.of(), now))
                .on("decideProposal", a -> new AiProposalDto(
                        proposalId, projectId, AiProposalType.SHOT_BREAKDOWN, "Add establishing shot",
                        "Summary", "Rationale", Map.of(), "ACCEPTED", "ollama", "qwen2.5", now, now));

        var tools = indexByName(new StudioMcpTools(stub.client(), MAPPER, McpPolicy.full()).specifications());

        JsonNode caps = callAndParse(tools, "khayalia_capabilities", Map.of(), false);
        assertThat(caps.path("data").path("applicationName").asText()).isEqualTo("Khayalia Studio");

        JsonNode created = callAndParse(tools, "khayalia_create_project", Map.of(
                "title", "Desert Mirage", "description", "Sci-fi short", "targetMedium", "ANIMATION"), false);
        assertThat(created.path("data").path("id").asText()).isEqualTo(projectId.toString());
        assertThat(stub.lastArgs("createProject")).containsExactly(
                new CreateProjectRequest("Desert Mirage", "Sci-fi short",
                        new ProjectSettings("1080p", "16:9", 24.0, 1920, 1080, "en", "ANIMATION")));

        JsonNode entry = callAndParse(tools, "khayalia_create_story_bible_entry", Map.of(
                "projectId", projectId.toString(),
                "category", "CHARACTER",
                "name", "Nadia",
                "summary", "Lead navigator",
                "tags", List.of("protagonist"),
                "attributes", Map.of("age", "32")), false);
        assertThat(entry.path("data").path("name").asText()).isEqualTo("Nadia");

        callAndParse(tools, "khayalia_create_scene", Map.of(
                "projectId", projectId.toString(), "heading", "EXT. DUNES - DAWN"), false);

        JsonNode shot = callAndParse(tools, "khayalia_update_shot_status", Map.of(
                "projectId", projectId.toString(),
                "shotId", shotId.toString(),
                "targetState", "APPROVED",
                "rationale", "Director approved"), false);
        assertThat(shot.path("data").path("state").asText()).isEqualTo("APPROVED");
        assertThat(stub.lastArgs("transitionShotState")).containsExactly(
                projectId, shotId, new TransitionShotStateRequest(ShotState.APPROVED, "Director approved"));

        JsonNode image = callAndParse(tools, "khayalia_generate_image", Map.of("prompt", "Golden dunes"), false);
        assertThat(image.path("data").path("modelId").asText()).isEqualTo("sdxl-turbo");

        JsonNode tts = callAndParse(tools, "khayalia_generate_tts", Map.of("text", "Begin descent."), false);
        assertThat(tts.path("data").path("taskType").asText()).isEqualTo("TTS");

        JsonNode qc = callAndParse(tools, "khayalia_run_technical_qc", Map.of(
                "projectId", projectId.toString(), "takeId", takeId.toString()), false);
        assertThat(qc.path("data").path("passed").asBoolean()).isTrue();
        assertThat(stub.lastArgs("runTechnicalQc")).containsExactly(projectId, takeId);

        callAndParse(tools, "khayalia_decide_take_approval", Map.of(
                "projectId", projectId.toString(),
                "takeId", takeId.toString(),
                "status", "APPROVED",
                "comment", "Ship it"), false);
        assertThat(stub.lastArgs("approveTake")).containsExactly(
                projectId, takeId, new ApproveArtifactRequest(ApprovalStatus.APPROVED, "Ship it"));

        JsonNode timeline = callAndParse(tools, "khayalia_save_timeline", Map.of(
                "projectId", projectId.toString(),
                "clips", List.of(Map.of(
                        "trackName", "V1",
                        "trackType", "VIDEO",
                        "orderIndex", 0,
                        "label", "Intro",
                        "startSeconds", 0.0,
                        "durationSeconds", 4.5))), false);
        assertThat(timeline.path("data").path("totalDurationSeconds").asDouble()).isEqualTo(4.5);

        JsonNode mcpCall = callAndParse(tools, "khayalia_invoke_mcp_tool", Map.of(
                "serverId", serverId.toString(),
                "toolName", "render_frame",
                "arguments", Map.of("frame", 12)), false);
        assertThat(mcpCall.path("data").path("isError").asBoolean()).isFalse();
        assertThat(stub.lastArgs("callMcpServerTool")).containsExactly(
                serverId, new McpToolCallRequest("render_frame", Map.of("frame", 12), null, null));

        JsonNode aiChat = callAndParse(tools, "khayalia_ai_chat", Map.of(
                "projectId", projectId.toString(), "prompt", "Break down scene 1"), false);
        assertThat(aiChat.path("data").path("reply").asText()).isEqualTo("Suggested opening shot");
        assertThat(stub.lastArgs("aiAssist")).containsExactly(
                new AiAssistRequest(projectId, null, null, "Break down scene 1", "PROJECT", true));

        JsonNode decided = callAndParse(tools, "khayalia_decide_ai_proposal", Map.of(
                "projectId", projectId.toString(),
                "proposalId", proposalId.toString(),
                "accept", true,
                "comment", "Looks good"), false);
        assertThat(decided.path("data").path("status").asText()).isEqualTo("ACCEPTED");
        assertThat(stub.lastArgs("decideProposal")).containsExactly(
                projectId, proposalId, new ProposalDecisionRequest(true, "Looks good"));
    }

    @Test
    void returnsStructuredErrorsForConnectorAndValidationFailures() throws Exception {
        UUID missingId = UUID.fromString("99999999-9999-9999-9999-999999999999");
        var stub = new StubStudioClient()
                .on("getProject", a -> {
                    throw new ConnectorException(404, new ApiError(
                            "PROJECT_NOT_FOUND", "Project does not exist", Map.of("id", missingId.toString())));
                });

        var tools = indexByName(new StudioMcpTools(stub.client(), MAPPER, McpPolicy.full()).specifications());

        JsonNode notFound = callAndParse(tools, "khayalia_get_project", Map.of("projectId", missingId.toString()), true);
        assertThat(notFound.path("code").asText()).isEqualTo("PROJECT_NOT_FOUND");
        assertThat(notFound.path("message").asText()).isEqualTo("Project does not exist");
        assertThat(stub.calls()).hasSize(1);

        JsonNode missingArg = callAndParse(tools, "khayalia_get_project", Map.of(), true);
        assertThat(missingArg.path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(missingArg.path("message").asText()).contains("projectId");

        JsonNode badUuid = callAndParse(tools, "khayalia_get_project", Map.of("projectId", "not-a-uuid"), true);
        assertThat(badUuid.path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        JsonNode unknownArg = callAndParse(tools, "khayalia_capabilities", Map.of("unexpected", true), true);
        assertThat(unknownArg.path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(unknownArg.path("message").asText()).contains("unexpected");

        // Validation failures must never hit StudioClient
        assertThat(stub.calls()).hasSize(1);
    }

    @Test
    void stdioTransportRoundTripListsAndCallsTools() throws Exception {
        UUID projectId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        Instant now = Instant.parse("2026-12-06T12:00:00Z");
        var stub = new StubStudioClient().on("listProjects", a -> List.of(new ProjectSummary(
                projectId, "Studio Demo", "Demo", 3, ProjectSettings.defaults(), 2, 5, 4, false, now, now)));

        try (var serverInput = new PipedInputStream(65536);
             var clientWrite = new PipedOutputStream(serverInput);
             var clientInput = new PipedInputStream(65536);
             var serverOutput = new PipedOutputStream(clientInput);
             var reader = new BufferedReader(new InputStreamReader(clientInput, StandardCharsets.UTF_8));
             var reads = Executors.newSingleThreadExecutor()) {
            var transport = new StdioServerTransportProvider(
                    new JacksonMcpJsonMapper(MAPPER), serverInput, serverOutput);
            var server = McpServer.sync(transport)
                    .serverInfo("khayalia-test", "0.1.0")
                    .tools(new StudioMcpTools(stub.client(), MAPPER, McpPolicy.readOnly()).specifications())
                    .build();
            try {
                send(clientWrite, """
                        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"test-client","version":"1.0"}}}
                        """);
                JsonNode init = MAPPER.readTree(reads.submit(reader::readLine).get(10, TimeUnit.SECONDS));
                assertThat(init.path("result").path("serverInfo").path("name").asText()).isEqualTo("khayalia-test");

                send(clientWrite, """
                        {"jsonrpc":"2.0","method":"notifications/initialized"}
                        {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                        """);
                JsonNode listed = MAPPER.readTree(reads.submit(reader::readLine).get(10, TimeUnit.SECONDS));
                assertThat(listed.path("result").path("tools")).hasSize(EXPECTED_READ_TOOLS.size());

                send(clientWrite, """
                        {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"khayalia_list_projects","arguments":{}}}
                        """);
                JsonNode called = MAPPER.readTree(reads.submit(reader::readLine).get(10, TimeUnit.SECONDS));
                assertThat(called.path("result").path("isError").asBoolean()).isFalse();
                JsonNode payload = MAPPER.readTree(
                        called.path("result").path("content").get(0).path("text").asText());
                assertThat(payload.path("data").get(0).path("title").asText()).isEqualTo("Studio Demo");
            } finally {
                server.closeGracefully();
            }
        }
    }

    @Test
    void tokenResolutionFallsBackToLocalTokenFileOnlyForLoopback(@TempDir Path tempDir) throws Exception {
        Path tokenFile = tempDir.resolve("local-api-token");
        Files.writeString(tokenFile, "  local-secret-token-value-1234567890  \n", StandardCharsets.UTF_8);

        assertThat(McpApplication.resolveServerUrl(k -> null)).isEqualTo("http://127.0.0.1:8780");
        assertThat(McpApplication.resolveServerUrl(k -> "https://studio.example.com"))
                .isEqualTo("https://studio.example.com");

        assertThat(McpApplication.resolveApiToken("http://127.0.0.1:8780", k -> null, tokenFile))
                .isEqualTo("local-secret-token-value-1234567890");
        assertThat(McpApplication.resolveApiToken("https://studio.example.com", k -> null, tokenFile))
                .isEmpty();
        assertThat(McpApplication.resolveApiToken("http://127.0.0.1:8780", k -> "explicit-env-token", tokenFile))
                .isEqualTo("explicit-env-token");
    }

    private static Map<String, SyncToolSpecification> indexByName(List<SyncToolSpecification> specs) {
        var map = new LinkedHashMap<String, SyncToolSpecification>();
        for (SyncToolSpecification spec : specs) {
            map.put(spec.tool().name(), spec);
        }
        return map;
    }

    private static JsonNode callAndParse(Map<String, SyncToolSpecification> tools, String name,
                                         Map<String, Object> arguments, boolean expectedError) throws Exception {
        SyncToolSpecification spec = tools.get(name);
        assertThat(spec).as("Tool %s must be registered", name).isNotNull();
        McpSchema.CallToolResult result = spec.callHandler().apply(
                null, new McpSchema.CallToolRequest(name, arguments));
        assertThat(result.isError()).as("isError for %s", name).isEqualTo(expectedError);
        assertThat(result.content()).hasSize(1);
        var textContent = (McpSchema.TextContent) result.content().get(0);
        return MAPPER.readTree(textContent.text());
    }

    private static void send(PipedOutputStream out, String jsonLines) throws Exception {
        out.write(jsonLines.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** Lightweight dynamic-proxy stub of {@link StudioClient} that records invocations without bytecode agents. */
    private static final class StubStudioClient {
        private record Call(String method, List<Object> args) {}

        private final Map<String, Function<Object[], Object>> handlers = new LinkedHashMap<>();
        private final List<Call> calls = new ArrayList<>();

        StubStudioClient on(String methodName, Function<Object[], Object> handler) {
            handlers.put(methodName, handler);
            return this;
        }

        StudioClient client() {
            return (StudioClient) Proxy.newProxyInstance(
                    StudioClient.class.getClassLoader(),
                    new Class<?>[] { StudioClient.class },
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "toString" -> "StubStudioClient";
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                default -> null;
                            };
                        }
                        Object[] safeArgs = args == null ? new Object[0] : args;
                        calls.add(new Call(method.getName(), Arrays.asList(safeArgs)));
                        Function<Object[], Object> handler = handlers.get(method.getName());
                        if (handler == null) {
                            throw new AssertionError("Unexpected StudioClient call: " + method.getName());
                        }
                        return handler.apply(safeArgs);
                    });
        }

        List<Call> calls() {
            return calls;
        }

        List<Object> lastArgs(String methodName) {
            for (int i = calls.size() - 1; i >= 0; i--) {
                if (calls.get(i).method().equals(methodName)) {
                    return calls.get(i).args();
                }
            }
            throw new AssertionError("No call recorded for " + methodName);
        }
    }
}
