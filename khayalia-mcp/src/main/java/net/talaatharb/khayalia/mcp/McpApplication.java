package net.talaatharb.khayalia.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.function.Function;
import net.talaatharb.khayalia.connector.ConnectorConfiguration;
import net.talaatharb.khayalia.connector.StudioClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * Stdio MCP server entrypoint for Khayalia Studio.
 * Delegates every tool call over HTTP to {@code khayalia-server} via {@link StudioClient}.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import(ConnectorConfiguration.class)
public class McpApplication {

    private static final Logger LOG = LoggerFactory.getLogger(McpApplication.class);
    static final String DEFAULT_SERVER_URL = "http://127.0.0.1:8780";
    static final String ENV_SERVER_URL = "KHAYALIA_SERVER_URL";
    static final String ENV_API_TOKEN = "KHAYALIA_API_TOKEN";

    public static void main(String[] args) {
        String serverUrl = resolveServerUrl(System::getenv);
        Path defaultTokenFile = Path.of(System.getProperty("user.home"), ".khayalia", "local-api-token");
        String apiToken = resolveApiToken(serverUrl, System::getenv, defaultTokenFile);

        var defaults = new LinkedHashMap<String, Object>();
        defaults.put("khayalia.server-url", serverUrl);
        if (!apiToken.isBlank()) {
            defaults.put("khayalia.api-token", apiToken);
        }

        var application = new SpringApplication(McpApplication.class);
        application.setDefaultProperties(defaults);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);
        application.run(args);
    }

    @Bean
    McpPolicy mcpPolicy(
            @Value("${khayalia.mcp.read-only:${KHAYALIA_MCP_READ_ONLY:false}}") boolean readOnly,
            @Value("${khayalia.mcp.allow:${KHAYALIA_MCP_ALLOW:}}") String allow,
            @Value("${khayalia.mcp.deny:${KHAYALIA_MCP_DENY:}}") String deny) {
        Set<String> allowList = McpPolicy.parseCsv(allow);
        Set<String> denyList = McpPolicy.parseCsv(deny);
        return McpPolicy.of(readOnly, allowList, denyList);
    }

    @Bean(destroyMethod = "closeGracefully")
    McpSyncServer mcpServer(StudioClient studioClient, ObjectMapper mapper, McpPolicy policy) {
        var transport = new StdioServerTransportProvider(new JacksonMcpJsonMapper(mapper));
        var tools = new StudioMcpTools(studioClient, mapper, policy).specifications();
        return McpServer.sync(transport)
                .serverInfo("khayalia-studio", "0.1.0")
                .instructions("Khayalia Studio local-first creative production studio for film, animation, and graphic novels. "
                        + "Inspect server capabilities with khayalia_capabilities, manage projects, story bible, "
                        + "screenplay, scenes, shots, storyboards, image/audio generation, takes, QC, timeline, "
                        + "external MCP tools, and AI proposals.")
                .tools(tools)
                .build();
    }

    static String resolveServerUrl(Function<String, String> env) {
        String configured = env.apply(ENV_SERVER_URL);
        if (configured != null && !configured.isBlank()) {
            return configured.strip();
        }
        return DEFAULT_SERVER_URL;
    }

    static String resolveApiToken(String serverUrl, Function<String, String> env, Path localTokenFile) {
        String envToken = env.apply(ENV_API_TOKEN);
        if (envToken != null && !envToken.isBlank()) {
            return envToken.strip();
        }
        if (isLoopback(serverUrl) && localTokenFile != null && Files.isRegularFile(localTokenFile)) {
            try {
                String fileToken = Files.readString(localTokenFile, StandardCharsets.UTF_8).strip();
                if (!fileToken.isBlank()) {
                    return fileToken;
                }
            } catch (IOException e) {
                LOG.warn("Could not read local API token file {}: {}", localTokenFile, e.getMessage());
            }
        }
        return "";
    }

    static boolean isLoopback(String serverUrl) {
        try {
            String host = URI.create(serverUrl).getHost();
            return "127.0.0.1".equals(host)
                    || "localhost".equalsIgnoreCase(host)
                    || "[::1]".equals(host)
                    || "::1".equals(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
