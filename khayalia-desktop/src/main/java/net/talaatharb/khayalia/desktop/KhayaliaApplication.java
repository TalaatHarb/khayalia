package net.talaatharb.khayalia.desktop;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.connector.ConnectorConfiguration;
import net.talaatharb.khayalia.connector.StudioClient;

@Slf4j
public final class KhayaliaApplication extends Application {
    private LocalServer localServer;
    private StudioContext studioContext;

    @Override
    public void start(Stage primaryStage) {
        SplashScreen splash = new SplashScreen();
        splash.show();

        Thread boot = new Thread(() -> {
            try {
                LocalServer server = LocalServer.connectOrStart(msg -> Platform.runLater(() -> splash.updateStatus(msg)));
                this.localServer = server;
                StudioClient client = ConnectorConfiguration.studioClient(server.baseUrl(), server.apiToken());
                StudioContext ctx = new StudioContext(client, server.baseUrl(), server.isLocalManaged());
                this.studioContext = ctx;

                Platform.runLater(() -> {
                    try {
                        openMainShell(primaryStage, ctx);
                        splash.close();
                        ctx.bootstrap();
                    } catch (Throwable e) {
                        log.error("Failed to open main Khayalia shell", e);
                        splash.close();
                        showFatalError(e);
                    }
                });
            } catch (Throwable e) {
                log.error("Failed to bootstrap Khayalia Studio", e);
                Platform.runLater(() -> {
                    splash.close();
                    showFatalError(e);
                });
            }
        }, "khayalia-bootstrap");
        boot.setDaemon(true);
        boot.start();
    }

    private void openMainShell(Stage stage, StudioContext ctx) throws Exception {
        FXMLLoader loader = new FXMLLoader(getClass().getResource("MainShell.fxml"));
        Parent root = loader.load();
        MainShellController controller = loader.getController();
        controller.bindContext(ctx);

        Scene scene = new Scene(root, 1380, 860);
        var css = getClass().getResource("khayalia.css");
        if (css != null) {
            scene.getStylesheets().add(css.toExternalForm());
        }
        stage.setTitle("Khayalia Studio — Local-First AI Creative Production");
        var logoStream = getClass().getResourceAsStream("img/Logo.png");
        if (logoStream != null) {
            stage.getIcons().add(new Image(logoStream));
        }
        stage.setScene(scene);
        stage.setMinWidth(1080);
        stage.setMinHeight(700);
        stage.setMaximized(true);
        stage.show();
    }

    private void showFatalError(Throwable e) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Khayalia Studio — Startup Error");
        alert.setHeaderText("Could not connect to Khayalia Studio Server");
        alert.setContentText(StudioContext.rootMessage(e));
        alert.showAndWait();
        Platform.exit();
    }

    @Override
    public void stop() {
        if (studioContext != null) {
            studioContext.close();
        }
        if (localServer != null) {
            localServer.close();
        }
    }
}
