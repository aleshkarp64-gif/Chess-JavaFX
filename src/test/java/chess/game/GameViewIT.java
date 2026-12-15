package chess.game;

import chess.net.InviteCode;
import chess.ui.ChessApp;
import chess.ui.GameView;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.MouseButton;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static chess.game.Plays.game;
import static org.junit.jupiter.api.Assertions.*;

/** Проверка настоящих элементов JavaFX. Для запуска нужен рабочий стол. */
class GameViewIT {
    @TempDir
    Path folder;

    @BeforeAll
    static void start() {
        Platform.startup(() -> Platform.setImplicitExit(false));
    }

    @AfterAll
    static void stop() {
        Platform.exit();
    }

    @FunctionalInterface
    private interface FxTest {
        void run() throws Exception;
    }

    private static void onFxThread(FxTest test) throws Exception {
        FutureTask<Void> action = new FutureTask<>(() -> {
            test.run();
            return null;
        });
        Platform.runLater(action);
        action.get(15, TimeUnit.SECONDS);
    }

    private static Scene scene(Game game) {
        Scene scene = new Scene(new GameView(game), 904, 652);
        scene.getStylesheets().add(GameView.class.getResource("/board.css").toExternalForm());
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        return scene;
    }

    private static void choose(Scene scene, String line) {
        for (String address : line.split(" ")) {
            scene.lookup("#" + address).fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,
                    "", "", KeyCode.ENTER, false, false, false, false));
        }
    }

    private static String text(Scene scene, String id) {
        return ((Label) scene.lookup("#" + id)).getText();
    }

    private static void press(Scene scene, String id) {
        Button button = (Button) scene.lookup("#" + id);
        assertNotNull(button, id);
        assertFalse(button.isDisabled(), id);
        button.fire();
        scene.getRoot().applyCss();
        scene.getRoot().layout();
    }

    private static Stage openApp(Path database) {
        String previous = System.setProperty("chess.database", database.toString());
        try {
            Stage stage = new Stage();
            new ChessApp().start(stage);
            return stage;
        } finally {
            if (previous == null) {
                System.clearProperty("chess.database");
            } else {
                System.setProperty("chess.database", previous);
            }
        }
    }

    @Test
    void twoClientsShareMovesResultsAndDisconnectNotice() throws Exception {
        Stage[] stages = new Stage[2];
        Path database = folder.resolve("network.sqlite");
        onFxThread(() -> {
            stages[0] = openApp(database);
            stages[1] = openApp(database);
        });
        Scene white = stages[0].getScene();
        Scene black = stages[1].getScene();
        try {
            onFxThread(() -> {
                press(white, "open-network");
                press(white, "host-game");
                press(white, "create-game");
                String code = ((TextField) white.lookup("#host-code")).getText();
                InviteCode invite = InviteCode.parse(code);
                assertTrue(text(white, "lan-conditions").contains("Без времени"));
                press(black, "open-network");
                press(black, "join-game");
                assertTrue(text(black, "lan-feedback").contains("полный код"));
                ((TextField) black.lookup("#join-code")).setText("wKgBFMOLEjSrzQ");
                press(black, "join-game");
                assertTrue(text(black, "lan-feedback").contains("другой версии"));
                String wrongCode = new InviteCode(invite.address(), invite.port(), invite.key() ^ 1).encode();
                ((TextField) black.lookup("#join-code")).setText(wrongCode);
                press(black, "join-game");
            });
            awaitFx(() -> black.lookup("#join-code") != null);
            onFxThread(() -> {
                assertTrue(text(black, "lan-feedback").contains("Не удалось подключиться"));
                ((TextField) black.lookup("#join-code")).setText(((TextField) white.lookup("#host-code")).getText());
                press(black, "join-game");
            });
            awaitFx(() -> black.lookup("#accept-offer") != null);
            onFxThread(() -> {
                assertEquals("Без времени", text(black, "setup-summary-title"));
                assertEquals("Ты играешь чёрными", text(black, "setup-color"));
                press(black, "accept-offer");
            });
            awaitFx(() -> white.lookup("#network-status") != null && black.lookup("#network-status") != null
                    && text(black, "network-status").contains("чёрными"));
            onFxThread(() -> {
                assertTrue(text(white, "network-status").contains("белыми"));
                assertEquals("Без времени · Без рейтинга", text(black, "game-mode"));
                choose(black, "f2 f3");
                assertEquals(0, moveCount(black));
                choose(white, "f2 f3");
            });
            awaitFx(() -> moveCount(black) == 1);
            onFxThread(() -> drag(black, "e7", "e5"));
            awaitFx(() -> moveCount(white) == 2);
            onFxThread(() -> choose(white, "g2 g4"));
            awaitFx(() -> moveCount(black) == 3);
            onFxThread(() -> choose(black, "d8 h4"));
            awaitFx(() -> text(white, "turn-label").equals("Победа чёрных") && black.lookup("#rematch") != null);
            onFxThread(() -> {
                assertEquals("Победа чёрных", text(black, "turn-label"));
                assertEquals(4, moveCount(white));
                assertEquals(4, moveCount(black));
                press(white, "open-history");
                assertEquals(1, ((TableView<?>) white.lookup("#game-history")).getItems().size());
                press(white, "back-to-game");
                press(white, "rematch");
            });
            awaitFx(() -> black.lookup("#accept-rematch") != null);
            onFxThread(() -> {
                assertTrue(text(black, "rematch-note").contains("теперь ты играешь белыми"));
                press(black, "accept-rematch");
            });
            // После реванша цвета поменялись: окно создателя играет чёрными.
            awaitFx(() -> moveCount(black) == 0 && text(white, "network-status").contains("чёрными")
                    && text(black, "network-status").contains("белыми"));
            onFxThread(() -> choose(black, "e2 e4"));
            awaitFx(() -> moveCount(white) == 1);
            onFxThread(() -> drag(white, "e7", "e5"));
            awaitFx(() -> moveCount(black) == 2);
            onFxThread(() -> press(black, "offer"));
            awaitFx(() -> white.lookup("#decline-draw") != null);
            onFxThread(() -> press(white, "decline-draw"));
            awaitFx(() -> black.lookup("#offer") != null && !black.lookup("#offer").isDisabled());
            onFxThread(() -> press(black, "offer"));
            awaitFx(() -> white.lookup("#accept-draw") != null);
            onFxThread(() -> press(white, "accept-draw"));
            awaitFx(() -> text(black, "turn-label").equals("Ничья") && text(white, "turn-label").equals("Ничья"));
            awaitFx(() -> {
                try {
                    return new chess.storage.GameRepository(database).history().size() == 2;
                } catch (Exception failure) {
                    return false;
                }
            });
            onFxThread(() -> press(black, "leave-network"));
            awaitFx(() -> text(white, "network-status").contains("прервалась"));
            onFxThread(() -> {
                assertNull(white.lookup("#rematch"), "без связи реванша нет");
                choose(white, "e2 e4");
                assertEquals(2, moveCount(white));
                press(white, "leave-network");
                press(white, "open-local");
                press(white, "start-game");
                choose(white, "e2 e4");
                assertEquals(1, moveCount(white));
            });
        } finally {
            onFxThread(() -> {
                stages[0].close();
                stages[1].close();
            });
        }
    }

    @Test
    void lanCreatorPlaysBlackAndBothSeeOneTimeout() throws Exception {
        Stage[] stages = new Stage[2];
        Path database = folder.resolve("lan-time.sqlite");
        onFxThread(() -> {
            stages[0] = openApp(database);
            stages[1] = openApp(database);
        });
        Scene creator = stages[0].getScene();
        Scene guest = stages[1].getScene();
        try {
            onFxThread(() -> {
                press(creator, "open-network");
                press(creator, "host-game");
                toggle(creator, "tc-custom");
                fill(creator, "custom-minutes", "0");
                fill(creator, "custom-seconds", "10");
                fill(creator, "custom-increment", "0");
                toggle(creator, "color-BLACK");
                press(creator, "create-game");
                press(guest, "open-network");
                fill(guest, "join-code", ((TextField) creator.lookup("#host-code")).getText());
                press(guest, "join-game");
            });
            awaitFx(() -> guest.lookup("#accept-offer") != null);
            onFxThread(() -> {
                assertEquals("Пуля · 0:10+0", text(guest, "setup-summary-title"));
                assertEquals("Ты играешь белыми", text(guest, "setup-color"));
                snapshot(guest, "lan-offer");
                press(guest, "accept-offer");
            });
            awaitFx(() -> creator.lookup("#white-clock") != null && guest.lookup("#white-clock") != null
                    && creator.lookup("#white-clock").getPseudoClassStates().contains(PseudoClass.getPseudoClass("active")));
            onFxThread(() -> {
                assertTrue(creator.lookup("#a1").localToScene(0, 0).getY() < creator.lookup("#h8").localToScene(0, 0).getY(),
                        "у создателя снизу чёрные");
                assertTrue(guest.lookup("#a1").localToScene(0, 0).getY() > guest.lookup("#h8").localToScene(0, 0).getY());
                press(creator, "open-history");
            });
            awaitFx(() -> creator.lookup("#history-live") != null
                    && text(creator, "history-live").contains("Сетевая партия идёт · ход белых · белые 00:0"));
            onFxThread(() -> snapshot(creator, "lan-history"));
            awaitFx(() -> text(guest, "turn-label").equals("Победа чёрных")
                    && text(creator, "turn-label").equals("Победа чёрных"), 25);
            onFxThread(() -> {
                assertTrue(text(guest, "move-feedback").contains("У белых закончилось время"));
                assertEquals("00:00,0", text(guest, "white-clock-text"));
                snapshot(creator, "lan-timeout");
            });
            awaitFx(() -> {
                try {
                    var rows = new chess.storage.GameRepository(database).history();
                    return rows.size() == 1 && rows.getFirst().reason() == EndReason.TIMEOUT;
                } catch (Exception failure) {
                    return false;
                }
            });
            onFxThread(() -> press(guest, "rematch"));
            awaitFx(() -> creator.lookup("#accept-rematch") != null);
            onFxThread(() -> press(creator, "accept-rematch"));
            awaitFx(() -> text(creator, "network-status").contains("белыми")
                    && text(guest, "network-status").contains("чёрными"));
            onFxThread(() -> assertEquals("00:10", text(creator, "white-clock-text")));
        } finally {
            onFxThread(() -> {
                stages[0].close();
                stages[1].close();
            });
        }
    }

    private static void fill(Scene scene, String id, String value) {
        ((TextField) scene.lookup("#" + id)).setText(value);
    }

    private static void snapshot(Scene scene, String screen) throws Exception {
        if (!Boolean.getBoolean("chess.screenshots")) return;
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        var pixels = scene.snapshot(null);
        int w = (int) pixels.getWidth(), h = (int) pixels.getHeight();
        var image = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        int[] data = new int[w * h];
        pixels.getPixelReader().getPixels(0, 0, w, h, javafx.scene.image.PixelFormat.getIntArgbInstance(), data, 0, w);
        image.setRGB(0, 0, w, h, data, 0, w);
        javax.imageio.ImageIO.write(image, "png", Path.of("target", "club-" + screen + ".png").toFile());
    }

    private static void register(Scene scene, String name) {
        press(scene, "club-toggle");
        fill(scene, "club-nick", name);
        fill(scene, "club-password", "TestPass!123");
        fill(scene, "club-repeat", "wrong-repeat");
        press(scene, "club-submit");
        assertTrue(text(scene, "club-feedback").contains("не совпадают"));
        fill(scene, "club-repeat", "TestPass!123");
        press(scene, "club-submit");
    }

    @Test
    void clubPlaysRatedGamesAcrossTwoProfiles() throws Exception {
        var windows = new Stage[2];
        Path database = folder.resolve("host/history.sqlite");
        onFxThread(() -> {
            windows[0] = openApp(database);
            windows[1] = openApp(folder.resolve("guest/history.sqlite"));
        });
        var a = windows[0].getScene();
        var b = windows[1].getScene();
        try {
            onFxThread(() -> {
                press(a, "open-club");
                snapshot(a, "gateway");
                press(a, "club-host");
                press(b, "open-club");
            });
            awaitFx(() -> a.lookup("#club-host-code") != null);
            onFxThread(() -> {
                String code = ((javafx.scene.control.TextArea) a.lookup("#club-host-code")).getText().replace("\n", "");
                fill(b, "club-code", code);
                press(b, "club-join");
                snapshot(a, "login");
                register(a, "Алия");
            });
            awaitFx(() -> b.lookup("#club-toggle") != null);
            onFxThread(() -> register(b, "Данияр"));
            awaitFx(() -> a.lookup("#club-find") != null && b.lookup("#club-find") != null);
            onFxThread(() -> {
                fill(a, "find-nick", "данияр");
                press(a, "club-find");
            });
            awaitFx(() -> a.lookup("#club-add") != null);
            onFxThread(() -> press(a, "club-add"));
            awaitFx(() -> b.lookup("#club-accept") != null);
            onFxThread(() -> {
                snapshot(b, "request");
                press(b, "club-accept");
            });
            awaitFx(() -> a.lookup("#club-invite") != null);
            onFxThread(() -> {
                snapshot(a, "friends");
                press(a, "club-invite");
                assertEquals("Партия с Данияр · 1200 Elo", text(a, "setup-context"));
                assertEquals("На рейтинг", text(a, "setup-rated"));
                toggle(a, "tc-10-0");
                snapshot(a, "club-setup");
                press(a, "send-invite");
            });
            awaitFx(() -> b.lookup("#club-start") != null && a.lookup("#club-find") != null);
            onFxThread(() -> {
                snapshot(b, "invite");
                assertTrue(b.getRoot().lookupAll(".move-feedback").stream().anyMatch(node ->
                        ((Label) node).getText().contains("Рапид 10+0 · ты играешь чёрными")));
                press(b, "club-start");
            });
            awaitFx(() -> a.lookup("#network-status") != null && b.lookup("#network-status") != null
                    && a.lookup("#white-clock").getPseudoClassStates().contains(PseudoClass.getPseudoClass("active")));
            onFxThread(() -> {
                assertTrue(text(a, "network-status").contains("Данияр"));
                assertEquals("Рапид 10+0 · На рейтинг", text(b, "game-mode"));
                assertEquals("1200", text(b, "white-rating"));
                drag(a, "f2", "f3");
            });
            awaitFx(() -> moveCount(b) == 1);
            onFxThread(() -> choose(b, "e7 e5"));
            awaitFx(() -> moveCount(a) == 2);
            onFxThread(() -> choose(a, "g2 g4"));
            awaitFx(() -> moveCount(b) == 3);
            onFxThread(() -> choose(b, "d8 h4"));
            awaitFx(() -> text(a, "network-status").contains("1184") && text(b, "network-status").contains("1216"));
            onFxThread(() -> {
                assertEquals("Победа чёрных", text(b, "turn-label"));
                snapshot(b, "mate");
                press(b, "rematch");
            });
            awaitFx(() -> a.lookup("#accept-rematch") != null);
            onFxThread(() -> press(a, "decline-rematch"));
            awaitFx(() -> b.lookup("#rematch-note") != null && text(b, "rematch-note").contains("отказался"));
            onFxThread(() -> {
                press(a, "leave-network");
                press(b, "leave-network");
                assertEquals("1184 Elo", text(a, "club-rating"));
            });
            awaitFx(() -> a.lookup("#club-invite") != null);
            onFxThread(() -> {
                press(a, "club-invite");
                assertTrue(((javafx.scene.control.ToggleButton) a.lookup("#tc-10-0")).isSelected(), "выбор запомнился");
                toggle(a, "tc-none");
                press(a, "send-invite");
            });
            awaitFx(() -> b.lookup("#club-start") != null);
            onFxThread(() -> press(b, "club-start"));
            awaitFx(() -> a.lookup("#network-status") != null && b.lookup("#network-status") != null
                    && !text(a, "network-status").startsWith("Ждём") && !text(b, "network-status").startsWith("Ждём"));
            onFxThread(() -> choose(a, "e2 e4"));
            awaitFx(() -> moveCount(b) == 1);
            onFxThread(() -> choose(b, "e7 e5"));
            awaitFx(() -> moveCount(a) == 2);
            onFxThread(() -> press(a, "offer"));
            awaitFx(() -> b.lookup("#accept-draw") != null);
            onFxThread(() -> press(b, "accept-draw"));
            awaitFx(() -> text(a, "network-status").contains("1185") && text(b, "network-status").contains("1215"));
            onFxThread(() -> {
                press(b, "leave-network");
                press(b, "club-logout");
            });
            awaitFx(() -> b.lookup("#club-submit") != null);
            onFxThread(() -> {
                fill(b, "club-nick", "Данияр");
                fill(b, "club-password", "TestPass!123");
                press(b, "club-submit");
            });
            awaitFx(() -> b.lookup("#club-rating") != null);
            onFxThread(() -> assertEquals("1215 Elo", text(b, "club-rating")));
            assertFalse(Files.exists(folder.resolve("guest/club.sqlite")));
            assertEquals(2, new chess.storage.GameRepository(database).history().size());
        } finally {
            onFxThread(() -> {
                windows[1].close();
                windows[0].close();
            });
        }
    }

    @Test
    void mainMenuKeepsPositionAndSettings() throws Exception {
        onFxThread(() -> {
            Path path = folder.resolve("history.sqlite");
            Stage stage = openApp(path);
            try {
                Scene scene = stage.getScene();
                snapshot(scene, "menu");
                assertNull(scene.lookup("#new-game"));
                press(scene, "open-network");
                press(scene, "lan-back");
                press(scene, "open-club");
                press(scene, "club-back");
                press(scene, "open-local");
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#tc-none")).isSelected());
                press(scene, "start-game");
                choose(scene, "e2 e4");
                press(scene, "main-menu");
                press(scene, "open-settings");
                ((javafx.scene.control.CheckBox) scene.lookup("#blue-board")).fire();
                ((javafx.scene.control.CheckBox) scene.lookup("#move-hints")).fire();
                for (String id : java.util.List.of("last-move", "move-animation", "move-sound", "show-captures")) {
                    var box = (javafx.scene.control.CheckBox) scene.lookup("#" + id);
                    if (!id.equals("move-animation")) assertTrue(box.isSelected());
                    if (box.isSelected()) box.fire();
                }
                snapshot(scene, "settings");
                press(scene, "settings-back");
                press(scene, "open-history");
                press(scene, "back-to-game");
                press(scene, "open-local");
                assertEquals(1, moveCount(scene));
                assertTrue(scene.lookup("#e4").getAccessibleText().contains("пешка"));
                assertFalse(scene.lookup("#white-taken").isVisible());
                choose(scene, "d7 d5 e4 d5");
                assertFalse(scene.lookup("#white-lead").isVisible());
                assertEquals(0, scene.lookup("#d5 .piece").getTranslateY());
                snapshot(scene, "blue");
                press(scene, "new-game");
                press(scene, "start-game");
                press(scene, "confirm-replace");
                assertEquals(0, moveCount(scene));
                press(scene, "main-menu");
                ((Button) scene.lookup("#exit-game")).fire();
                assertFalse(stage.isShowing());
            } finally {
                stage.close();
            }
            Stage reopened = openApp(path);
            try {
                press(reopened.getScene(), "open-settings");
                for (String id : java.util.List.of("last-move", "move-animation", "move-sound", "show-captures")) {
                    assertFalse(((javafx.scene.control.CheckBox) reopened.getScene().lookup("#" + id)).isSelected());
                }
                assertTrue(((javafx.scene.control.CheckBox) reopened.getScene().lookup("#blue-board")).isSelected());
                assertFalse(((javafx.scene.control.CheckBox) reopened.getScene().lookup("#move-hints")).isSelected());
            } finally {
                reopened.close();
            }
        });
    }

    private static int moveCount(Scene scene) {
        return ((ListView<?>) scene.lookup("#move-history")).getItems().size();
    }

    private static void awaitFx(BooleanSupplier condition) throws Exception {
        awaitFx(condition, 8);
    }

    private static void awaitFx(BooleanSupplier condition, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        do {
            FutureTask<Boolean> check = new FutureTask<>(condition::getAsBoolean);
            Platform.runLater(check);
            if (check.get(2, TimeUnit.SECONDS)) {
                return;
            }
            Thread.sleep(30);
        } while (System.nanoTime() < deadline);
        fail("Сетевое обновление так и не появилось в окне");
    }

    @Test
    void completeWhiteWinAndResetFromHistory() throws Exception {
        onFxThread(() -> {
            Stage stage = openApp(folder.resolve("история.sqlite"));
            try {
                Scene scene = stage.getScene();
                press(scene, "open-local");
                press(scene, "start-game");
                assertEquals(64, scene.getRoot().lookupAll(".square").size());
                assertTrue(scene.lookup("#a1").getStyleClass().contains("square-dark"));
                assertTrue(scene.lookup("#h1").getStyleClass().contains("square-light"));
                choose(scene, "a1 a3");
                assertTrue(text(scene, "move-feedback").contains("нельзя"));
                choose(scene, "a1");
                assertFalse(text(scene, "move-feedback").isBlank());
                choose(scene, "e2 e4 e7 e5 f1 c4 b8 c6 d1 h5 g8 f6 h5 f7");
                assertEquals("Победа белых", text(scene, "turn-label"));
                choose(scene, "a7 a6");
                ListView<?> history = (ListView<?>) scene.lookup("#move-history");
                assertEquals(7, history.getItems().size());
                assertEquals("4. h5 × f7", history.getItems().getLast());
                press(scene, "open-history");
                TableView<?> table = (TableView<?>) scene.lookup("#game-history");
                assertEquals(1, table.getItems().size());
                assertEquals("Победа белых", table.getColumns().get(1).getCellData(0));
                assertEquals("Без времени", table.getColumns().get(2).getCellData(0));
                assertEquals("Мат", table.getColumns().get(3).getCellData(0));
                assertEquals("Выбери партию, чтобы увидеть остаток времени.", text(scene, "history-details"));
                table.getSelectionModel().select(0);
                assertEquals("Партия без времени.", text(scene, "history-details"));
                press(scene, "back-to-game");
                press(scene, "new-game");
                press(scene, "start-game");
                assertEquals(32, scene.getRoot().lookupAll(".piece").size());
                assertEquals("Ход белых", text(scene, "turn-label"));
                assertEquals(0, moveCount(scene), "новая партия — новая доска");
            } finally {
                stage.close();
            }
        });
    }

    @Test
    void historyShowsMateAndDrawAfterReopeningApp() throws Exception {
        onFxThread(() -> {
            Path database = folder.resolve("history.sqlite");
            Stage first = openApp(database);
            try {
                Scene scene = first.getScene();
                press(scene, "open-local");
                press(scene, "start-game");
                choose(scene, "f2 f3 e7 e5 g2 g4 d8 h4");
                press(scene, "new-game");
                press(scene, "start-game");
                choose(scene, "e2 e4 e7 e5");
                press(scene, "open-history");
                assertEquals(1, ((TableView<?>) scene.lookup("#game-history")).getItems().size());
                press(scene, "back-to-game");
                assertTrue(scene.lookup("#e4").getAccessibleText().contains("пешка"));
                press(scene, "offer");
                press(scene, "confirm");
            } finally {
                first.close();
            }

            Stage restarted = openApp(database);
            try {
                Scene scene = restarted.getScene();
                for (int visit = 0; visit < 2; visit++) {
                    press(scene, "open-history");
                    TableView<?> table = (TableView<?>) scene.lookup("#game-history");
                    assertEquals(2, table.getItems().size());
                    assertEquals("Ничья", table.getColumns().get(1).getCellData(0));
                    assertEquals("Соглашение игроков", table.getColumns().get(3).getCellData(0));
                    assertEquals("Победа чёрных", table.getColumns().get(1).getCellData(1));
                    assertEquals("Мат", table.getColumns().get(3).getCellData(1));
                    assertTrue(table.getColumns().getFirst().getCellData(0).toString()
                            .matches("\\d{2}\\.\\d{2}\\.\\d{4} \\d{2}:\\d{2}:\\d{2}"));
                    press(scene, "back-to-game");
                }
            } finally {
                restarted.close();
            }
        });
    }

    @Test
    void failedSaveCanBeRetriedAfterStartingAnotherGame() throws Exception {
        onFxThread(() -> {
            Path blocked = Files.createFile(folder.resolve("blocked"));
            Stage stage = openApp(blocked.resolve("history.sqlite"));
            try {
                Scene scene = stage.getScene();
                press(scene, "open-local");
                press(scene, "start-game");
                choose(scene, "f2 f3 e7 e5 g2 g4 d8 h4");
                assertEquals("Победа чёрных", text(scene, "turn-label"));
                assertTrue(scene.lookup("#retry-save").getParent().isVisible());
                press(scene, "new-game");
                press(scene, "start-game");
                press(scene, "open-history");
                assertEquals("Не удалось открыть историю партий.", text(scene, "history-placeholder"));
                Files.move(blocked, folder.resolve("blocker"));
                press(scene, "reload-history");
                assertTrue(((TableView<?>) scene.lookup("#game-history")).getItems().isEmpty());
                press(scene, "back-to-game");
                press(scene, "retry-save");
                assertFalse(scene.lookup("#retry-save").getParent().isVisible());
                press(scene, "open-history");
                TableView<?> table = (TableView<?>) scene.lookup("#game-history");
                assertEquals(1, table.getItems().size());
                assertEquals("Мат", table.getColumns().get(3).getCellData(0));
            } finally {
                stage.close();
            }
        });
    }

    @Test
    void agreementResignationRestartAndCaptureHistory() throws Exception {
        onFxThread(() -> {
            Game game = new Game();
            Scene scene = scene(game);
            assertTrue(scene.lookup("#offer").isDisabled());
            choose(scene, "e2 e4 e7 e5 g1 f3 b8 c6 f3 e5");
            ListView<?> history = (ListView<?>) scene.lookup("#move-history");
            assertEquals("3. f3 × e5", history.getItems().getLast());
            press(scene, "offer");
            press(scene, "cancel");
            assertFalse(game.finished());
            press(scene, "offer");
            assertTrue(text(scene, "question").contains("Белые"));
            press(scene, "confirm");
            assertEquals(EndReason.AGREEMENT, game.reason());
            assertEquals("Ничья", text(scene, "turn-label"));
            assertNull(scene.lookup("#resign"));
            press(scene, "new-game");
            assertEquals("Ход белых", text(scene, "turn-label"));
            assertTrue(history.getItems().isEmpty());
            assertEquals(32, scene.getRoot().lookupAll(".piece").size());
            choose(scene, "e2 e4");
            press(scene, "new-game");
            press(scene, "cancel");
            assertEquals(1, game.moves().size());
            press(scene, "resign");
            press(scene, "confirm");
            assertEquals("Победа белых", text(scene, "turn-label"));
            assertTrue(text(scene, "move-feedback").contains("сдались"));
        });
    }

    @Test
    void chooseCurrentOrIntendedDrawWithoutMoving() throws Exception {
        onFxThread(() -> {
            Game game = new Game();
            Scene scene = scene(game);
            assertNull(scene.lookup("#claim"));
            choose(scene, "g1 f3 g8 f6 f3 g1 f6 g8 g1 f3 g8 f6 f3 g1");
            press(scene, "claim");
            ComboBox<?> options = (ComboBox<?>) scene.lookup("#claim-choices");
            assertEquals("Перед ходом f6 → g8", options.getValue());
            press(scene, "confirm");
            assertEquals(EndReason.THREEFOLD_REPETITION, game.reason());
            assertEquals(7, game.moves().size());
            assertTrue(scene.lookup("#f6").getAccessibleText().contains("конь"));
            assertTrue(text(scene, "move-feedback").contains("повторению"));
            Scene clock = scene(DrawRulesTest.clock("7k/8/8/8/8/8/8/KR6", 100));
            press(clock, "claim");
            assertTrue(((ComboBox<?>) clock.lookup("#claim-choices")).getValue().toString().contains("50"));
            press(clock, "confirm");
            assertTrue(text(clock, "move-feedback").contains("50"));
            Scene bare = scene(game("7k/8/8/8/8/8/8/K7", Piece.Color.WHITE));
            assertTrue(text(bare, "move-feedback").contains("невозможен"));
        });
    }

    @Test
    void specialMovesUpdateEveryAffectedSquareAndHistory() throws Exception {
        onFxThread(() -> {
            Scene castle = scene(new Game(new Position(Plays.board("k7/8/8/8/8/8/8/4K2R"),
                    Piece.Color.WHITE, CastlingRights.ALL, null)));
            choose(castle, "e1 g1");
            assertEquals("h1", castle.lookup("#h1").getAccessibleText());
            assertTrue(castle.lookup("#f1").getAccessibleText().contains("ладья"));
            assertTrue(((ListView<?>) castle.lookup("#move-history")).getItems().getFirst().toString().contains("O-O"));
            Scene capture = scene(new Game());
            choose(capture, "e2 e4 a7 a6 e4 e5 d7 d5 e5 d6");
            assertEquals("+1", text(capture, "white-lead"));
            assertEquals(1, capture.getRoot().lookupAll("#white-taken .trophy").size());
            assertEquals("d5", capture.lookup("#d5").getAccessibleText());
            assertTrue(capture.lookup("#d6").getAccessibleText().contains("пешка"));
            Game game = game("1r5k/P7/8/8/8/8/8/6K1", Piece.Color.WHITE);
            Scene promotion = scene(game);
            choose(promotion, "a7 b8");
            assertTrue(game.moves().isEmpty());
            Button knight = (Button) promotion.lookup("#promote-KNIGHT");
            assertTrue(knight.getParent().isVisible());
            knight.fire();
            assertEquals("+3", text(promotion, "white-lead"));
            assertEquals(1, promotion.getRoot().lookupAll("#white-taken .trophy").size());
            assertTrue(promotion.lookup("#b8").getAccessibleText().contains("конь"));
            assertFalse(knight.getParent().isVisible());
            assertEquals(1, game.moves().size());
        });
    }

    private static void drag(Scene scene, String from, String to) {
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        var cell = scene.lookup("#" + from);
        var start = cell.localToScene(32, 32);
        var end = to == null ? new javafx.geometry.Point2D(-10, -10)
                : scene.lookup("#" + to).localToScene(32, 32);
        for (var type : java.util.List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_DRAGGED,
                MouseEvent.MOUSE_RELEASED)) {
            var point = type == MouseEvent.MOUSE_PRESSED ? start : end;
            cell.fireEvent(new MouseEvent(type, point.getX(), point.getY(), 0, 0, MouseButton.PRIMARY,
                    1, false, false, false, false, type != MouseEvent.MOUSE_RELEASED,
                    false, false, false, false, false, null));
        }
    }

    @Test
    void oldSettingsAndScaledBoardKeepMouseAndKeyboardWorking() throws Exception {
        Path old = folder.resolve("settings.properties");
        Files.writeString(old, "blue=false\nhints=false\n");
        onFxThread(() -> {
            Stage stage = openApp(folder.resolve("profile.sqlite"));
            try {
                Scene s = stage.getScene();
                press(s, "open-settings");
                assertFalse(((javafx.scene.control.CheckBox) s.lookup("#move-hints")).isSelected());
                assertTrue(((javafx.scene.control.CheckBox) s.lookup("#last-move")).isSelected());
                ((javafx.scene.control.CheckBox) s.lookup("#move-hints")).fire();
                snapshot(s, "controls");
                press(s, "settings-back");
                press(s, "open-local");
                press(s, "start-game");
                var root = s.lookup(".board-window");
                double scale = root.getScaleX();
                root.setScaleX(0.8);
                root.setScaleY(0.8);
                drag(s, "e2", "e4");
                drag(s, "d7", "d5");
                drag(s, "e4", "d5");
                assertEquals("+1", text(s, "white-lead"));
                assertEquals(3, moveCount(s));
                root.setScaleX(scale);
                root.setScaleY(scale);
                choose(s, "d8");
                s.getRoot().layout();
                snapshot(s, "preview");
            } finally {
                stage.close();
            }
        });
    }

    @Test
    void clubWaitsForConfirmationAndDoesNotReplayEffects() throws Exception {
        onFxThread(() -> {
            var rated = new chess.ui.RatedBoard();
            var s = new Scene(rated.view, 904, 652);
            drag(s, "e2", "e4");
            assertEquals(1, rated.requests.size());
            assertEquals("MOVE e2 e4 -", rated.request(0));
            assertTrue(rated.sounds.isEmpty());
            assertEquals(0, moveCount(s));
            assertFalse(marked(s, "e4", "last-move"));
            rated.confirm("WHITE MOVE e2 e4 -");
            assertTrue(marked(s, "e4", "last-move"));
            assertEquals(0, s.lookup("#e4 .piece").getTranslateY());
            rated.refresh();
            assertEquals(1, rated.sounds.size());
            rated.confirm("BLACK MOVE d7 d5 -");
            assertEquals(1, rated.sounds.size());
            assertNotEquals(0, s.lookup("#d5 .piece").getTranslateY());
            choose(s, "e4 d5");
            assertEquals(2, rated.sounds.size());
            rated.confirm("WHITE MOVE e4 d5 -");
            assertEquals(2, rated.sounds.size());
            assertNotNull(s.lookup("#d5 .captured"));
            choose(s, "a1");
            assertNull(s.lookup("#d5 .captured"));
            assertEquals(3, rated.sounds.size());
            assertNotNull(rated.sounds.getLast().captured());
            rated.mute();
            rated.confirm("BLACK MOVE d8 d5 -");
            assertEquals(3, rated.sounds.size());
            assertEquals(4, moveCount(s));
        });
    }

    @Test
    void captureKeepsOtherPiecesAndChecksForDeadPosition() throws Exception {
        Game endgame = game("7k/8/8/8/8/8/r7/K7", Piece.Color.WHITE);
        Scene[] scene = new Scene[1];
        onFxThread(() -> {
            scene[0] = scene(endgame);
            var untouched = scene[0].lookup("#h8 .piece");
            choose(scene[0], "a1 a2");
            assertSame(untouched, scene[0].lookup("#h8 .piece"));
        });
        awaitFx(() -> text(scene[0], "turn-label").equals("Ничья"));
        onFxThread(() -> {
            assertEquals(EndReason.DEAD_POSITION, endgame.reason());
            assertEquals(1, endgame.moves().size());
            press(scene[0], "new-game");
            assertNull(scene[0].lookup(".captured"));
            assertEquals("Ход белых", text(scene[0], "turn-label"));
        });
    }

    @Test
    void landingPlaysOnceAndClearsTheCapturedPiece() throws Exception {
        var rated = new chess.ui.RatedBoard[1];
        Scene[] scenes = new Scene[1];
        onFxThread(() -> {
            var board = new chess.ui.RatedBoard();
            rated[0] = board;
            Scene s = new Scene(board.view, 904, 652);
            scenes[0] = s;
            drag(s, "e2", "e4");
            board.confirm("WHITE MOVE e2 e4 -");
            board.confirm("BLACK MOVE d7 d5 -");
            choose(s, "e4 d5");
            board.confirm("WHITE MOVE e4 d5 -");
            assertEquals(2, board.sounds.size());
            assertNotNull(s.lookup(".captured"));
        });
        awaitFx(() -> scenes[0].lookup(".captured") == null);
        onFxThread(() -> {
            assertEquals(3, rated[0].sounds.size());
            assertEquals(0, scenes[0].lookup("#d5 .piece").getTranslateY());
            rated[0].refresh();
            assertEquals(3, rated[0].sounds.size());
        });
    }

    @Test
    void animateOnceAndStopOnRestart() throws Exception {
        onFxThread(() -> {
            Scene s = scene(new Game());
            choose(s, "e2 e4");
            assertEquals(128, s.lookup("#e4 .piece").getTranslateY(), 0.1);
            drag(s, "e7", "e5");
            assertEquals(0, s.lookup("#e5 .piece").getTranslateY());
            choose(s, "g1 f3");
            press(s, "new-game");
            press(s, "confirm");
            assertTrue(s.getRoot().lookupAll(".piece").stream()
                    .allMatch(node -> node.getTranslateX() == 0 && node.getTranslateY() == 0));
            Scene castle = scene(new Game(new Position(Plays.board("k7/8/8/8/8/8/8/4K2R"),
                    Piece.Color.WHITE, CastlingRights.ALL, null)));
            choose(castle, "e1 g1");
            assertEquals(-128, castle.lookup("#g1 .piece").getTranslateX(), 0.1);
            assertEquals(128, castle.lookup("#f1 .piece").getTranslateX(), 0.1);
        });
    }

    @Test
    void draggingFarOutsideDoesNotMoveTheBoardOrPlayAnEdgeMove() throws Exception {
        onFxThread(() -> {
            Stage stage = openApp(folder.resolve("edge.sqlite"));
            try {
                Scene s = stage.getScene();
                press(s, "open-local");
                press(s, "start-game");
                var cell = s.lookup("#a2");
                var origin = cell.localToScene(32, 32);
                var outside = s.lookup("#a4").localToScene(-2000, 32);
                for (var type : java.util.List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_DRAGGED,
                        MouseEvent.MOUSE_RELEASED)) {
                    var p = type == MouseEvent.MOUSE_PRESSED ? origin : outside;
                    cell.fireEvent(new MouseEvent(type, p.getX(), p.getY(), 0, 0, MouseButton.PRIMARY,
                            1, false, false, false, false, type != MouseEvent.MOUSE_RELEASED,
                            false, false, false, false, false, null));
                    s.getRoot().applyCss();
                    s.getRoot().layout();
                    assertEquals(origin, cell.localToScene(32, 32));
                    if (type == MouseEvent.MOUSE_DRAGGED) {
                        assertEquals(-32, s.lookup("#a2 .piece").getTranslateX(), 0.1);
                        assertFalse(marked(s, "a4", "drop-target"));
                    }
                }
                assertEquals(0, moveCount(s));
                drag(s, "a2", "a4");
                assertEquals(1, moveCount(s));
            } finally {
                stage.close();
            }
        });
    }

    @Test
    void dragRespectsTurnAndPositionAndCanBeCancelled() throws Exception {
        onFxThread(() -> {
            Scene s = scene(new Game());
            drag(s, "e7", "e5");
            drag(s, "e2", null);
            drag(s, "e2", "e5");
            assertEquals(0, moveCount(s));
            drag(s, "e2", "e4");
            assertEquals(1, moveCount(s));
            assertTrue(marked(s, "e4", "last-move"));
            drag(s, "d7", "d5");
            drag(s, "e4", "d5");
            assertEquals("+1", text(s, "white-lead"));
            assertEquals(3, moveCount(s));
            Scene promotion = scene(game("1r5k/P7/8/8/8/8/8/6K1", Piece.Color.WHITE));
            drag(promotion, "a7", "b8");
            assertEquals(0, moveCount(promotion));
            press(promotion, "promote-QUEEN");
            assertEquals("+9", text(promotion, "white-lead"));
        });
    }

    private static boolean marked(Scene scene, String square, String state) {
        return scene.lookup("#" + square).getPseudoClassStates().contains(PseudoClass.getPseudoClass(state));
    }

    @Test
    void capturedPiecesAndMaterialReset() throws Exception {
        onFxThread(() -> {
            Scene s = scene(new Game());
            choose(s, "e2 e4 d7 d5 e4 d5");
            assertEquals("+1", text(s, "white-lead"));
            choose(s, "d8 d5");
            assertEquals("", text(s, "white-lead"));
            assertEquals("", text(s, "black-lead"));
            assertEquals(2, s.getRoot().lookupAll(".trophy").size());
            choose(s, "b1 c3");
            choose(s, "d5");
            snapshot(s, "balance");
            press(s, "new-game");
            press(s, "confirm");
            assertTrue(s.getRoot().lookupAll(".trophy").isEmpty());
        });
    }

    @Test
    void lastMoveSurvivesSelectionAndShowsLegalCaptures() throws Exception {
        onFxThread(() -> {
            Scene s = scene(new Game());
            choose(s, "e2");
            assertNotNull(s.lookup("#e4 .move-dot"));
            choose(s, "e4 d7 d5 e4");
            assertNotNull(s.lookup("#d5 .capture-ring"));
            assertFalse(marked(s, "e2", "last-move"));
            assertTrue(marked(s, "d5", "last-move"));
            assertTrue(marked(s, "d7", "last-move"));
            choose(s, "d5");
            assertTrue(marked(s, "e4", "last-move"));
            assertFalse(marked(s, "d7", "last-move"));
            press(s, "new-game");
            press(s, "confirm");
            assertTrue(s.getRoot().lookupAll(".square:last-move").isEmpty());
        });
    }

    @Test
    void showCheckMateAndStalemate() throws Exception {
        onFxThread(() -> {
            Scene scene = scene(new Game());
            choose(scene, "f2");
            assertTrue(scene.lookup("#f3").getPseudoClassStates().contains(PseudoClass.getPseudoClass("legal")));
            choose(scene, "f3 e7 e5 g2 g4 d8 h4 a2 a3");
            assertEquals("Победа чёрных", text(scene, "turn-label"));
            assertTrue(text(scene, "move-feedback").contains("Мат"));
            assertEquals(4, ((ListView<?>) scene.lookup("#move-history")).getItems().size());
            assertTrue(scene.lookup("#e1").getPseudoClassStates().contains(PseudoClass.getPseudoClass("check")));
            Scene stalemate = scene(game("k7/8/1QK5/8/8/8/8/8", Piece.Color.BLACK));
            assertEquals("Ничья", text(stalemate, "turn-label"));
            assertTrue(text(stalemate, "move-feedback").contains("Пат"));
            Scene check = scene(game("k3r3/8/8/8/8/8/3B4/4K3", Piece.Color.WHITE));
            assertTrue(text(check, "turn-label").contains("Шах"));
            choose(check, "d2 e3");
            assertEquals("Ход чёрных", text(check, "turn-label"));
        });
    }

    private static void toggle(Scene scene, String id) {
        var button = (javafx.scene.control.ToggleButton) scene.lookup("#" + id);
        assertNotNull(button, id);
        button.fire();
        scene.getRoot().applyCss();
        scene.getRoot().layout();
    }

    private static boolean shown(Scene scene, String id) {
        var node = scene.lookup("#" + id);
        if (node == null) return false;
        for (var current = node; current != null; current = current.getParent()) {
            if (!current.isVisible()) return false;
        }
        return true;
    }

    @Test
    void setupScreenStartsTimedGameAndKeepsItPausedFromMenu() throws Exception {
        Path database = folder.resolve("setup/history.sqlite");
        onFxThread(() -> {
            Stage stage = openApp(database);
            try {
                Scene scene = stage.getScene();
                press(scene, "open-local");
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#tc-none")).isSelected());
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#color-WHITE")).isSelected());
                assertEquals("Без времени", text(scene, "setup-summary-title"));
                toggle(scene, "tc-3-2");
                assertEquals("Блиц · 3+2", text(scene, "setup-summary-title"));
                assertTrue(text(scene, "setup-summary").contains("3 минуты каждому, ещё 2 секунды"));
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#tc-3-2")).getText().startsWith("✓"));
                toggle(scene, "tc-3-2");
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#tc-3-2")).isSelected(), "выбор не снимается");
                toggle(scene, "color-BLACK");
                assertTrue(text(scene, "setup-summary").contains("Снизу чёрные"));
                snapshot(scene, "setup");
                press(scene, "start-game");

                assertEquals("Блиц 3+2 · За одним ПК", text(scene, "game-mode"));
                assertEquals("03:00", text(scene, "white-clock-text"));
                assertEquals("03:00", text(scene, "black-clock-text"));
                assertTrue(scene.lookup("#white-clock").getPseudoClassStates().contains(PseudoClass.getPseudoClass("active")));
                assertTrue(scene.lookup("#a1").localToScene(0, 0).getY() < scene.lookup("#h8").localToScene(0, 0).getY(),
                        "чёрные снизу");
                choose(scene, "e2 e4");
                assertEquals(1, moveCount(scene));
                press(scene, "main-menu");
                assertEquals("Продолжить партию на этом ПК", ((Button) scene.lookup("#open-local")).getText());
                assertTrue(scene.lookup("#new-local").isVisible());
                press(scene, "new-local");
                press(scene, "start-game");
                assertNotNull(scene.lookup("#confirm-replace"));
                press(scene, "cancel-replace");
                press(scene, "setup-back");
                press(scene, "open-local");
                assertTrue(shown(scene, "pause-title"), "после возврата ждём «Продолжить»");
                choose(scene, "e7 e5");
                assertEquals(1, moveCount(scene), "на паузе ввод закрыт");
                snapshot(scene, "pause");
                press(scene, "resume");
                assertFalse(shown(scene, "pause-title"));
                choose(scene, "e7 e5");
                assertEquals(2, moveCount(scene));
                press(scene, "open-history");
                press(scene, "back-to-game");
                assertTrue(shown(scene, "pause-title"), "история ставит локальную партию на паузу");
                press(scene, "resume");
                press(scene, "pause");
                assertTrue(shown(scene, "pause-title"));
                press(scene, "resume");
            } finally {
                stage.close();
            }
            Stage again = openApp(database);
            try {
                Scene scene = again.getScene();
                press(scene, "open-local");
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#tc-3-2")).isSelected(), "выбор запомнился");
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#color-BLACK")).isSelected());
            } finally {
                again.close();
            }
        });
    }

    @Test
    void customTimeShowsErrorsNextToFieldsAndKeepsValues() throws Exception {
        onFxThread(() -> {
            Stage stage = openApp(folder.resolve("custom/history.sqlite"));
            try {
                Scene scene = stage.getScene();
                press(scene, "open-local");
                toggle(scene, "tc-custom");
                assertTrue(shown(scene, "custom-time"));
                fill(scene, "custom-minutes", "180");
                fill(scene, "custom-seconds", "1");
                fill(scene, "custom-increment", "61");
                press(scene, "start-game");
                assertFalse(text(scene, "custom-minutes-error").isEmpty());
                assertFalse(text(scene, "custom-increment-error").isEmpty());
                assertTrue(text(scene, "custom-seconds-error").isEmpty());
                assertNull(scene.lookup("#move-history"), "партия не началась");
                assertEquals("1", ((TextField) scene.lookup("#custom-seconds")).getText(), "значения сохранены");
                fill(scene, "custom-seconds", "abc");
                fill(scene, "custom-increment", "60");
                press(scene, "start-game");
                assertTrue(text(scene, "custom-seconds-error").contains("целое число"));
                assertTrue(text(scene, "custom-increment-error").isEmpty());
                fill(scene, "custom-minutes", "0");
                fill(scene, "custom-seconds", "9");
                press(scene, "start-game");
                assertFalse(text(scene, "custom-minutes-error").isEmpty());
                fill(scene, "custom-seconds", "10");
                assertEquals("Рапид · 0:10+60", text(scene, "setup-summary-title"));
                press(scene, "start-game");
                assertEquals("00:10", text(scene, "white-clock-text"));
                press(scene, "new-game");
                assertTrue(((javafx.scene.control.ToggleButton) scene.lookup("#tc-custom")).isSelected());
                fill(scene, "custom-minutes", "180");
                fill(scene, "custom-seconds", "0");
                press(scene, "start-game");
                press(scene, "confirm-replace");
                assertEquals("3:00:00", text(scene, "white-clock-text"));
                press(scene, "new-game");
                scene.lookup("#custom-minutes").fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "",
                        KeyCode.ESCAPE, false, false, false, false));
                assertTrue(shown(scene, "pause-title"), "Esc возвращает к партии без старта");
            } finally {
                stage.close();
            }
        });
    }

    @Test
    void clockWarnsOncePausesExactlyAndFlagsWithoutInput() throws Exception {
        onFxThread(() -> {
            var board = new chess.ui.ClockBoard(new TimeControl(12_000, 5_000), Piece.Color.WHITE);
            Scene s = board.scene();
            board.begin();
            assertEquals("00:12", text(s, "white-clock-text"));
            assertEquals(0, board.warnings);
            board.ms(2_500);
            board.refresh();
            assertEquals("00:09,5", text(s, "white-clock-text"));
            assertTrue(s.lookup("#white-clock").getPseudoClassStates().contains(PseudoClass.getPseudoClass("low")));
            assertEquals(1, board.warnings);
            double width = s.lookup("#white-clock").getLayoutBounds().getWidth();
            double square = s.lookup("#e2").localToScene(0, 0).getX();
            board.ms(100);
            board.refresh();
            assertEquals(1, board.warnings, "один сигнал на игрока");
            choose(s, "e2 e4");
            assertEquals("00:15", text(s, "white-clock-text"), "9,4 + 5 = 14,4 с, округление вверх");
            assertFalse(s.lookup("#white-clock").getPseudoClassStates().contains(PseudoClass.getPseudoClass("low")));
            board.ms(2_100);
            board.refresh();
            assertEquals("00:09,9", text(s, "black-clock-text"));
            assertEquals(2, board.warnings);
            snapshot(s, "low-time");
            choose(s, "e7 e5");
            board.ms(4_500);
            board.refresh();
            assertEquals("00:09,9", text(s, "white-clock-text"));
            assertEquals(2, board.warnings, "повторный переход к 10 секундам после прибавки не звучит");
            choose(s, "g1 f3");
            assertEquals(width, s.lookup("#white-clock").getLayoutBounds().getWidth(), 0.01);
            assertEquals(square, s.lookup("#e2").localToScene(0, 0).getX(), 0.01, "цифры не двигают доску");
            board.pause();
            board.ms(60_000);
            board.refresh();
            assertEquals("00:15", text(s, "black-clock-text"), "на паузе остаток 14,9 с не меняется");
            press(s, "resume");
            assertEquals(2, board.warnings, "пауза не повторяет сигнал");
            var cell = s.lookup("#d7");
            var from = cell.localToScene(32, 32);
            var to = s.lookup("#d5").localToScene(32, 32);
            for (var type : java.util.List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_DRAGGED)) {
                var point = type == MouseEvent.MOUSE_PRESSED ? from : to;
                cell.fireEvent(new MouseEvent(type, point.getX(), point.getY(), 0, 0, MouseButton.PRIMARY, 1,
                        false, false, false, false, true, false, false, false, false, false, null));
            }
            assertNotEquals(0, s.lookup("#d7 .piece").getTranslateY(), "фигура в руке");
            board.ms(14_900);
            board.refresh();
            assertEquals(0, s.lookup("#d7 .piece").getTranslateY(), "при итоге перенос отменён");
            assertEquals("Победа белых", text(s, "turn-label"));
            assertTrue(text(s, "move-feedback").contains("У чёрных закончилось время"));
            assertEquals("00:00,0", text(s, "black-clock-text"));
            assertEquals(1, board.results.size());
            assertEquals(EndReason.TIMEOUT, board.results.getFirst().reason());
            assertEquals(0, board.results.getFirst().blackLeftMillis());
            board.ms(5_000);
            board.refresh();
            assertEquals(1, board.results.size(), "одно завершение");
            assertNotNull(s.lookup("#rematch"));

            var quiet = new chess.ui.ClockBoard(new TimeControl(10_000, 0), Piece.Color.WHITE);
            quiet.mute();
            Scene q = quiet.scene();
            quiet.begin();
            assertTrue(q.lookup("#white-clock").getPseudoClassStates().contains(PseudoClass.getPseudoClass("low")),
                    "старт с 10 секундами сразу показывает предупреждение");
            assertEquals(0, quiet.warnings, "без звука остаётся только визуальный сигнал");
        });
    }

    @Test
    void timeoutClosesPromotionChoiceAndKeepsPosition() throws Exception {
        onFxThread(() -> {
            var board = new chess.ui.ClockBoard(game("8/P6k/8/8/8/8/8/K7", Piece.Color.WHITE),
                    new TimeControl(10_000, 0), Piece.Color.WHITE);
            Scene s = board.scene();
            board.begin();
            choose(s, "a7 a8");
            assertTrue(s.lookup("#promote-QUEEN").getParent().isVisible());
            board.ms(10_000);
            board.refresh();
            assertFalse(s.lookup("#promote-QUEEN").getParent().isVisible());
            assertEquals(EndReason.TIMEOUT_NO_MATE, board.match.game.reason());
            assertEquals("Ничья", text(s, "turn-label"));
            assertTrue(board.match.game.moves().isEmpty());
            assertTrue(s.lookup("#a7").getAccessibleText().contains("пешка"));
        });
    }

    @Test
    void rematchSwapsSidesAndKeepsTheControl() throws Exception {
        onFxThread(() -> {
            Stage stage = openApp(folder.resolve("rematch/history.sqlite"));
            try {
                Scene scene = stage.getScene();
                press(scene, "open-local");
                toggle(scene, "tc-1-0");
                press(scene, "start-game");
                assertTrue(scene.lookup("#a1").localToScene(0, 0).getY() > scene.lookup("#h8").localToScene(0, 0).getY());
                press(scene, "resign");
                press(scene, "confirm");
                assertEquals("Победа чёрных", text(scene, "turn-label"));
                snapshot(scene, "result");
                press(scene, "rematch");
                assertEquals("Пуля 1+0 · За одним ПК", text(scene, "game-mode"));
                assertEquals("01:00", text(scene, "white-clock-text"));
                assertEquals(0, moveCount(scene));
                assertTrue(scene.lookup("#a1").localToScene(0, 0).getY() < scene.lookup("#h8").localToScene(0, 0).getY(),
                        "после реванша снизу чёрные");
                press(scene, "resign");
                press(scene, "confirm");
                press(scene, "rematch");
                assertTrue(scene.lookup("#a1").localToScene(0, 0).getY() > scene.lookup("#h8").localToScene(0, 0).getY());
                assertEquals(2, new chess.storage.GameRepository(folder.resolve("rematch/history.sqlite")).history().size());
                press(scene, "open-history");
                TableView<?> table = (TableView<?>) scene.lookup("#game-history");
                assertEquals("1+0", table.getColumns().get(2).getCellData(0));
                table.getSelectionModel().select(0);
                assertTrue(text(scene, "history-details").startsWith("Контроль 1+0 · осталось у белых"));
                snapshot(scene, "history");
            } finally {
                stage.close();
            }
        });
    }

    @Test
    void crowdedPlayerBarKeepsClockVisible() throws Exception {
        onFxThread(() -> {
            var moves = new java.util.ArrayList<Move>();
            Piece.Type[] types = {Piece.Type.PAWN, Piece.Type.PAWN, Piece.Type.PAWN, Piece.Type.PAWN,
                    Piece.Type.PAWN, Piece.Type.PAWN, Piece.Type.PAWN, Piece.Type.PAWN, Piece.Type.KNIGHT,
                    Piece.Type.KNIGHT, Piece.Type.BISHOP, Piece.Type.BISHOP, Piece.Type.ROOK, Piece.Type.ROOK,
                    Piece.Type.QUEEN};
            for (Piece.Type type : types) {
                moves.add(new Move(Square.fromAddress("a1"), Square.fromAddress("a2"),
                        new Piece(Piece.Color.WHITE, Piece.Type.QUEEN), new Piece(Piece.Color.BLACK, type)));
            }
            var bar = chess.ui.ClockBoard.crowdedBar("ЩЩЩЩЩЩЩЩЩЩЩЩЩЩЩЩ", "1216", moves, 39, 3_900_000_000_000L);
            var clock = bar.lookup("#white-clock");
            var name = (Label) bar.lookup("#white-name");
            assertTrue(bar.getWidth() <= 512.5, "полоса не шире доски: " + bar.getWidth());
            assertTrue(clock.getBoundsInParent().getMaxX() <= bar.getWidth() + 0.5, "часы видны целиком");
            assertEquals(140, clock.getLayoutBounds().getWidth(), 0.5);
            assertTrue(name.getWidth() < name.prefWidth(-1), "длинный ник сокращён");
            assertTrue(bar.lookupAll(".trophy-count").stream().anyMatch(n -> ((Label) n).getText().equals("×8")));
            assertEquals("+39", ((Label) bar.lookup("#white-lead")).getText());
            assertTrue(((Label) bar.lookup("#white-clock-text")).getText().equals("1:05:00"));
        });
    }
}
