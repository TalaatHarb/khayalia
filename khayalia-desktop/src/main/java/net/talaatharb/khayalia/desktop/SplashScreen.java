package net.talaatharb.khayalia.desktop;

import java.util.Objects;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

/**
 * Branded splash window showing Khayalia's SplashScreen.png while the local server boots or connects.
 */
public final class SplashScreen {
    private final Stage stage;
    private final Label statusLabel;

    public SplashScreen() {
        this.stage = new Stage(StageStyle.UNDECORATED);
        this.statusLabel = new Label("Initializing Khayalia Studio...");
        this.statusLabel.setStyle("-fx-text-fill: #E9B66D; -fx-font-size: 13px; -fx-font-weight: bold;");

        ImageView hero = new ImageView();
        var splashStream = SplashScreen.class.getResourceAsStream("img/SplashScreen.png");
        if (splashStream != null) {
            hero.setImage(new Image(splashStream));
            hero.setPreserveRatio(true);
            hero.setFitWidth(620);
        }

        ProgressBar bar = new ProgressBar();
        bar.setPrefWidth(540);
        bar.setStyle("-fx-accent: #E9B66D; -fx-control-inner-background: #0F2347;");

        VBox footer = new VBox(8, statusLabel, bar);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.setPadding(new Insets(14, 24, 18, 24));
        footer.setStyle("-fx-background-color: #07152F;");

        BorderPane root = new BorderPane();
        root.setCenter(new StackPane(hero));
        root.setBottom(footer);
        root.setStyle("-fx-background-color: #07152F; -fx-border-color: #E9B66D; -fx-border-width: 1.5;");

        Scene scene = new Scene(root, 620, 420, Color.web("#07152F"));
        stage.setScene(scene);
        stage.setTitle("Khayalia Studio");
        var logoStream = SplashScreen.class.getResourceAsStream("img/Logo.png");
        if (logoStream != null) {
            stage.getIcons().add(new Image(logoStream));
        }
    }

    public void show() {
        stage.show();
        stage.centerOnScreen();
    }

    public void updateStatus(String text) {
        statusLabel.setText(Objects.toString(text, ""));
    }

    public void close() {
        stage.close();
    }
}
