package chess.ui;

import chess.game.ColorChoice;
import chess.game.TimeControl;
import chess.game.TimeSource;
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
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Игра по сети без рейтинга. Создатель выбирает время и свой цвет до получения кода,
 * гость после ввода кода видит эти условия и принимает их или отказывается.
 */
final class LanLobby extends StackPane {
    private final VBox panel = new VBox(12);
    private final GameSetupView setup = new GameSetupView();
    private final Consumer<LanGame> startGame;
    private final Runnable updateGame;
    private final Runnable back;
    private final Supplier<GameSetupView.Choice> lastChoice;
    private final Consumer<GameSetupView.Choice> remember;
    private LanLink link;
    private LanSession session;
    private GameSetupView.Choice choice;

    LanLobby(Consumer<LanGame> startGame, Runnable updateGame, Runnable back,
             Supplier<GameSetupView.Choice> lastChoice, Consumer<GameSetupView.Choice> remember) {
        this.startGame = startGame;
        this.updateGame = updateGame;
        this.back = back;
        this.lastChoice = lastChoice;
        this.remember = remember;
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
        getChildren().setAll(panel);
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
            } catch (InviteCode.OtherVersion other) {
                feedback.setText("Этот код из другой версии игры. " + other.getMessage());
                feedback.setVisible(true);
                code.requestFocus();
                return;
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
        setPage("Игра по сети", hint("Без рейтинга и регистрации. Откройте игру в одной сети Wi-Fi или в двух окнах на одном ПК."),
                button("host-game", "Создать партию", true, this::chooseConditions), new Separator(),
                new HBox(7, code, paste), button("join-game", "Подключиться", false, join), feedback,
                button("lan-back", "В главное меню", false, back));
    }

    /** Условия выбираются до получения кода. Изменить их можно, только создав партию заново. */
    private void chooseConditions() {
        close();
        setup.edit(GameSetupView.Mode.LAN_HOST, "Игра по сети", choice != null ? choice : lastChoice.get(),
                picked -> {
                    choice = picked;
                    remember.accept(picked);
                    host(picked, "");
                }, this::showMenu, () -> false);
        getChildren().setAll(setup);
    }

    private void host(GameSetupView.Choice picked, String notice) {
        List<InviteCode.Address> addresses;
        try {
            addresses = InviteCode.localAddresses();
        } catch (IOException failed) {
            showMenu("", "Не удалось создать партию. Попробуй ещё раз.");
            return;
        }
        getChildren().setAll(panel);
        TextField code = codeField("host-code");
        code.setEditable(false);
        Label feedback = hint(notice.isEmpty() ? "Ждём подключения друга…" : notice);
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
            LanSession[] created = new LanSession[1];
            created[0] = new LanSession(true, TimeSource.SYSTEM, Platform::runLater,
                    screen(feedback, picked, () -> created[0]));
            session = created[0];
            session.conditions(picked.control(), picked.color());
            try {
                link = LanLink.host(address.ip(), Platform::runLater, session);
                LanLink opened = link;
                session.attach(opened::send, opened::finish);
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
        TimeControl control = picked.control();
        Label conditions = hint((control.timed() ? control.category() + " · " + control.label() : "Без времени")
                + " · " + switch (picked.color()) {
                    case WHITE -> "ты играешь белыми";
                    case BLACK -> "ты играешь чёрными";
                    case RANDOM -> "цвета по жеребьёвке";
                } + " · без рейтинга");
        conditions.setId("lan-conditions");
        conditions.getStyleClass().add("network-status");
        setPage("Код партии", conditions, hint("Во втором окне нажми «Игра по сети» и вставь этот код. "
                + "Чтобы изменить условия, отмени и создай партию заново."));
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
        close();
        Label status = hint("");
        status.setId("lan-feedback");
        LanSession[] created = new LanSession[1];
        created[0] = new LanSession(false, TimeSource.SYSTEM, Platform::runLater,
                screen(status, null, () -> created[0]));
        session = created[0];
        link = LanLink.join(invite, Platform::runLater, session);
        LanLink opened = link;
        session.attach(opened::send, opened::finish);
        String typed = code;
        setPage("Подключаемся…", hint("Ждём условия партии от создателя."), button("lan-cancel", "Отменить", false, () -> {
            close();
            showMenu(typed, "");
        }));
    }

    private LanSession.Screen screen(Label feedback, GameSetupView.Choice picked, Supplier<LanSession> owner) {
        return new LanSession.Screen() {
            private boolean current() {
                return session != null && session == owner.get();
            }

            @Override
            public void conditions(TimeControl control, ColorChoice hostColor) {
                if (!current()) return;
                String side = switch (hostColor) {
                    case WHITE -> "Ты играешь чёрными";
                    case BLACK -> "Ты играешь белыми";
                    case RANDOM -> "Цвета определит жеребьёвка после согласия";
                };
                setup.review("Игра по сети", control, side, false, () -> {
                    setup.busy("Ждём старта партии…");
                    owner.get().accept();
                }, () -> {
                    owner.get().refuse();
                    close();
                    showMenu();
                });
                getChildren().setAll(setup);
            }

            @Override
            public void guestJoined() {
                if (current()) feedback.setText("Друг подключился и смотрит условия…");
            }

            @Override
            public void refused() {
                if (!current()) return;
                session = null;
                link = null;
                host(picked, "Друг отказался от этих условий. Измени их через «Отменить» или подожди другого игрока.");
            }

            @Override
            public void started(LanGame game) {
                if (current()) startGame.accept(game);
            }

            @Override
            public void update() {
                if (current()) updateGame.run();
            }

            @Override
            public void ended(String message) {
                if (!current()) return;
                session = null;
                link = null;
                showMenu("", message);
            }

            @Override
            public void otherVersionTried() {
                if (current()) feedback.setText("К партии пыталась подключиться другая версия игры. "
                        + "Для сетевой игры обновите оба приложения до одной версии.");
            }
        };
    }

    void close() {
        LanSession closing = session;
        LanLink closingLink = link;
        session = null;
        link = null;
        if (closing != null) closing.close();
        if (closingLink != null) closingLink.close();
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
