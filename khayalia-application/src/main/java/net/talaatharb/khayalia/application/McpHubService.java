package net.talaatharb.khayalia.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.domain.StudioDomainException;
import net.talaatharb.khayalia.dto.McpDtos.*;
import net.talaatharb.khayalia.dto.ProductionDtos.AssetCategory;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateAssetRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.CreateAssetVersionRequest;
import net.talaatharb.khayalia.dto.ProductionDtos.ProvenanceDto;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository.StoredMcpServer;

/**
 * Manages live connections to external MCP servers (STDIO, Streamable HTTP, SSE) so users can
 * inspect tools and invoke them directly with structured inputs without any AI involvement.
 */
@Slf4j
public class McpHubService implements AutoCloseable {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private record LiveConnection(McpSyncClient client, Instant connectedAt, List<McpToolInfoDto> cachedTools) {}

    private final JdbcStudioRepository repository;
    private final ObjectMapper mapper;
    private final StudioApplicationService studioService;
    private final Map<UUID, LiveConnection> connections = new ConcurrentHashMap<>();
    private final Map<UUID, String> lastErrors = new ConcurrentHashMap<>();

    public McpHubService(JdbcStudioRepository repository, ObjectMapper mapper, StudioApplicationService studioService) {
        this.repository = repository;
        this.mapper = mapper;
        this.studioService = studioService;
    }

    public List<McpServerConfigDto> listServers() {
        return repository.listMcpServers().stream().map(StoredMcpServer::dto).toList();
    }

    public McpServerConfigDto saveServer(SaveMcpServerRequest request) {
        validateServerRequest(request);
        return repository.upsertMcpServer(request);
    }

    public void deleteServer(UUID serverId) {
        disconnect(serverId);
        repository.deleteMcpServer(serverId);
        lastErrors.remove(serverId);
    }

    public McpConnectionStatusDto connect(UUID serverId) {
        StoredMcpServer stored = repository.findMcpServer(serverId)
                .orElseThrow(() -> StudioDomainException.notFound("MCP_SERVER_NOT_FOUND", "MCP server not found: " + serverId));
        disconnect(serverId);
        try {
            McpClientTransport transport = createTransport(stored);
            McpSyncClient client = McpClient.sync(transport)
                    .requestTimeout(Duration.ofSeconds(60))
                    .clientInfo(new McpSchema.Implementation("khayalia-studio", "0.1.0"))
                    .build();
            client.initialize();
            List<McpToolInfoDto> tools = fetchTools(client);
            connections.put(serverId, new LiveConnection(client, Instant.now(), tools));
            lastErrors.remove(serverId);
            return status(serverId);
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            lastErrors.put(serverId, msg);
            log.warn("Failed to connect to MCP server {}: {}", stored.dto().name(), msg);
            throw StudioDomainException.badRequest("MCP_CONNECT_FAILED", "Failed to connect to MCP server '"
                    + stored.dto().name() + "': " + msg);
        }
    }

    public McpConnectionStatusDto disconnect(UUID serverId) {
        LiveConnection live = connections.remove(serverId);
        if (live != null) {
            try {
                live.client().closeGracefully();
            } catch (Exception e) {
                try {
                    live.client().close();
                } catch (Exception ignored) {
                }
            }
        }
        return status(serverId);
    }

    public McpConnectionStatusDto status(UUID serverId) {
        StoredMcpServer stored = repository.findMcpServer(serverId)
                .orElseThrow(() -> StudioDomainException.notFound("MCP_SERVER_NOT_FOUND", "MCP server not found: " + serverId));
        LiveConnection live = connections.get(serverId);
        if (live == null) {
            return new McpConnectionStatusDto(serverId, stored.dto().name(), stored.dto().transportType(),
                    false, null, null, null, 0, lastErrors.get(serverId), null);
        }
        var info = live.client().getServerInfo();
        return new McpConnectionStatusDto(
                serverId,
                stored.dto().name(),
                stored.dto().transportType(),
                true,
                info != null ? info.name() : stored.dto().name(),
                info != null ? info.version() : "",
                live.client().getServerInstructions(),
                live.cachedTools().size(),
                null,
                live.connectedAt()
        );
    }

    public List<McpToolInfoDto> listTools(UUID serverId) {
        LiveConnection live = connections.get(serverId);
        if (live == null) {
            connect(serverId);
            live = connections.get(serverId);
        }
        List<McpToolInfoDto> fresh = fetchTools(live.client());
        connections.put(serverId, new LiveConnection(live.client(), live.connectedAt(), fresh));
        return fresh;
    }

    public McpToolCallResultDto callTool(UUID serverId, McpToolCallRequest request) {
        LiveConnection live = connections.get(serverId);
        if (live == null) {
            connect(serverId);
            live = connections.get(serverId);
        }
        StoredMcpServer stored = repository.findMcpServer(serverId).orElseThrow();
        long start = System.currentTimeMillis();
        Map<String, Object> args = request.arguments() == null ? Map.of() : request.arguments();
        McpSchema.CallToolResult result = live.client().callTool(new McpSchema.CallToolRequest(request.toolName(), args));
        long elapsed = System.currentTimeMillis() - start;

        List<McpContentItemDto> items = new ArrayList<>();
        UUID savedAssetId = null;
        UUID savedVersionId = null;

        if (result.content() != null) {
            for (McpSchema.Content content : result.content()) {
                if (content instanceof McpSchema.TextContent tc) {
                    items.add(new McpContentItemDto("text", tc.text(), "text/plain", null, null));
                } else if (content instanceof McpSchema.ImageContent ic) {
                    items.add(new McpContentItemDto("image", null, ic.mimeType(), ic.data(), null));
                    if (request.saveToProjectId() != null && savedVersionId == null && ic.data() != null) {
                        var saved = saveBinaryOutput(request.saveToProjectId(), stored.dto().name(), request.toolName(),
                                request.saveAssetName(), AssetCategory.GENERAL, ic.mimeType(), ".png", ic.data(), args);
                        savedAssetId = saved.assetId();
                        savedVersionId = saved.id();
                    }
                } else if (content instanceof McpSchema.AudioContent ac) {
                    items.add(new McpContentItemDto("audio", null, ac.mimeType(), ac.data(), null));
                    if (request.saveToProjectId() != null && savedVersionId == null && ac.data() != null) {
                        var saved = saveBinaryOutput(request.saveToProjectId(), stored.dto().name(), request.toolName(),
                                request.saveAssetName(), AssetCategory.AUDIO, ac.mimeType(), ".wav", ac.data(), args);
                        savedAssetId = saved.assetId();
                        savedVersionId = saved.id();
                    }
                } else if (content instanceof McpSchema.EmbeddedResource er) {
                    String uri = er.resource() != null ? er.resource().uri() : null;
                    items.add(new McpContentItemDto("resource", er.toString(), null, null, uri));
                } else {
                    items.add(new McpContentItemDto("text", String.valueOf(content), "text/plain", null, null));
                }
            }
        }
        return new McpToolCallResultDto(serverId, request.toolName(), Boolean.TRUE.equals(result.isError()),
                elapsed, items, savedAssetId, savedVersionId);
    }

    private net.talaatharb.khayalia.dto.ProductionDtos.AssetVersionDto saveBinaryOutput(
            UUID projectId, String serverName, String toolName, String assetName,
            AssetCategory category, String mimeType, String ext, String base64, Map<String, Object> args) {
        String name = (assetName != null && !assetName.isBlank()) ? assetName : (serverName + "-" + toolName);
        var asset = repository.findAssetByName(projectId, name)
                .orElseGet(() -> studioService.createAsset(projectId, new CreateAssetRequest(
                        category, name, "Captured from MCP server " + serverName + " tool " + toolName,
                        List.of("mcp", serverName))));
        var prov = new ProvenanceDto("MCP_TOOL", serverName, toolName, null, null, null,
                args, List.of(), null, "External MCP", "owner", Instant.now());
        return studioService.createAssetVersion(projectId, asset.id(), new CreateAssetVersionRequest(
                "MCP " + toolName, mimeType == null ? "application/octet-stream" : mimeType,
                name.replaceAll("[^A-Za-z0-9._-]", "_") + ext, base64, prov));
    }

    private List<McpToolInfoDto> fetchTools(McpSyncClient client) {
        McpSchema.ListToolsResult listed = client.listTools();
        if (listed == null || listed.tools() == null) {
            return List.of();
        }
        List<McpToolInfoDto> tools = new ArrayList<>();
        for (McpSchema.Tool t : listed.tools()) {
            Map<String, Object> schema = t.inputSchema() == null ? Map.of()
                    : mapper.convertValue(t.inputSchema(), MAP_TYPE);
            tools.add(new McpToolInfoDto(t.name(), t.title(), t.description(), schema));
        }
        return tools;
    }

    private McpClientTransport createTransport(StoredMcpServer stored) {
        var cfg = stored.dto();
        var jsonMapper = new JacksonMcpJsonMapper(mapper);
        return switch (cfg.transportType()) {
            case STDIO -> {
                var builder = ServerParameters.builder(cfg.command());
                if (cfg.args() != null && !cfg.args().isEmpty()) {
                    builder.args(cfg.args());
                }
                if (cfg.env() != null && !cfg.env().isEmpty()) {
                    builder.env(cfg.env());
                }
                yield new StdioClientTransport(builder.build(), jsonMapper);
            }
            case STREAMABLE_HTTP -> {
                URI uri = URI.create(cfg.endpointUrl());
                String baseUrl = uri.getScheme() + "://" + uri.getAuthority();
                String endpoint = (uri.getRawPath() == null || uri.getRawPath().isBlank()) ? "/mcp" : uri.getRawPath();
                HttpRequest.Builder reqBuilder = HttpRequest.newBuilder();
                applyAuthAndHeaders(reqBuilder, stored);
                yield HttpClientStreamableHttpTransport.builder(baseUrl)
                        .endpoint(endpoint)
                        .jsonMapper(jsonMapper)
                        .requestBuilder(reqBuilder)
                        .build();
            }
            case SSE -> {
                URI uri = URI.create(cfg.endpointUrl());
                String baseUrl = uri.getScheme() + "://" + uri.getAuthority();
                String ssePath = (uri.getRawPath() == null || uri.getRawPath().isBlank()) ? "/sse" : uri.getRawPath();
                HttpRequest.Builder reqBuilder = HttpRequest.newBuilder();
                applyAuthAndHeaders(reqBuilder, stored);
                yield HttpClientSseClientTransport.builder(baseUrl)
                        .sseEndpoint(ssePath)
                        .jsonMapper(jsonMapper)
                        .requestBuilder(reqBuilder)
                        .build();
            }
        };
    }

    private static void applyAuthAndHeaders(HttpRequest.Builder builder, StoredMcpServer stored) {
        if (stored.bearerToken() != null && !stored.bearerToken().isBlank()) {
            builder.header("Authorization", "Bearer " + stored.bearerToken().strip());
        }
        if (stored.dto().headers() != null) {
            stored.dto().headers().forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null) {
                    builder.header(k, v);
                }
            });
        }
    }

    private static void validateServerRequest(SaveMcpServerRequest request) {
        if (request.transportType() == McpTransportType.STDIO) {
            if (request.command() == null || request.command().isBlank()) {
                throw StudioDomainException.badRequest("INVALID_MCP_CONFIG", "STDIO MCP server requires a command.");
            }
        } else {
            if (request.endpointUrl() == null || request.endpointUrl().isBlank()) {
                throw StudioDomainException.badRequest("INVALID_MCP_CONFIG", "HTTP/SSE MCP server requires an endpointUrl.");
            }
            URI uri = URI.create(request.endpointUrl());
            if (uri.getScheme() == null || (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()))) {
                throw StudioDomainException.badRequest("INVALID_MCP_CONFIG", "endpointUrl must be http:// or https://");
            }
        }
    }

    @Override
    public void close() {
        for (UUID id : new ArrayList<>(connections.keySet())) {
            disconnect(id);
        }
    }
}
