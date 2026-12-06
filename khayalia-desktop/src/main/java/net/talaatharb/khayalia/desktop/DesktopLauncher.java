package net.talaatharb.khayalia.desktop;

import javafx.application.Application;

/**
 * Non-Application entry point so JavaFX can launch from standard shaded/classpath invocations without module-path gymnastics.
 */
public final class DesktopLauncher {
    private DesktopLauncher() {
    }

    public static void main(String[] args) {
        applyCliOverrides(args);
        Application.launch(KhayaliaApplication.class, args);
    }

    private static void applyCliOverrides(String[] args) {
        if (args == null) return;
        for (String arg : args) {
            if (arg == null || !arg.startsWith("--khayalia.")) continue;
            int eq = arg.indexOf('=');
            if (eq <= 2) continue;
            String key = arg.substring(2, eq).trim();
            String val = arg.substring(eq + 1).trim();
            if (!val.isEmpty()) {
                System.setProperty(key, val);
                if ("khayalia.server-url".equals(key)) {
                    System.setProperty("khayalia.server.url", val);
                } else if ("khayalia.api-token".equals(key)) {
                    System.setProperty("khayalia.api.token", val);
                }
            }
        }
    }
}
