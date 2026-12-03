package ru.ofd.marking.client.ui;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import ru.ofd.marking.client.ApiClient;

/**
 * Вкладка «Супервайзеры»: список супервайзеров (имя + Matrix ID), закрепление торговых точек и связь ТТ центра
 * с точками монитора ЕСМ. Проблемы по точке уходят в личку её супервайзеру, точки без супервайзера — в общий чат.
 */
public class SupervisorsPane {

    record SupOption(Long id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final ApiClient api;
    private final Label statusLabel;

    private final TableView<Map<String, Object>> supTable = MainView.mapTable();
    private final TextField supName = new TextField();
    private final TextField supMatrix = new TextField();
    private final CheckBox supActive = new CheckBox("Активен");
    private Long editingId;

    private final CheckBox routing = new CheckBox("Проблемы точки — в личку её супервайзеру");
    private final CheckBox toCommon = new CheckBox("Дублировать подробности в общий чат");
    private final CheckBox fallback = new CheckBox("Если личка не доставлена — в общий чат");
    private final TextField problemPercent = new TextField();
    private final TextField perHour = new TextField();

    private final TableView<Map<String, Object>> points = MainView.mapTable();
    private final ComboBox<SupOption> pointFilter = new ComboBox<>();
    private final TextField search = new TextField();
    private final ComboBox<SupOption> assignTo = new ComboBox<>();
    private List<Map<String, Object>> allPoints = List.of();

    private final TableView<Map<String, Object>> esm = MainView.mapTable();
    private final Label esmStatus = new Label();
    private final CheckBox esmEnabled = new CheckBox("Читать монитор по расписанию");
    private final TextField esmUrl = new TextField();
    private final TextField esmLogin = new TextField();
    private final PasswordField esmPassword = new PasswordField();
    private final TextField esmInterval = new TextField();

    public SupervisorsPane(ApiClient api, Label statusLabel) {
        this.api = api;
        this.statusLabel = statusLabel;
    }

    public BorderPane build() {
        Label hint = new Label("Каждой торговой точке назначьте супервайзера. Проблемные точки (срочные алерты и дневной "
                + "«Рейтинг ТТ») бот @bot_ofd присылает супервайзеру в личку в Element, точки без супервайзера — в общий чат. "
                + "Список точек можно подтянуть из монитора ЕСМ (только чтение, монитор не меняется).");
        hint.setWrapText(true);
        hint.getStyleClass().add("hint");
        VBox top = new VBox(8, MainView.title("Супервайзеры и точки"), hint);
        top.setPadding(new Insets(16, 16, 8, 16));

        SplitPane split = new SplitPane(leftSide(), rightSide());
        split.setDividerPositions(0.34);
        BorderPane p = new BorderPane();
        p.setTop(top);
        p.setCenter(split);
        BorderPane.setMargin(split, new Insets(0, 16, 16, 16));
        return p;
    }

    // ---------- слева: супервайзеры и настройки ----------

    private VBox leftSide() {
        MainView.setupColumns(supTable, "name:Супервайзер", "matrixUserId:Matrix ID", "tradePoints:ТТ", "state:Статус");
        supTable.getColumns().get(0).setPrefWidth(140);
        supTable.getColumns().get(1).setPrefWidth(190);
        supTable.getColumns().get(2).setPrefWidth(45);
        supTable.setPlaceholder(new Label("Супервайзеров пока нет — добавьте ниже"));
        supTable.getSelectionModel().selectedItemProperty().addListener((o, a, row) -> edit(row));
        supTable.setPrefHeight(230);

        supName.setPromptText("Фамилия И.О.");
        supMatrix.setPromptText("@ivanov:chsm.dir-sam.ru");
        supActive.setSelected(true);
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        form.addRow(0, new Label("Имя"), supName);
        form.addRow(1, new Label("Matrix ID"), supMatrix);
        form.add(supActive, 1, 2);
        GridPane.setHgrow(supName, Priority.ALWAYS);
        Button save = new Button("Сохранить");
        save.setDefaultButton(true);
        save.setOnAction(e -> saveSupervisor());
        Button add = new Button("Новый");
        add.setOnAction(e -> {
            supTable.getSelectionModel().clearSelection();
            edit(null);
        });
        Button del = new Button("Удалить");
        del.setOnAction(e -> deleteSupervisor());
        Button test = new Button("Проверить личку");
        test.setTooltip(new Tooltip("Бот создаст личную комнату и пришлёт супервайзеру пробное сообщение"));
        test.setOnAction(e -> testDm());
        HBox buttons = new HBox(6, save, add, del, test);
        Label mxHint = new Label("Matrix ID — как в Element: Настройки → Общие, вид @логин:chsm.dir-sam.ru");
        mxHint.getStyleClass().add("hint");
        mxHint.setWrapText(true);

        problemPercent.setPrefWidth(60);
        perHour.setPrefWidth(60);
        HBox nums = new HBox(6, new Label("Проблемная точка: без марки от"), problemPercent, new Label("%"));
        nums.setAlignment(Pos.CENTER_LEFT);
        HBox limit = new HBox(6, new Label("Не больше"), perHour, new Label("сообщений в час одному"));
        limit.setAlignment(Pos.CENTER_LEFT);
        Button saveSettings = new Button("Сохранить правила");
        saveSettings.setOnAction(e -> saveRouting());
        VBox rules = new VBox(6, routing, toCommon, fallback, nums, limit, saveSettings);
        TitledPane rulesPane = new TitledPane("Правила отправки", rules);
        rulesPane.setCollapsible(false);

        VBox left = new VBox(8, sectionTitle("Супервайзеры"), supTable, form, mxHint, buttons, rulesPane);
        left.setPadding(new Insets(0, 10, 0, 0));
        VBox.setVgrow(supTable, Priority.ALWAYS);
        return left;
    }

    // ---------- справа: точки и монитор ЕСМ ----------

    private VBox rightSide() {
        MainView.setupColumns(points, "tradePoint:Торговая точка", "orgName:Юрлицо", "serials:ЗН ККТ",
                "supervisorLabel:Супервайзер", "esmLabel:Точка в мониторе ЕСМ", "esmHost:Хост");
        points.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        points.setPlaceholder(new Label("Торговых точек нет — они появятся после первых чеков от агентов"));
        pointFilter.setPrefWidth(190);
        pointFilter.setOnAction(e -> applyFilter());
        search.setPromptText("Поиск: адрес, юрлицо, ЗН");
        search.textProperty().addListener((o, a, b) -> applyFilter());
        HBox.setHgrow(search, Priority.ALWAYS);
        assignTo.setPrefWidth(190);
        Button assign = new Button("Назначить выбранным");
        assign.setOnAction(e -> assignSelected(false));
        Button unassign = new Button("Снять супервайзера");
        unassign.setOnAction(e -> assignSelected(true));
        Button selectAll = new Button("Выделить все");
        selectAll.setOnAction(e -> points.getSelectionModel().selectAll());
        HBox filterBar = new HBox(8, new Label("Показать"), pointFilter, search);
        filterBar.setAlignment(Pos.CENTER_LEFT);
        HBox assignBar = new HBox(8, selectAll, new Label("Супервайзер"), assignTo, assign, unassign);
        assignBar.setAlignment(Pos.CENTER_LEFT);

        MainView.setupColumns(esm, "account:Кабинет", "name:Касса", "address:Адрес", "serialNumber:ЗН",
                "supervisorName:Супервайзер (монитор)", "matchNote:Почему без пары");
        esm.setPlaceholder(new Label("Все точки монитора сопоставлены (или импорт ещё не запускался)"));
        esm.setPrefHeight(170);
        Button file = new Button("Загрузить список из файла…");
        file.setTooltip(new Tooltip("Excel или CSV: Кабинет, Название, Адрес, ЗН, (ФН, Хост, Супервайзер, Matrix ID). "
                + "Подходит и выгрузка «Интернет» из монитора ЕСМ."));
        file.setOnAction(e -> importFile());
        Button run = new Button("Прочитать монитор ЕСМ сейчас");
        run.setOnAction(e -> runImport());
        Button link = new Button("Связать с выбранной ТТ");
        link.setOnAction(e -> linkEsm());
        HBox esmBar = new HBox(8, file, run, link, esmStatus);
        esmBar.setAlignment(Pos.CENTER_LEFT);

        esmUrl.setPromptText("http://192.168.31.196:8080");
        esmLogin.setPromptText("логин в мониторе");
        esmPassword.setPromptText("пароль (не показывается)");
        esmInterval.setPrefWidth(70);
        GridPane conn = new GridPane();
        conn.setHgap(8);
        conn.setVgap(6);
        conn.addRow(0, new Label("Адрес монитора"), esmUrl, new Label("Логин"), esmLogin);
        conn.addRow(1, new Label("Пароль"), esmPassword, new Label("Каждые, мин"), esmInterval);
        Button saveConn = new Button("Сохранить");
        saveConn.setOnAction(e -> saveEsmSettings());
        conn.add(new HBox(8, esmEnabled, saveConn), 1, 2, 3, 1);
        TitledPane connPane = new TitledPane("Подключение к монитору ЕСМ (только чтение списка касс)", conn);
        connPane.setExpanded(false);

        VBox right = new VBox(8, sectionTitle("Торговые точки"), filterBar, points, assignBar, new Separator(Orientation.HORIZONTAL),
                sectionTitle("Точки монитора ЕСМ без пары в ОФД"), esmBar, esm, connPane);
        right.setPadding(new Insets(0, 0, 0, 10));
        VBox.setVgrow(points, Priority.ALWAYS);
        return right;
    }

    private static Label sectionTitle(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-weight: bold; -fx-font-size: 13px;");
        return l;
    }

    // ---------- загрузка ----------

    public void refresh() {
        MainView.runAsync(() -> {
            List<Map<String, Object>> sups = api.supervisors();
            List<Map<String, Object>> pts = api.pointAssignments(null);
            List<Map<String, Object>> unmatched = api.esmPoints(true);
            JsonNode rules = api.supervisorSettings();
            JsonNode imp = api.esmImportStatus();
            Platform.runLater(() -> show(sups, pts, unmatched, rules, imp));
        });
    }

    void show(List<Map<String, Object>> sups, List<Map<String, Object>> pts, List<Map<String, Object>> unmatched,
              JsonNode rules, JsonNode imp) {
        for (Map<String, Object> s : sups) {
            s.put("state", (Boolean.TRUE.equals(s.get("active")) ? "активен" : "выключен")
                    + (Boolean.TRUE.equals(s.get("dmRoomReady")) ? ", личка есть" : ""));
        }
        supTable.setItems(FXCollections.observableArrayList(sups));
        List<SupOption> filter = new ArrayList<>();
        filter.add(new SupOption(null, "Все точки"));
        filter.add(new SupOption(0L, "Без супервайзера"));
        List<SupOption> targets = new ArrayList<>();
        for (Map<String, Object> s : sups) {
            SupOption o = new SupOption(((Number) s.get("id")).longValue(), String.valueOf(s.get("name")));
            filter.add(o);
            targets.add(o);
        }
        SupOption prevFilter = pointFilter.getValue();
        pointFilter.getItems().setAll(filter);
        pointFilter.getSelectionModel().select(filter.stream()
                .filter(o -> prevFilter != null && Objects.equals(o.id(), prevFilter.id())).findFirst().orElse(filter.get(0)));
        SupOption prevTarget = assignTo.getValue();
        assignTo.getItems().setAll(targets);
        targets.stream().filter(o -> prevTarget != null && Objects.equals(o.id(), prevTarget.id())).findFirst()
                .ifPresentOrElse(o -> assignTo.getSelectionModel().select(o), () -> assignTo.getSelectionModel().selectFirst());

        for (Map<String, Object> p : pts) {
            p.put("supervisorLabel", supervisorLabel(p));
            p.put("esmLabel", esmLabel(p));
        }
        allPoints = pts;
        applyFilter();
        esm.setItems(FXCollections.observableArrayList(unmatched));

        routing.setSelected(rules.path("routingEnabled").asBoolean(true));
        toCommon.setSelected(rules.path("detailsToCommon").asBoolean(false));
        fallback.setSelected(rules.path("fallbackToCommon").asBoolean(true));
        problemPercent.setText(trimNum(rules.path("problemPercent").asDouble(25)));
        perHour.setText(rules.path("dmPerHour").asText("30"));

        esmEnabled.setSelected(imp.path("enabled").asBoolean(false));
        esmUrl.setText(imp.path("url").asText(""));
        esmLogin.setText(imp.path("login").asText(""));
        esmPassword.setPromptText(imp.path("passwordSet").asBoolean() ? "пароль сохранён — оставьте пустым" : "пароль");
        esmInterval.setText(imp.path("intervalMinutes").asText("360"));
        esmStatus.setText(importStatusText(imp, unmatched.size()));
        long without = pts.stream().filter(p -> p.get("supervisorId") == null).count();
        statusLabel.setText("Супервайзеров: " + sups.size() + ", ТТ: " + pts.size() + ", без супервайзера: " + without);
    }

    static String supervisorLabel(Map<String, Object> p) {
        Object name = p.get("supervisorName");
        if (name == null || String.valueOf(name).isBlank()) {
            return "— общий чат";
        }
        String label = String.valueOf(name);
        if (!Boolean.TRUE.equals(p.get("supervisorActive"))) {
            label += " (выключен)";
        }
        if ("ESM".equals(p.get("assignSource"))) {
            label += " · из ЕСМ";
        }
        return label;
    }

    static String esmLabel(Map<String, Object> p) {
        Object id = p.get("esmPointId");
        if (id == null) {
            return "не найдена";
        }
        String name = String.valueOf(Objects.requireNonNullElse(p.get("esmName"), ""));
        String method = switch (String.valueOf(p.get("esmMatch"))) {
            case "SERIAL" -> "по ЗН";
            case "FN" -> "по ФН";
            case "ADDRESS" -> "по адресу";
            case "MANUAL" -> "вручную";
            default -> "";
        };
        return (name.isBlank() ? String.valueOf(p.get("esmAccount")) : name) + (method.isEmpty() ? "" : " (" + method + ")");
    }

    static String importStatusText(JsonNode imp, int unmatched) {
        String last = imp.path("lastAt").asText("");
        if (last.isBlank()) {
            return "Импорт ещё не запускался";
        }
        String err = imp.path("lastError").asText("");
        if (!err.isBlank()) {
            return "Последний импорт: ошибка — " + err;
        }
        JsonNode r = imp.path("lastResult");
        return "Последний импорт: точек " + r.path("total").asInt() + ", сопоставлено " + r.path("matched").asInt()
                + ", без пары " + unmatched;
    }

    private void applyFilter() {
        SupOption f = pointFilter.getValue();
        String q = search.getText() == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> p : allPoints) {
            Object sid = p.get("supervisorId");
            if (f != null && f.id() != null) {
                if (f.id() == 0 ? sid != null : sid == null || ((Number) sid).longValue() != f.id()) {
                    continue;
                }
            }
            if (!q.isEmpty()) {
                String hay = (p.get("tradePoint") + " " + p.get("orgName") + " " + p.get("serials") + " "
                        + p.get("esmLabel")).toLowerCase(Locale.ROOT);
                if (!hay.contains(q)) {
                    continue;
                }
            }
            out.add(p);
        }
        points.setItems(FXCollections.observableArrayList(out));
    }

    // ---------- действия ----------

    private void edit(Map<String, Object> row) {
        if (row == null) {
            editingId = null;
            supName.clear();
            supMatrix.clear();
            supActive.setSelected(true);
            return;
        }
        editingId = ((Number) row.get("id")).longValue();
        supName.setText(String.valueOf(row.get("name")));
        supMatrix.setText(String.valueOf(row.get("matrixUserId")));
        supActive.setSelected(Boolean.TRUE.equals(row.get("active")));
    }

    private void saveSupervisor() {
        Map<String, Object> body = new HashMap<>();
        body.put("name", supName.getText());
        body.put("matrixUserId", supMatrix.getText());
        body.put("active", supActive.isSelected());
        Long id = editingId;
        MainView.runAsync(() -> {
            api.saveSupervisor(id, body);
            Platform.runLater(() -> {
                statusLabel.setText("Супервайзер сохранён: " + body.get("name"));
                refresh();
            });
        });
    }

    private void deleteSupervisor() {
        Long id = editingId;
        if (id == null) {
            return;
        }
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Удалить супервайзера «" + supName.getText()
                + "»? Его точки снова пойдут в общий чат.", ButtonType.OK, ButtonType.CANCEL);
        a.setHeaderText(null);
        if (a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        MainView.runAsync(() -> {
            api.deleteSupervisor(id);
            Platform.runLater(() -> {
                edit(null);
                refresh();
            });
        });
    }

    private void testDm() {
        Long id = editingId;
        if (id == null) {
            statusLabel.setText("Выберите супервайзера в списке");
            return;
        }
        MainView.runAsync(() -> {
            JsonNode r = api.testSupervisorDm(id);
            Platform.runLater(() -> {
                statusLabel.setText(r.path("ok").asBoolean() ? "Пробное сообщение отправлено в личку"
                        : "Личка не доставлена: " + r.path("result").asText());
                refresh();
            });
        });
    }

    private void saveRouting() {
        Map<String, Object> body = new HashMap<>();
        body.put("routingEnabled", routing.isSelected());
        body.put("detailsToCommon", toCommon.isSelected());
        body.put("fallbackToCommon", fallback.isSelected());
        body.put("problemPercent", problemPercent.getText());
        body.put("dmPerHour", perHour.getText());
        MainView.runAsync(() -> {
            api.saveSupervisorSettings(body);
            Platform.runLater(() -> statusLabel.setText("Правила отправки сохранены"));
        });
    }

    private void assignSelected(boolean clear) {
        List<Long> ids = points.getSelectionModel().getSelectedItems().stream()
                .map(p -> ((Number) p.get("tradePointId")).longValue()).toList();
        if (ids.isEmpty()) {
            statusLabel.setText("Выделите точки в таблице (Ctrl/Shift — несколько)");
            return;
        }
        SupOption target = assignTo.getValue();
        if (!clear && target == null) {
            statusLabel.setText("Сначала добавьте супервайзера");
            return;
        }
        Long sup = clear ? null : target.id();
        MainView.runAsync(() -> {
            JsonNode r = api.assignPoints(ids, sup);
            Platform.runLater(() -> {
                statusLabel.setText((clear ? "Снято с точек: " : "Назначено точек: ") + r.path("changed").asInt());
                refresh();
            });
        });
    }

    private void importFile() {
        FileChooser fc = new FileChooser();
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel или CSV", "*.xlsx", "*.xls", "*.csv"));
        File f = fc.showOpenDialog(points.getScene().getWindow());
        if (f == null) {
            return;
        }
        MainView.runAsync(() -> {
            JsonNode r = api.importEsmFile(f.getName(), Files.readAllBytes(f.toPath()));
            Platform.runLater(() -> {
                statusLabel.setText("Импорт: точек " + r.path("total").asInt() + ", сопоставлено " + r.path("matched").asInt()
                        + ", назначено супервайзеров " + r.path("assigned").asInt());
                refresh();
            });
        });
    }

    private void runImport() {
        esmStatus.setText("Читаю монитор…");
        MainView.runAsync(() -> {
            JsonNode r = api.runEsmImport();
            Platform.runLater(() -> {
                statusLabel.setText("Монитор ЕСМ: точек " + r.path("total").asInt() + ", сопоставлено " + r.path("matched").asInt());
                refresh();
            });
        });
    }

    private void linkEsm() {
        Map<String, Object> e = esm.getSelectionModel().getSelectedItem();
        Map<String, Object> p = points.getSelectionModel().getSelectedItem();
        if (e == null || p == null) {
            statusLabel.setText("Выберите точку монитора внизу и торговую точку в таблице выше");
            return;
        }
        long esmId = ((Number) e.get("id")).longValue();
        long tp = ((Number) p.get("tradePointId")).longValue();
        MainView.runAsync(() -> {
            api.linkEsmPoint(esmId, tp);
            Platform.runLater(() -> {
                statusLabel.setText("Связано: " + e.get("name") + " → " + p.get("tradePoint"));
                refresh();
            });
        });
    }

    private void saveEsmSettings() {
        Map<String, Object> body = new HashMap<>();
        body.put("enabled", esmEnabled.isSelected());
        body.put("url", esmUrl.getText());
        body.put("login", esmLogin.getText());
        body.put("intervalMinutes", esmInterval.getText());
        if (!esmPassword.getText().isBlank()) {
            body.put("password", esmPassword.getText());
        }
        MainView.runAsync(() -> {
            api.saveEsmImportSettings(body);
            Platform.runLater(() -> {
                esmPassword.clear();
                statusLabel.setText("Подключение к монитору ЕСМ сохранено");
                refresh();
            });
        });
    }

    private static String trimNum(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
