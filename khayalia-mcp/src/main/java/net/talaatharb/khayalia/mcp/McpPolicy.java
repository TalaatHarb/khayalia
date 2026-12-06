package net.talaatharb.khayalia.mcp;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tool authorization policy for the Khayalia MCP server.
 * Supports read-only gating ({@code KHAYALIA_MCP_READ_ONLY}) as well as explicit
 * allow/deny lists ({@code KHAYALIA_MCP_ALLOW}, {@code KHAYALIA_MCP_DENY}).
 */
public record McpPolicy(boolean allowMutations, Set<String> allowList, Set<String> denyList) {

    public static final String ENV_READ_ONLY = "KHAYALIA_MCP_READ_ONLY";
    public static final String ENV_ALLOW = "KHAYALIA_MCP_ALLOW";
    public static final String ENV_DENY = "KHAYALIA_MCP_DENY";

    public McpPolicy {
        allowList = normalizeSet(allowList);
        denyList = normalizeSet(denyList);
    }

    public static McpPolicy full() {
        return new McpPolicy(true, Set.of(), Set.of());
    }

    public static McpPolicy readOnly() {
        return new McpPolicy(false, Set.of(), Set.of());
    }

    public static McpPolicy of(boolean readOnly, Set<String> allowList, Set<String> denyList) {
        return new McpPolicy(!readOnly, allowList, denyList);
    }

    public static McpPolicy fromEnvironment() {
        return fromEnvironment(System::getenv);
    }

    public static McpPolicy fromEnvironment(Function<String, String> env) {
        boolean readOnly = parseBoolean(env.apply(ENV_READ_ONLY));
        Set<String> allow = parseCsv(env.apply(ENV_ALLOW));
        Set<String> deny = parseCsv(env.apply(ENV_DENY));
        return new McpPolicy(!readOnly, allow, deny);
    }

    public boolean isReadOnly() {
        return !allowMutations;
    }

    public boolean isAllowed(String toolName, boolean mutating) {
        return denialReason(toolName, mutating) == null;
    }

    public String denialReason(String toolName, boolean mutating) {
        if (mutating && !allowMutations) {
            return "Tool '" + toolName + "' requires write access, but MCP server is running in read-only mode ("
                    + ENV_READ_ONLY + "=true).";
        }
        if (matchesAny(denyList, toolName)) {
            return "Tool '" + toolName + "' is blocked by " + ENV_DENY + " policy.";
        }
        if (!allowList.isEmpty() && !matchesAny(allowList, toolName)) {
            return "Tool '" + toolName + "' is not permitted by " + ENV_ALLOW + " policy.";
        }
        return null;
    }

    private static boolean matchesAny(Set<String> patterns, String toolName) {
        if (patterns.isEmpty() || toolName == null) {
            return false;
        }
        for (String pattern : patterns) {
            if (pattern.equals("*") || pattern.equals(toolName)) {
                return true;
            }
            if (pattern.endsWith("*") && toolName.startsWith(pattern.substring(0, pattern.length() - 1))) {
                return true;
            }
        }
        return false;
    }

    static Set<String> parseCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> normalizeSet(Set<String> input) {
        if (input == null || input.isEmpty()) {
            return Set.of();
        }
        var copy = input.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return Collections.unmodifiableSet(copy);
    }

    private static boolean parseBoolean(String value) {
        if (value == null) {
            return false;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("true") || normalized.equals("1") || normalized.equals("yes");
    }
}
