package net.talaatharb.khayalia.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class McpDtos {
    private McpDtos() {}

    public enum McpTransportType {
        STDIO,
        STREAMABLE_HTTP,
        SSE
    }

    public record McpServerConfigDto(
            UUID id,
            String name,
            McpTransportType transportType,
            String endpointUrl, // for STREAMABLE_HTTP / SSE
            String command,     // for STDIO
            List<String> args,
            Map<String, String> env,
            Map<String, String> headers,
            boolean bearerTokenConfigured,
            boolean autoConnect,
            String description
    ) {}

    public record SaveMcpServerRequest(
            @NotBlank String name,
            @NotNull McpTransportType transportType,
            String endpointUrl,
            String command,
            List<String> args,
            Map<String, String> env,
            Map<String, String> headers,
            String bearerToken,
            boolean autoConnect,
            String description
    ) {}

    public record McpConnectionStatusDto(
            UUID serverId,
            String name,
            McpTransportType transportType,
            boolean connected,
            String serverInfoName,
            String serverInfoVersion,
            String serverInstructions,
            int toolCount,
            String lastError,
            Instant connectedAt
    ) {}

    public record McpToolInfoDto(
            String name,
            String title,
            String description,
            Map<String, Object> inputSchema
    ) {}

    public record McpToolCallRequest(
            @NotBlank String toolName,
            Map<String, Object> arguments,
            UUID saveToProjectId,
            String saveAssetName
    ) {}

    public record McpContentItemDto(
            String type, // text, image, audio, resource
            String text,
            String mimeType,
            String base64Data,
            String resourceUri
    ) {}

    public record McpToolCallResultDto(
            UUID serverId,
            String toolName,
            boolean isError,
            long elapsedMillis,
            List<McpContentItemDto> content,
            UUID savedAssetId,
            UUID savedAssetVersionId
    ) {}
}
