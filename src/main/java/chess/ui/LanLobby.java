package chess.ui;

import chess.net.InviteCode;
import chess.net.LanLink;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Экран входа по коду и ожидания второго игрока. */
final class LanLobby extends StackPane {
    private final VBox panel = new VBox(12);
    private final Consumer<LanGame> startGame;
    private final Runnable updateGame;
    private final Runnable back;
    private LanLink link;
    private LanGame game;
    private int attempt;

    LanLobby(Consumer<LanGame> startGame, Runnable updateGame, Runnable back) {
        this.startGame = startGame;
        this.updateGame = updateGame;
        this.back = back;
        panel.setMaxSize(430, USE_PREF_SIZE);
        panel.setPadding(new Insets(28));
        panel.setAlignment(Pos.CENTER_LEFT);
        panel.getStyleClass().add("lan-panel");
        getChildren().add(panel);
    }

    void showMenu() {
        showMenu("", "");
    }

    private void showMenu(String previousCode, String error) {
        TextField code = codeField("join-code");
        code.setPromptText("Код партии");
        code.setText(previousCode);
        Label feedback = hint(error);
        feedback.setId("lan-feedback");
        feedback.setVisible(!error.isEmpty());
        feedback.managedProperty().bind(feedback.visibleProperty());
        Runnable join = () -> {
            InviteCode invite;
            try {
                invite = InviteCode.parse(code.getText());
            } catch (IllegalArgumentException invalid) {
                feedback.setText("Введи или вставь полный код из окна друга.");
                feedback.setVisible(true);
                code.requestFocus();
                return;
            }
            connect(invite, code.getText());
        };

        Button paste = button("paste-code", "Вставить", false, () -> {
            String value = Clipboard.getSystemClipboard().getString();
            if (value != null) {
                code.setText(value.strip());
            }
        });
        code.setOnAction(event -> join.run());
        setPage("Игра по сети", hint("Откройте игру в одной сети Wi-Fi или в двух окнах на одном ПК."),
                button("host-game", "Создать партию", true, this::host), new Separator(),
                new HBox(7, code, paste), button("join-game", "Подключиться", false, join), feedback,
                button("lan-back", "В главное меню", false, back));
    }

    private void host() {
        List<InviteCode.Address> addresses;
        try {
            addresses = InviteCode.localAddresses();
        } catch (IOException failed) {
            showMenu("", "Не удалось создать партию. Попробуй ещё раз.");
            return;
        }

        TextField code = codeField("host-code");
        code.setEditable(false);
        Label feedback = hint("Ждём подключения друга…");
        feedback.setId("lan-feedback");
        Button copy = button("copy-code", "Копировать код", true, () -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(code.getText());
            boolean copied = Clipboard.getSystemClipboard().setContent(content);
            feedback.setText(copied ? "Код скопирован. Ждём друга…" : "Выдели код и скопируй через Ctrl+C.");
        });
        ComboBox<InviteCode.Address> adapter = new ComboBox<>();
        adapter.setId("lan-adapter");
        adapter.setAccessibleText("Сетевой адрес");
        adapter.setMaxWidth(Double.MAX_VALUE);
        adapter.getItems().addAll(addresses);
        adapter.valueProperty().addListener((value, oldAddress, address) -> {
            close();
            try {
                link = LanLink.host(address.ip(), Platform::runLater, listener(true, ""));
                code.setText(link.invite().encode());
                copy.setDisable(false);
                feedback.setText("Ждём подключения друга…");
            } catch (IOException failed) {
                code.clear();
                copy.setDisable(true);
                feedback.setText("Не удалось открыть выбранный адрес. Выбери другой или создай партию заново.");
            }
        });
        adapter.getSelectionModel().selectLast();
        setPage("Код партии", hint("Во втором окне нажми «Игра по сети» и вставь этот код."));
        if (addresses.size() > 1) {
            Label where = hint("Где играет друг");
            where.setLabelFor(adapter);
            panel.getChildren().addAll(where, adapter);
        }
        panel.getChildren().addAll(new HBox(7, code, copy), feedback, button("lan-cancel", "Отменить", false, () -> {
            close();
            showMenu();
        }));
    }

    private void connect(InviteCode invite, String code) {
        link = LanLink.join(invite, Platform::runLater, listener(false, code));
        setPage("Подключаемся…", button("lan-cancel", "Отменить", false, () -> {
            close();
            showMenu(code, "");
        }));
    }

    private LanLink.Listener listener(boolean host, String code) {
        int current = ++attempt;
        return new LanLink.Listener() {
            @Override
            public void connected(UUID id) {
                if (current == attempt) {
                    game = new LanGame(link, id, host);
                    startGame.accept(game);
                }
            }

            @Override
            public void received(String message) {
                if (current == attempt && game != null) {
                    game.receive(message);
                    updateGame.run();
                }
            }

            @Override
            public void disconnected() {
                if (current != attempt) {
                    return;
                }
                if (game == null) {
                    close();
                    showMenu(code, host ? "Партия закрылась. Создай её снова."
                            : "Не удалось подключиться. Проверь код и убедись, что друг ждёт подключения.");
                } else {
                    game.disconnect();
                    updateGame.run();
                }
            }
        };
    }

    void close() {
        ++attempt;
        if (link != null) {
            link.close();
            link = null;
        }
        game = null;
    }

    private void setPage(String heading, Node... content) {
        Label title = new Label(heading);
        title.getStyleClass().add("archive-title");
        panel.getChildren().setAll(title);
        panel.getChildren().addAll(content);
    }

    private static Label hint(String description) {
        Label label = new Label(description);
        label.getStyleClass().add("move-feedback");
        label.setWrapText(true);
        return label;
    }

    private static TextField codeField(String id) {
        TextField field = new TextField();
        field.setId(id);
        field.setAccessibleText("Код партии");
        field.getStyleClass().add("lan-code");
        HBox.setHgrow(field, Priority.ALWAYS);
        return field;
    }

    private static Button button(String id, String caption, boolean primary, Runnable action) {
        Button button = new Button(caption);
        button.setId(id);
        if (primary) {
            button.getStyleClass().add("primary");
        }
        button.setOnAction(event -> action.run());
        return button;
    }
}
