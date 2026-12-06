package net.talaatharb.khayalia.desktop.audio;

import java.util.Base64;
import java.util.function.Supplier;
import javafx.animation.AnimationTimer;
import javafx.scene.control.Button;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.paint.Color;
import net.talaatharb.khayalia.desktop.StudioContext;
import net.talaatharb.khayalia.dto.MediaDtos.SttRequest;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * Reusable dictation controller (modeled on {@code stt-tts}'s {@code RecordingControl}) that pairs a compact
 * Record/Stop microphone button with any paragraph-style {@link TextArea}, sending recorded 16 kHz WAV audio to
 * Khayalia's configured Whisper / Whistle STT backend and inserting the resulting transcript.
 */
public final class DictationControl {
    private final Supplier<StudioContext> contextSupplier;
    private final Button button;
    private final ProgressBar meterBar;
    private final TextArea targetArea;
    private final FontIcon micIcon;
    private final FontIcon stopIcon;
    private final AnimationTimer meterTimer;
    private boolean recording;

    private DictationControl(Supplier<StudioContext> contextSupplier, Button button, ProgressBar meterBar, TextArea targetArea) {
        this.contextSupplier = contextSupplier;
        this.button = button;
        this.meterBar = meterBar;
        this.targetArea = targetArea;

        this.micIcon = new FontIcon("mdi2m-microphone-outline");
        this.micIcon.setIconSize(14);
        this.micIcon.setIconColor(Color.web("#07152F"));

        this.stopIcon = new FontIcon("mdi2s-stop-circle-outline");
        this.stopIcon.setIconSize(14);
        this.stopIcon.setIconColor(Color.web("#FFFFFF"));

        this.button.setGraphic(micIcon);
        this.button.setText("Dictate");
        this.button.setTooltip(new Tooltip("Click to dictate with Whisper / Whistle STT (configure in AI & Settings -> Model & API Providers)"));
        if (!this.button.getStyleClass().contains("dictate-button")) {
            this.button.getStyleClass().add("dictate-button");
        }

        if (this.meterBar != null) {
            this.meterBar.setProgress(0);
            this.meterBar.setVisible(false);
            this.meterBar.setManaged(false);
        }

        this.meterTimer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                StudioContext ctx = contextSupplier.get();
                if (ctx != null && meterBar != null) {
                    meterBar.setProgress(Math.min(1.0, ctx.audioRecorder().level() * 3.0));
                }
            }
        };

        this.button.setOnAction(e -> toggle());
    }

    public static DictationControl attach(Supplier<StudioContext> contextSupplier, Button button, TextArea targetArea) {
        return new DictationControl(contextSupplier, button, null, targetArea);
    }

    public static DictationControl attach(Supplier<StudioContext> contextSupplier, Button button, ProgressBar meterBar, TextArea targetArea) {
        return new DictationControl(contextSupplier, button, meterBar, targetArea);
    }

    public void toggle() {
        StudioContext ctx = contextSupplier.get();
        if (ctx == null) {
            return;
        }
        if (recording) {
            stopAndTranscribe(ctx);
            return;
        }
        DesktopAudioRecorder recorder = ctx.audioRecorder();
        if (recorder.isRecording()) {
            ctx.setStatus("Microphone is already active on another field. Click Stop there first.");
            return;
        }
        try {
            recorder.start();
            recording = true;
            button.setText("Stop");
            button.setGraphic(stopIcon);
            if (!button.getStyleClass().contains("recording")) {
                button.getStyleClass().add("recording");
            }
            if (meterBar != null) {
                meterBar.setVisible(true);
                meterBar.setManaged(true);
                meterBar.setProgress(0.05);
            }
            meterTimer.start();
            ctx.setStatus("Dictating (" + ctx.activeSttSummary() + ")... click Stop to transcribe.");
        } catch (Exception ex) {
            ctx.showError(new IllegalStateException("Could not open microphone: " + StudioContext.rootMessage(ex), ex));
        }
    }

    private void stopAndTranscribe(StudioContext ctx) {
        recording = false;
        meterTimer.stop();
        if (meterBar != null) {
            meterBar.setProgress(0);
            meterBar.setVisible(false);
            meterBar.setManaged(false);
        }
        button.getStyleClass().remove("recording");
        button.setGraphic(micIcon);
        button.setText("Transcribing...");
        button.setDisable(true);

        byte[] wavBytes = ctx.audioRecorder().stopAsWav();
        if (wavBytes.length == 0) {
            resetIdle();
            ctx.setStatus("No audio captured from microphone.");
            return;
        }

        String base64Wav = Base64.getEncoder().encodeToString(wavBytes);
        StudioContext.SttDictationSettings stt = ctx.sttSettings();
        SttRequest req = new SttRequest(
                ctx.currentProjectId(),
                "stt-dictation",
                stt.modelId(),
                base64Wav,
                null,
                stt.language(),
                false
        );

        ctx.runAsync("Transcribing dictation with " + stt.modelId() + "...",
                () -> ctx.client().transcribeAudio(req),
                result -> {
                    resetIdle();
                    String spoken = result != null && result.text() != null ? result.text().trim() : "";
                    if (spoken.isEmpty()) {
                        ctx.setStatus("No speech detected in recording.");
                        return;
                    }
                    insertText(spoken, stt.replaceSelection());
                    ctx.setStatus("Dictated " + spoken.length() + " chars via " + result.providerId() + "/" + result.modelId()
                            + " (" + result.elapsedMillis() + " ms)");
                },
                err -> {
                    resetIdle();
                    ctx.showError(err);
                });
    }

    private void insertText(String spoken, boolean replaceSelection) {
        String existing = targetArea.getText();
        if (existing == null || existing.isEmpty()) {
            targetArea.setText(spoken);
            targetArea.positionCaret(spoken.length());
            return;
        }
        var selection = targetArea.getSelection();
        if (replaceSelection && selection != null && selection.getLength() > 0) {
            targetArea.replaceSelection(spoken);
            return;
        }
        int caret = targetArea.getCaretPosition();
        if (caret <= 0 || caret >= existing.length()) {
            String separator = existing.endsWith(" ") || existing.endsWith("\n") ? "" : " ";
            targetArea.appendText(separator + spoken);
        } else {
            String before = existing.substring(0, caret);
            String after = existing.substring(caret);
            String pre = before.endsWith(" ") || before.endsWith("\n") ? "" : " ";
            String post = after.startsWith(" ") || after.startsWith("\n") ? "" : " ";
            targetArea.insertText(caret, pre + spoken + post);
        }
        targetArea.requestFocus();
    }

    private void resetIdle() {
        button.setDisable(false);
        button.setText("Dictate");
        button.setGraphic(micIcon);
    }
}
