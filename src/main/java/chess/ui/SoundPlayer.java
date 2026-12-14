package chess.ui;

import chess.game.Move;

import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Две короткие записи на окно. Загрузка и работа со звуковой картой идут вне JavaFX. */
final class SoundPlayer implements AutoCloseable {
    private final ExecutorService audio = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("chess-sound").factory());
    private Clip move;
    private Clip capture;
    private boolean loaded;

    void play(Move played) {
        if (audio.isShutdown()) return;
        audio.execute(() -> {
            if (!loaded) {
                move = load("move");
                capture = load("capture");
                loaded = true;
            }
            Clip clip = played.captured() == null ? move : capture;
            if (clip == null) return;
            try {
                clip.stop();
                clip.setFramePosition(0);
                clip.start();
            } catch (RuntimeException unavailable) {
                report(unavailable);
            }
        });
    }

    private static Clip load(String name) {
        Clip clip = null;
        var resource = SoundPlayer.class.getResource("/sounds/" + name + ".wav");
        if (resource == null) return null;
        try (var stream = AudioSystem.getAudioInputStream(resource)) {
            clip = AudioSystem.getClip();
            clip.open(stream);
            return clip;
        } catch (Exception unavailable) {
            if (clip != null) clip.close();
            report(unavailable);
            return null;
        }
    }

    private static void report(Exception error) {
        System.getLogger(SoundPlayer.class.getName()).log(System.Logger.Level.DEBUG,
                "Звук недоступен", error);
    }

    @Override
    public void close() {
        if (audio.isShutdown()) return;
        audio.execute(() -> {
            if (move != null) move.close();
            if (capture != null) capture.close();
        });
        audio.shutdown();
    }
}
