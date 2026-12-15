package chess.ui;

import chess.game.Piece.Color;
import chess.net.ClubClient;
import chess.net.ClubServer;
import chess.net.InviteCode;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;

import java.io.IOException;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Подключение к клубу, вход и список друзей. Сеанс принадлежит одному окну. */
final class ClubView extends VBox {
    private final Path database;
    private final Consumer<LanGame> start;
    private final Runnable update;
    private final Consumer<String> caption;
    private final VBox side = new VBox(14);
    private final VBox content = new VBox(12);
    private final VBox contacts = new VBox(8);
    private final VBox found = new VBox();
    private final Label feedback = label("", "club-feedback");
    private final Button back;
    private final TextField search = field("find-nick", "Ник игрока");
    private final Label rating = label("", "club-rating");
    private ClubServer server;
    private ClubClient client;
    private LanGame game;
    private String code = "";
    private String nick;
    private String contactList = "CONTACTS";
    private boolean ready;
    private boolean closed;
    private Button submit;

    ClubView(Path database, Consumer<LanGame> start, Runnable update, Runnable goBack,
             Consumer<String> caption) {
        super(20);
        this.database = database;
        this.start = start;
        this.update = update;
        this.caption = caption;
        setPadding(new Insets(30, 42, 34, 42));
        back = button("club-back", "В главное меню", goBack);
        getChildren().add(row(label("Шахматный клуб", "archive-title"), gap(), back));
        side.getStyleClass().add("club-side");
        side.setPrefWidth(302);
        side.setMinWidth(302);
        side.setMaxWidth(302);
        content.getStyleClass().add("club-content");
        content.setPrefWidth(518);
        feedback.setId("club-feedback");
        feedback.setMinHeight(USE_PREF_SIZE);
        feedback.managedProperty().bind(feedback.visibleProperty());
        rating.setId("club-rating");
        found.managedProperty().bind(found.visibleProperty());
        search.setOnAction(e -> find());
        search.textProperty().addListener((o, previous, next) -> found.setVisible(false));
        HBox split = new HBox(side, content);
        VBox.setVgrow(split, Priority.ALWAYS);
        getChildren().add(split);
    }

    void open() {
        if (side.getChildren().isEmpty()) gateway("");
    }

    private void gateway(String error) {
        disconnect();
        code = "";
        var addresses = new ComboBox<InviteCode.Address>();
        addresses.setId("club-adapter");
        addresses.setAccessibleText("Где играют друзья");
        addresses.setMaxWidth(Double.MAX_VALUE);
        try {
            addresses.getItems().addAll(InviteCode.localAddresses());
            addresses.getSelectionModel().selectLast();
        } catch (IOException failure) {
            error = "Не удалось получить адреса этого ПК.";
        }
        Button host = button("club-host", "Открыть клуб", () -> host(addresses.getValue()));
        host.setDisable(addresses.getValue() == null);
        side.getChildren().setAll(emblem(), label("Я ведущий", "club-side-title"),
                hint("Храни аккаунты и рейтинг на этом ПК. Оставь игру открытой, пока друзья в клубе."),
                gap(), hint("Где играют друзья"), addresses, host);
        TextField entry = field("club-code", "Код клуба от ведущего");
        Button paste = button("club-paste", "Вставить", () -> {
            String text = Clipboard.getSystemClipboard().getString();
            if (text != null) entry.setText(text.strip());
        });
        Runnable join = () -> {
            String value = entry.getText().replaceAll("\\s", "");
            if (value.length() != 52 || !value.startsWith("C")) {
                note("Нужен код клуба из 52 символов. Попроси его у ведущего.");
                entry.requestFocus();
                return;
            }
            connect(value);
        };
        entry.setOnAction(e -> join.run());
        content.getChildren().setAll(gap(), title("Подключиться к клубу"),
                hint("Вставь код, чтобы войти или зарегистрироваться. Для игры на разных компьютерах подключитесь к одной сети Wi-Fi."),
                row(entry, paste), primary("club-join", "Подключиться", join), feedback, gap());
        note(error);
    }

    private void host(InviteCode.Address address) {
        waiting("Открываем клуб…");
        Thread.startVirtualThread(() -> {
            try {
                var opened = new ClubServer(database, address.ip());
                Platform.runLater(() -> {
                    if (closed) {
                        opened.close();
                        return;
                    }
                    server = opened;
                    connect(opened.code());
                });
            } catch (Exception failure) {
                String reason = failure instanceof OverlappingFileLockException
                        ? "Клуб уже открыт. Скопируй код из окна ведущего и вставь его сюда."
                        : "Не удалось открыть клуб. Проверь адрес сети и доступ к папке игры.";
                Platform.runLater(() -> gateway(reason));
            }
        });
    }

    private void waiting(String title) {
        side.getChildren().setAll(emblem(), label("Шахматный клуб", "club-side-title"));
        content.getChildren().setAll(gap(), title(title), gap());
        back.setDisable(true);
    }

    private void connect(String value) {
        disconnect();
        code = value;
        waiting("Подключаемся…");
        client = new ClubClient(code, Platform::runLater, this::receive, this::lost);
    }

    private void receive(String event) {
        String[] fields = event.split(" ", 5);
        switch (fields[0]) {
            case "READY" -> {
                ready = true;
                back.setDisable(false);
                account(false, "");
            }
            case "USER" -> {
                nick = fields[1];
                rating.setText(fields[2] + " Elo");
                dashboard();
            }
            case "CONTACTS" -> {
                contactList = event;
                if (game == null) renderContacts();
            }
            case "FOUND" -> showFound(fields);
            case "START" -> {
                game = LanGame.club(UUID.fromString(fields[1]), Color.valueOf(fields[2]), chess.game.TimeControl.NONE,
                        nick, rating.getText().replace(" Elo", ""), fields[3], fields[4], client::send,
                        Runnable::run, update);
                game.startNow();
                start.accept(game);
            }
            case "PLAY" -> {
                if (game != null) {
                    game.receive(event.substring(5));
                    update.run();
                }
            }
            case "SCORE" -> {
                rating.setText(fields[1] + " Elo");
                if (game != null) {
                    game.score(Integer.parseInt(fields[1]), Integer.parseInt(fields[2]));
                    update.run();
                }
            }
            case "ABORT" -> {
                if (game != null) {
                    game.abort(event.substring(6));
                    update.run();
                }
            }
            case "ERROR" -> {
                note(event.substring(6));
                if (submit != null) {
                    submit.setDisable(false);
                    content.lookup("#club-password").requestFocus();
                }
            }
        }
    }

    private void account(boolean registration, String name) {
        profile();
        note("");
        var login = field("club-nick", "От 3 до 16 символов");
        login.setAccessibleText("Ник");
        login.setText(name);
        var password = password("club-password", "От 8 до 128 символов");
        var repeat = password("club-repeat", "Повтори пароль");
        Runnable action = () -> {
            if (submit.isDisabled()) return;
            String username = login.getText().strip();
            if (!username.matches("[\\p{L}\\p{Nd}_-]{3,16}")) {
                note("Ник должен содержать от 3 до 16 букв, цифр, дефисов или знаков _.");
                login.requestFocus();
                return;
            }
            String value = password.getText();
            if (value.isBlank() || value.length() < 8 || value.length() > 128) {
                note("Введи пароль длиной от 8 до 128 символов.");
                password.requestFocus();
                return;
            }
            if (registration && !value.equals(repeat.getText())) {
                note("Пароли не совпадают. Проверь оба поля.");
                repeat.requestFocus();
                return;
            }
            submit.setDisable(true);
            note("Проверяем данные…");
            client.send((registration ? "REGISTER " : "LOGIN ") + username + " " + value);
            password.clear();
            repeat.clear();
        };
        submit = primary("club-submit", registration ? "Создать аккаунт" : "Войти", action);
        login.setOnAction(e -> password.requestFocus());
        password.setOnAction(e -> { if (registration) repeat.requestFocus(); else action.run(); });
        repeat.setOnAction(e -> action.run());
        content.getChildren().setAll(gap(), title(registration ? "Регистрация" : "Вход в клуб"),
                input("Ник", login), input("Пароль", password));
        if (registration) content.getChildren().add(input("Ещё раз", repeat));
        content.getChildren().addAll(row(submit, button("club-toggle", registration ? "Уже есть аккаунт" : "Регистрация",
                () -> account(!registration, login.getText()))), feedback, gap());
        login.requestFocus();
    }

    private void profile() {
        side.getChildren().setAll(emblem());
        if (nick == null) {
            side.getChildren().addAll(label(server == null ? "Ты в клубе" : "Клуб открыт", "club-side-title"),
                    hint(server == null ? "Войди под своим ником или создай аккаунт с рейтингом 1200 Elo."
                            : "Поделись кодом с друзьями. Ты тоже можешь войти и играть в этом окне."));
        } else {
            Label name = label(nick, "club-side-title");
            name.setId("club-player");
            side.getChildren().addAll(name, rating);
        }
        side.getChildren().add(gap());
        if (server != null) {
            TextArea display = new TextArea();
            display.setId("club-host-code");
            display.setAccessibleText("Код клуба");
            display.setPrefRowCount(2);
            display.setPrefColumnCount(26);
            display.setMinHeight(USE_PREF_SIZE);
            display.setMaxHeight(USE_PREF_SIZE);
            display.setEditable(false);
            display.setFocusTraversable(true);
            display.setText(code.substring(0, 26) + "\n" + code.substring(26));
            display.positionCaret(0);
            side.getChildren().addAll(display, button("club-copy", "Копировать код клуба", () -> {
                var clip = new ClipboardContent();
                clip.putString(code);
                note(Clipboard.getSystemClipboard().setContent(clip)
                        ? "Код клуба скопирован." : "Выдели код и скопируй через Ctrl+C.");
            }));
        }
        if (nick != null) {
            side.getChildren().add(button("club-logout", "Выйти из аккаунта", () -> connect(code)));
        }
        if (server != null) {
            side.getChildren().add(button("club-stop", "Закрыть клуб", () -> {
                var alert = new Alert(Alert.AlertType.CONFIRMATION,
                        "Все игроки отключатся. Аккаунты и рейтинг сохранятся.", ButtonType.OK, ButtonType.CANCEL);
                alert.initOwner(getScene().getWindow());
                alert.setTitle("Шахматный клуб");
                alert.setHeaderText("Закрыть клуб для всех?");
                if (alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
                    stopServer();
                    gateway("");
                }
            }));
        } else if (nick == null) {
            side.getChildren().add(button("club-change", "Сменить клуб", () -> gateway("")));
        }
    }

    private void dashboard() {
        submit = null;
        profile();
        search.clear();
        found.setVisible(false);
        var scroller = new ScrollPane(contacts);
        scroller.setFitToWidth(true);
        scroller.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroller.getStyleClass().add("club-scroll");
        scroller.setMinHeight(82);
        VBox.setVgrow(scroller, Priority.ALWAYS);
        content.getChildren().setAll(title("Друзья"), row(search, primary("club-find", "Найти", this::find)),
                found, feedback, scroller);
        note("");
        renderContacts();
    }

    private void find() {
        note("");
        found.setVisible(false);
        if (search.getText().isBlank() || search.getText().strip().length() > 32) {
            note("Введи полный ник друга длиной от 3 до 16 символов.");
            search.requestFocus();
        } else {
            client.send("FIND " + search.getText().strip());
        }
    }

    private void showFound(String[] fields) {
        String name = fields[1];
        Node action = switch (fields[3]) {
            case "new" -> button("club-add", "В друзья", () -> {
                found.setVisible(false);
                client.send("ADD " + name);
                search.clear();
            });
            case "friend" -> hint("Уже в друзьях");
            case "sent" -> hint("Заявка отправлена");
            default -> hint("Входящая заявка");
        };
        found.getChildren().setAll(row(hint(name + " · " + fields[2] + " Elo"), gap(), action));
        found.setVisible(true);
    }

    private void renderContacts() {
        contacts.getChildren().clear();
        var entries = contactList.split(" ");
        boolean invited = contactList.contains(":invited");
        boolean waiting = contactList.contains(":waiting");
        back.setDisable(waiting);
        boolean incoming = contactList.contains(" incoming:");
        caption.accept(invited ? "Клуб · Тебя зовут играть" : incoming ? "Клуб · Новая заявка" : "Шахматный клуб");
        if (entries.length == 1) {
            contacts.getChildren().add(hint("Найди друга по нику и отправь заявку. После принятия вы сможете сыграть на рейтинг."));
            return;
        }
        for (String group : List.of("invited", "waiting", "incoming", "friend", "sent")) {
            for (int i = 1; i < entries.length; i++) {
                String[] record = entries[i].split(":");
                String status = record[3];
                String kind = status.equals("invited") || status.equals("waiting") ? status : record[0];
                if (!kind.equals(group)) continue;
                contacts.getChildren().add(contact(record[1], record[2], kind, status, !waiting && !invited));
            }
        }
    }

    private HBox contact(String name, String elo, String kind, String status, boolean free) {
        String description = switch (kind) {
            case "invited" -> "Зовёт играть на рейтинг";
            case "waiting" -> "Ждём ответа на вызов";
            case "incoming" -> "Хочет дружить";
            case "sent" -> "Заявка отправлена";
            default -> status.equals("online") ? "В сети" : status.equals("busy") ? "Занят" : "Не в сети";
        };
        Label handle = label(name, "club-contact-name");
        HBox line = row(new VBox(2, handle, hint(elo + " Elo · " + description)), gap());
        line.getStyleClass().add("club-contact");
        switch (kind) {
            case "incoming" -> line.getChildren().addAll(command("accept", "Принять", "ACCEPT " + name),
                    command("reject", "Отклонить", "REJECT " + name));
            case "invited" -> line.getChildren().addAll(command("start", "Играть", "START " + name),
                    command("decline", "Отказаться", "CANCEL"));
            case "waiting" -> line.getChildren().add(command("cancel", "Отменить", "CANCEL"));
            case "friend" -> {
                if (free && status.equals("online")) {
                    line.getChildren().add(command("invite", "На рейтинг", "INVITE " + name));
                }
            }
        }
        return line;
    }

    private Button command(String id, String text, String message) {
        return button("club-" + id, text, () -> {
            note("");
            found.setVisible(false);
            client.send(message);
        });
    }

    void leaveGame() {
        game = null;
        if (client != null) {
            client.send("LEAVE");
            contactList = "CONTACTS";
            dashboard();
        } else {
            gateway("Связь с клубом прервалась. Подключись снова.");
        }
    }

    private void lost() {
        String reason = ready ? "Связь с клубом прервалась. Подключись снова."
                : "Не удалось подключиться. Проверь код, сеть и окно ведущего.";
        disconnect();
        stopServer();
        if (game == null) gateway(reason);
        else {
            game.abort("Связь с клубом прервалась");
            update.run();
        }
    }

    private void disconnect() {
        if (client != null) client.close();
        client = null;
        nick = null;
        ready = false;
        contactList = "CONTACTS";
        back.setDisable(false);
        caption.accept("Шахматный клуб");
    }

    private void stopServer() {
        if (server != null) server.close();
        server = null;
    }

    void close() {
        closed = true;
        disconnect();
        stopServer();
    }

    private void note(String value) {
        feedback.setText(value);
        feedback.setVisible(!value.isEmpty());
    }

    private static GridPane emblem() {
        var board = new GridPane();
        board.setMouseTransparent(true);
        for (int i = 0; i < 8; i++) {
            var square = new Label(i == 1 ? "♞" : i == 6 ? "♟" : "");
            square.getStyleClass().add((i % 4 + i / 4) % 2 == 0 ? "club-light" : "club-dark");
            square.setAlignment(Pos.CENTER);
            square.setPrefSize(40, 40);
            board.add(square, i % 4, i / 4);
        }
        return board;
    }

    private static Label label(String text, String style) {
        var label = new Label(text);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        return label;
    }

    private static Label hint(String text) { return label(text, "move-feedback"); }
    private static Label title(String text) { return label(text, "turn-label"); }

    private static Region gap() {
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        VBox.setVgrow(space, Priority.ALWAYS);
        return space;
    }

    private static HBox row(Node... children) {
        var line = new HBox(8, children);
        line.setAlignment(Pos.CENTER_LEFT);
        return line;
    }

    private static VBox input(String name, TextField field) {
        Label label = hint(name);
        label.setLabelFor(field);
        return new VBox(4, label, field);
    }

    private static TextField field(String id, String prompt) {
        var field = new TextField();
        field.setId(id);
        field.setAccessibleText(prompt);
        field.setPromptText(prompt);
        HBox.setHgrow(field, Priority.ALWAYS);
        return field;
    }

    private static PasswordField password(String id, String prompt) {
        var field = new PasswordField();
        field.setId(id);
        field.setAccessibleText(id.equals("club-repeat") ? "Повтори пароль" : "Пароль");
        field.setPromptText(prompt);
        return field;
    }

    private static Button primary(String id, String text, Runnable action) {
        Button button = button(id, text, action);
        button.getStyleClass().add("primary");
        return button;
    }

    private static Button button(String id, String text, Runnable action) {
        var button = new Button(text);
        button.setId(id);
        button.setMinWidth(USE_PREF_SIZE);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setOnAction(e -> action.run());
        return button;
    }
}
