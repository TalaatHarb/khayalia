package net.talaatharb.khayalia.domain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight Fountain screenplay parser used to extract structured scenes, locations, times of day,
 * and speaking characters without requiring an AI model.
 */
public final class FountainParser {
    private static final Pattern SCENE_HEADING = Pattern.compile(
            "^(INT\\.|EXT\\.|INT\\./EXT\\.|EXT\\./INT\\.|I/E\\.|EST\\.)\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHARACTER_CUE = Pattern.compile("^([A-Z][A-Z0-9 .'-]{1,32})(?:\\s*\\([^)]*\\))?$");

    public record ParsedScene(
            int sceneNumber,
            String heading,
            String locationName,
            String timeOfDay,
            String synopsis,
            List<String> characters
    ) {}

    private FountainParser() {}

    public static List<ParsedScene> parseScenes(String fountainText) {
        if (fountainText == null || fountainText.isBlank()) {
            return List.of();
        }
        String[] lines = fountainText.replace("\r\n", "\n").split("\n");
        List<ParsedScene> scenes = new ArrayList<>();

        String currentHeading = null;
        StringBuilder currentBody = new StringBuilder();
        LinkedHashSet<String> currentChars = new LinkedHashSet<>();

        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            Matcher m = SCENE_HEADING.matcher(trimmed);
            if (m.matches()) {
                if (currentHeading != null) {
                    scenes.add(buildScene(scenes.size() + 1, currentHeading, currentBody.toString(), currentChars));
                }
                currentHeading = trimmed;
                currentBody.setLength(0);
                currentChars.clear();
            } else if (currentHeading != null) {
                if (!trimmed.isEmpty()) {
                    if (currentBody.length() < 320) {
                        if (!currentBody.isEmpty()) {
                            currentBody.append(' ');
                        }
                        currentBody.append(trimmed);
                    }
                    boolean prevBlank = i == 0 || lines[i - 1].trim().isEmpty();
                    boolean nextPresent = i + 1 < lines.length && !lines[i + 1].trim().isEmpty();
                    if (prevBlank && nextPresent && !trimmed.endsWith(":") && !trimmed.startsWith("(")) {
                        Matcher cm = CHARACTER_CUE.matcher(trimmed);
                        if (cm.matches()) {
                            String candidate = cm.group(1).trim();
                            if (!candidate.equals("FADE IN") && !candidate.equals("FADE OUT")
                                    && !candidate.equals("CUT TO")) {
                                currentChars.add(toTitleCase(candidate));
                            }
                        }
                    }
                }
            }
        }
        if (currentHeading != null) {
            scenes.add(buildScene(scenes.size() + 1, currentHeading, currentBody.toString(), currentChars));
        }
        return scenes;
    }

    private static ParsedScene buildScene(int number, String heading, String body, LinkedHashSet<String> characters) {
        String stripped = heading.replaceFirst("(?i)^(INT\\.|EXT\\.|INT\\./EXT\\.|EXT\\./INT\\.|I/E\\.|EST\\.)\\s*", "");
        String location = stripped;
        String timeOfDay = "DAY";
        int dash = stripped.lastIndexOf(" - ");
        if (dash > 0) {
            location = stripped.substring(0, dash).trim();
            timeOfDay = stripped.substring(dash + 3).trim();
        }
        String synopsis = body.length() > 280 ? body.substring(0, 277) + "..." : body;
        return new ParsedScene(number, heading, location, timeOfDay, synopsis, new ArrayList<>(characters));
    }

    private static String toTitleCase(String input) {
        String[] parts = input.toLowerCase(Locale.ROOT).split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }
}
