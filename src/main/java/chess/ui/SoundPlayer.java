package chess.ui;

import chess.game.Move;

import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Короткие записи на окно: ход, взятие и сигнал «мало времени». Загрузка и работа
 * со звуковой картой идут вне JavaFX. У сигнала свой Clip, поэтому он не обрывает стук хода.
 */
final class SoundPlayer implements AutoCloseable {
    private final ExecutorService audio = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("chess-sound").factory());
    private Clip move;
    private Clip capture;
    private Clip warning;
    SoundPlayer() {
        audio.execute(() -> {
            move = load("move");
            capture = load("capture");
            warning = load("low-time");
        });
    }

    void play(Move played) {
        start(() -> played.captured() == null ? move : capture);
    }

    void warn() {
        start(() -> warning);
    }

    private void start(java.util.function.Supplier<Clip> choice) {
        if (audio.isShutdown()) return;
        audio.execute(() -> {
            Clip clip = choice.get();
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
            if (warning != null) warning.close();
        });
        audio.shutdown();
    }
}
