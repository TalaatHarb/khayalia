package net.talaatharb.khayalia.desktop;

import javafx.application.Application;

/**
 * Non-Application entry point so JavaFX can launch from standard shaded/classpath invocations without module-path gymnastics.
 */
public final class DesktopLauncher {
    private DesktopLauncher() {
    }

    public static void main(String[] args) {
        Application.launch(KhayaliaApplication.class, args);
    }
}
