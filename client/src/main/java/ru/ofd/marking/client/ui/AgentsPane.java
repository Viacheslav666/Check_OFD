package ru.ofd.marking.client.ui;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import ru.ofd.marking.client.ApiClient;

/**
 * «ЛК приложения»: реестр агентов на RDP клиентов (имя, IP, порт, токен, вкл/выкл) и их статусы.
 */
public class AgentsPane {

    private final ApiClient api;
    private final Label statusLabel;
    private final TableView<Map<String, Object>> table = MainView.mapTable();
    private final TextField name = new TextField();
    private final TextField host = new TextField();
    private final TextField port = new TextField("18500");
    private final PasswordField token = new PasswordField();
    private final CheckBox tls = new CheckBox("HTTPS (TLS)");
    private final CheckBox enabled = new CheckBox("Опрашивать");
    private final TextField comment = new TextField();
    private final Label tokenHint = new Label();
    private final TextField rdpHost = new TextField();
    private final TextField rdpLogin = new TextField();
    private final PasswordField rdpPassword = new PasswordField();
    private final Label rdpHint = new Label();
    private final TextArea details = new TextArea();
    private Long editingId;

    public AgentsPane(ApiClient api, Label statusLabel) {
        this.api = api;
        this.statusLabel = statusLabel;
    }

    public BorderPane build() {
        MainView.setupColumns(table, "name:Агент", "baseUrl:Адрес", "stateRu:Состояние", "lastSuccessAt:Последний опрос",
                "lagMinutes:Отставание, мин", "pendingOnAgent:Не забрано", "receiptsInCentral:Чеков в центре",
                "kktsInCentral:ККТ", "orgsLabel:Юрлица", "agentMode:Режим", "lastErrorText:Ошибка");
        table.getSelectionModel().selectedItemProperty().addListener((obs, o, row) -> fill(row));

        name.setPromptText("например, РДП Самара");
        host.setPromptText("IP агента, например 10.10.50.21");
        port.setPrefColumnCount(6);
        token.setPromptText("токен из agent.yml или data\\agent-token.txt");
        comment.setPromptText("комментарий");
        enabled.setSelected(true);

        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(8);
        form.addRow(0, new Label("Имя"), name, new Label("Порт"), port);
        form.addRow(1, new Label("IP / хост"), host, tls, enabled);
        form.addRow(2, new Label("Токен"), token, tokenHint);
        form.addRow(3, new Label("Комментарий"), comment);
        rdpHost.setPromptText("IP или имя хоста RDP, не адрес API");
        rdpLogin.setPromptText("логин");
        rdpPassword.setPromptText("пароль, пусто — не менять");
        form.addRow(4, new Label("RDP хост"), rdpHost, new Label("Логин"), rdpLogin);
        form.addRow(5, new Label("Пароль RDP"), rdpPassword, rdpHint);
        GridPane.setColumnSpan(comment, 3);
        name.setPrefWidth(260);
        host.setPrefWidth(260);

        Button fromFile = new Button("Добавить агента из файла…");
        fromFile.setTooltip(new Tooltip("Файл agent-registration.json: установщик агента кладёт его на рабочий стол "
                + "и в папку агента. Ключа ОФД в нём нет."));
        fromFile.setOnAction(e -> importFromFile());
        Button add = new Button("Новый");
        add.setOnAction(e -> clear());
        Button save = new Button("Сохранить");
        save.setOnAction(e -> save());
        Button del = new Button("Удалить");
        del.setOnAction(e -> delete());
        Button test = new Button("Проверить связь");
        test.setOnAction(e -> withSelected(id -> show(api.testAgent(id))));
        Button poll = new Button("Опросить сейчас");
        poll.setOnAction(e -> withSelected(id -> {
            show(api.pollAgent(id));
            refresh();
        }));
        Button reset = new Button("Перечитать всё");
        reset.setTooltip(new Tooltip("Сбросить курсор: центр заново заберёт все чеки агента (дубли не появятся)"));
        reset.setOnAction(e -> withSelected(id -> {
            show(api.resetAgentCursor(id));
            refresh();
        }));
        Button refreshBtn = new Button("Обновить");
        refreshBtn.setOnAction(e -> refresh());
        HBox buttons = new HBox(8, fromFile, add, save, del, new Separator(), test, poll, reset, refreshBtn);

        details.setEditable(false);
        details.setPrefRowCount(7);
        details.setPromptText("Результат проверки связи / опроса");

        Label hint = new Label("Центр сам обращается к агентам. На агенте в agent.allowed-ips должен быть IP центра, "
                + "токен в карточке должен совпадать с agent.token. Ключ ОФД хранится только на агенте.");
        hint.setWrapText(true);
        hint.getStyleClass().add("hint");

        VBox top = new VBox(8, MainView.title("Агенты (ЛК приложения)"), hint);
        top.setPadding(new Insets(16));
        VBox bottom = new VBox(10, form, buttons, details);
        bottom.setPadding(new Insets(12, 16, 16, 16));
        BorderPane p = new BorderPane();
        p.setTop(top);
        p.setCenter(table);
        p.setBottom(bottom);
        BorderPane.setMargin(table, new Insets(0, 16, 0, 16));
        return p;
    }

    public void refresh() {
        MainView.runAsync(() -> {
            List<Map<String, Object>> rows = api.agents();
            for (Map<String, Object> r : rows) {
                r.put("stateRu", stateRu(String.valueOf(r.get("state"))));
                r.put("orgsLabel", orgsLabel(r));
                Object err = r.get("lastError");
                r.put("lastErrorText", err == null ? "" : err);
            }
            Platform.runLater(() -> {
                Long keep = editingId;
                table.setItems(FXCollections.observableArrayList(rows));
                if (keep != null) {
                    rows.stream().filter(r -> keep.equals(num(r.get("id")))).findFirst()
                            .ifPresent(r -> table.getSelectionModel().select(r));
                }
            });
        });
    }

    /** Юрлица агента для людей: названия из ОФД; ИНН — только если названия нет. */
    @SuppressWarnings("unchecked")
    static String orgsLabel(Map<String, Object> r) {
        Object text = r.get("orgsText");
        if (text != null && !String.valueOf(text).isBlank()) return String.valueOf(text);
        Object inns = r.get("inns");
        if (inns instanceof List<?> l && !l.isEmpty()) {
            return String.join(", ", l.stream().map(i -> "ИНН " + i).toList());
        }
        return "";
    }

    private void importFromFile() {
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setTitle("Файл регистрации агента (agent-registration.json)");
        fc.getExtensionFilters().addAll(
                new javafx.stage.FileChooser.ExtensionFilter("Файл регистрации агента", "*.json"),
                new javafx.stage.FileChooser.ExtensionFilter("Все файлы", "*.*"));
        java.io.File f = fc.showOpenDialog(table.getScene() == null ? null : table.getScene().getWindow());
        if (f == null) return;
        details.setText("Проверяем файл и связь с агентом…");
        MainView.runAsync(() -> {
            String text = java.nio.file.Files.readString(f.toPath(), java.nio.charset.StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            JsonNode reg;
            try {
                reg = new com.fasterxml.jackson.databind.ObjectMapper().readTree(text);
            } catch (Exception e) {
                throw new IllegalArgumentException("Это не JSON. Нужен файл agent-registration.json с компьютера агента");
            }
            JsonNode res = api.importAgent(reg);
            Platform.runLater(() -> {
                editingId = res.path("agent").path("id").asLong();
                details.setText(importSummary(res));
                statusLabel.setText((res.path("created").asBoolean() ? "Агент добавлен: «" : "Агент обновлён: «")
                        + res.path("agent").path("name").asText() + "»");
            });
            refresh();
        });
    }

    static String importSummary(JsonNode res) {
        StringBuilder sb = new StringBuilder();
        JsonNode a = res.path("agent");
        sb.append(res.path("created").asBoolean() ? "Добавлен новый агент «" : "Обновлён агент «")
                .append(a.path("name").asText()).append("», адрес ").append(a.path("baseUrl").asText()).append('\n');
        String orgs = res.path("orgsText").asText("");
        if (!orgs.isBlank()) sb.append("Юрлица: ").append(orgs).append('\n');
        JsonNode test = res.path("test");
        if (test.path("ok").asBoolean(false)) {
            sb.append("Связь: OK (агент отвечает, токен подходит)\n");
        } else if (test.path("reachable").asBoolean(false)) {
            sb.append("Связь: агент отвечает, но запрос статуса не прошёл: ").append(test.path("error").asText()).append('\n');
        } else {
            sb.append("Связь: агент не отвечает: ").append(test.path("error").asText()).append('\n');
        }
        for (JsonNode t : res.path("triedAddresses")) {
            sb.append("  ").append(t.path("address").asText()).append(" — ")
                    .append(t.path("reachable").asBoolean() ? "отвечает" : "нет ответа").append('\n');
        }
        for (JsonNode w : res.path("warnings")) sb.append("Внимание: ").append(w.asText()).append('\n');
        return sb.toString();
    }

    static String stateRu(String s) {
        return switch (s) {
            case "ONLINE" -> "● на связи";
            case "OFFLINE" -> "○ нет связи";
            case "ERROR" -> "✖ ошибка";
            case "DISABLED" -> "выключен";
            case "NEW" -> "ещё не опрашивался";
            default -> s;
        };
    }

    private void fill(Map<String, Object> row) {
        if (row == null) return;
        editingId = num(row.get("id"));
        name.setText(str(row.get("name")));
        host.setText(str(row.get("host")));
        port.setText(str(row.get("port")));
        tls.setSelected(Boolean.TRUE.equals(row.get("useTls")));
        enabled.setSelected(Boolean.TRUE.equals(row.get("enabled")));
        comment.setText(str(row.get("comment")));
        token.clear();
        tokenHint.setText(Boolean.TRUE.equals(row.get("tokenSet"))
                ? "задан (" + str(row.get("tokenHint")) + "), пусто — не менять" : "не задан");
        rdpHost.setText(str(row.get("rdpHost")));
        rdpLogin.setText(str(row.get("rdpLogin")));
        rdpPassword.clear();
        rdpHint.setText(Boolean.TRUE.equals(row.get("rdpPasswordSet")) ? "пароль задан" : "пароль не задан");
    }

    private void clear() {
        editingId = null;
        table.getSelectionModel().clearSelection();
        name.clear();
        host.clear();
        port.setText("18500");
        token.clear();
        rdpHost.clear();
        rdpLogin.clear();
        rdpPassword.clear();
        rdpHint.setText("");
        tls.setSelected(false);
        enabled.setSelected(true);
        comment.clear();
        tokenHint.setText("");
        details.clear();
    }

    private void save() {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name.getText().trim());
        body.put("host", host.getText().trim());
        try {
            body.put("port", Integer.parseInt(port.getText().trim()));
        } catch (NumberFormatException e) {
            statusLabel.setText("Порт должен быть числом");
            return;
        }
        body.put("useTls", tls.isSelected());
        body.put("enabled", enabled.isSelected());
        body.put("comment", comment.getText());
        body.put("token", token.getText());
        body.put("rdpHost", rdpHost.getText().trim());
        body.put("rdpLogin", rdpLogin.getText().trim());
        body.put("rdpPassword", rdpPassword.getText());
        Long id = editingId;
        MainView.runAsync(() -> {
            JsonNode res = id == null ? api.createAgent(body) : api.updateAgent(id, body);
            Platform.runLater(() -> {
                editingId = res.path("id").asLong();
                token.clear();
                rdpPassword.clear();
                rdpHint.setText(res.path("rdpPasswordSet").asBoolean(false) ? "пароль задан" : "пароль не задан");
                statusLabel.setText("Агент «" + res.path("name").asText() + "» сохранён");
            });
            refresh();
        });
    }

    private void delete() {
        if (editingId == null) return;
        Long id = editingId;
        Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                "Удалить агента «" + name.getText() + "»? Уже загруженные чеки останутся в центре.",
                ButtonType.OK, ButtonType.CANCEL);
        a.setHeaderText("Удаление агента");
        if (a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        MainView.runAsync(() -> {
            api.deleteAgent(id);
            Platform.runLater(this::clear);
            refresh();
        });
    }

    private void withSelected(MainView.ThrowingRunnableWithId action) {
        if (editingId == null) {
            statusLabel.setText("Выберите агента в таблице");
            return;
        }
        long id = editingId;
        details.setText("Выполняется…");
        MainView.runAsync(() -> action.run(id));
    }

    private void show(JsonNode n) {
        String text;
        try {
            text = new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(n);
        } catch (Exception e) {
            text = String.valueOf(n);
        }
        String t = text;
        Platform.runLater(() -> details.setText(t));
    }

    private static Long num(Object o) {
        return o instanceof Number n ? n.longValue() : null;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
