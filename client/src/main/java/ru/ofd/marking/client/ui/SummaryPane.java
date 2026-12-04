package ru.ofd.marking.client.ui;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import ru.ofd.marking.client.ApiClient;

/**
 * Сводка с переключателем «По юрлицам / По ТТ». В разрезе ТТ — рейтинг точек: место 1 — худшая
 * (самая высокая доля чеков без марки среди чеков с товаром маркируемых групп). Период и юрлицо фильтруют обе таблицы.
 */
public class SummaryPane {

    public static final String VIEW_POINTS = "trade-points";
    public static final String VIEW_ORGS = "legal-entities";
    static final ZoneId ZONE = ZoneId.of("Europe/Samara");

    /** ключ;заголовок;ширина */
    static final List<String[]> POINT_COLUMNS = List.of(
            c("rank", "Место", 60), c("tradePoint", "Торговая точка", 330), c("orgName", "Юрлицо", 150),
            c("supervisorName", "Супервайзер", 130),
            c("kkts", "ККТ", 135), c("receipts", "Чеков", 70), c("markedReceipts", "С маркой", 80),
            c("markedReceiptsPercent", "С маркой, %", 90),
            c("markedGroupReceipts", "Чеков марк. групп", 125), c("unmarkedGroupReceipts", "Чеков без марки", 115),
            c("unmarkedPercent", "Доля без марки, %", 125),
            c("markedGroupItems", "Поз. марк. групп", 115), c("unmarkedItems", "Поз. без марки", 105),
            c("beerUnmarked", "Пиво без марки", 105), c("petOver", "Лишняя тара", 90),
            c("beerOver", "Пива > тары", 90), c("revenueRub", "Выручка, ₽", 110));

    static final List<String[]> ORG_COLUMNS = List.of(
            c("rank", "Место", 60), c("orgName", "Юрлицо", 230), c("tradePoints", "ТТ", 60),
            c("receipts", "Чеков", 70), c("markedReceipts", "С маркой", 80),
            c("markedReceiptsPercent", "С маркой, %", 90),
            c("markedGroupReceipts", "Чеков марк. групп", 125), c("unmarkedGroupReceipts", "Чеков без марки", 115),
            c("unmarkedPercent", "Доля без марки, %", 125),
            c("markedGroupItems", "Поз. марк. групп", 115), c("unmarkedItems", "Поз. без марки", 105),
            c("beerUnmarked", "Пиво без марки", 105), c("petOver", "Лишняя тара", 90),
            c("beerOver", "Пива > тары", 90), c("revenueRub", "Выручка, ₽", 110));

    /** id: null — все, 0 — без супервайзера. */
    record SupOption(Long id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    record OrgOption(String inn, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final ApiClient api;
    private final Label statusLabel;
    private final int defaultDays;
    private final ToggleGroup viewGroup = new ToggleGroup();
    private final ToggleButton byOrg = new ToggleButton("По юрлицам");
    private final ToggleButton byPoint = new ToggleButton("По ТТ");
    private final DatePicker fromPicker = new DatePicker();
    private final DatePicker toPicker = new DatePicker();
    private final ComboBox<OrgOption> org = new ComboBox<>();
    private final ComboBox<SupOption> supervisor = new ComboBox<>();
    private final ComboBox<String> order = new ComboBox<>();
    private final TableView<Map<String, Object>> table = new TableView<>();
    private final Label hint = new Label();
    private final Label totals = new Label();

    public SummaryPane(ApiClient api, Label statusLabel, int defaultDays) {
        this.api = api;
        this.statusLabel = statusLabel;
        this.defaultDays = Math.max(1, defaultDays);
    }

    public BorderPane build() {
        byOrg.setToggleGroup(viewGroup);
        byPoint.setToggleGroup(viewGroup);
        byPoint.setSelected(true);
        byOrg.getStyleClass().add("view-toggle");
        byPoint.getStyleClass().add("view-toggle");
        viewGroup.selectedToggleProperty().addListener((obs, old, now) -> {
            if (now == null) {
                old.setSelected(true);
                return;
            }
            refresh();
        });
        LocalDate today = LocalDate.now(ZONE);
        fromPicker.setValue(today.minusDays(defaultDays - 1L));
        toPicker.setValue(today);
        javafx.util.StringConverter<LocalDate> ru = new javafx.util.StringConverter<>() {
            private final java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");

            @Override
            public String toString(LocalDate d) {
                return d == null ? "" : f.format(d);
            }

            @Override
            public LocalDate fromString(String s) {
                return s == null || s.isBlank() ? null : LocalDate.parse(s.trim(), f);
            }
        };
        fromPicker.setConverter(ru);
        toPicker.setConverter(ru);
        fromPicker.setPrefWidth(130);
        toPicker.setPrefWidth(130);
        org.getItems().setAll(new OrgOption("", "Все юрлица"));
        org.getSelectionModel().selectFirst();
        org.setPrefWidth(220);
        supervisor.getItems().setAll(new SupOption(null, "Все супервайзеры"));
        supervisor.getSelectionModel().selectFirst();
        supervisor.setPrefWidth(180);
        supervisor.setOnAction(e -> {
            if (!updatingSupervisors) {
                refresh();
            }
        });
        order.getItems().setAll("Сначала худшие", "Сначала лучшие");
        order.getSelectionModel().selectFirst();
        order.setOnAction(e -> refresh());
        Button show = new Button("Показать");
        show.setDefaultButton(true);
        show.setOnAction(e -> refresh());
        Button excel = new Button("Excel");
        excel.setOnAction(e -> export("xlsx"));
        Button csv = new Button("CSV");
        csv.setOnAction(e -> export("csv"));

        HBox toggle = new HBox(0, byOrg, byPoint);
        HBox filters = new HBox(8, toggle, sep(), new Label("Период с"), fromPicker, new Label("по"), toPicker,
                new Label("Юрлицо"), org, new Label("Супервайзер"), supervisor, new Label("Порядок"), order, show,
                sep(), excel, csv);
        filters.setAlignment(Pos.CENTER_LEFT);
        hint.getStyleClass().add("hint");
        hint.setWrapText(true);
        hint.setText(defaultHint());
        totals.getStyleClass().add("hint");
        VBox top = new VBox(8, MainView.title("Сводка"), filters, hint);
        top.setPadding(new Insets(16));
        table.setPlaceholder(new Label("Нет чеков за период"));
        table.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
        setColumns(POINT_COLUMNS);
        BorderPane p = new BorderPane();
        p.setTop(top);
        p.setCenter(table);
        VBox bottom = new VBox(totals);
        bottom.setPadding(new Insets(0, 16, 12, 16));
        p.setBottom(bottom);
        BorderPane.setMargin(table, new Insets(0, 16, 8, 16));
        return p;
    }

    private static Separator sep() {
        Separator s = new Separator(javafx.geometry.Orientation.VERTICAL);
        s.setPadding(new Insets(0, 4, 0, 4));
        return s;
    }

    static String defaultHint() {
        return "Рейтинг: место 1 — худшая точка. Доля без марки = чеков с товаром маркируемых групп, в которых нет ни одной марки "
                + "/ всех чеков с товаром этих групп (пиво, табак, никотин, вода, молочка, соки). Учитываются продажи, "
                + "возвраты — по настройке тары. «—» — за период не было продаж маркируемых групп. "
                + "Клик по заголовку сортирует по любому столбцу.";
    }

    public String view() {
        return byOrg.isSelected() ? VIEW_ORGS : VIEW_POINTS;
    }

    public void showView(String view) {
        (VIEW_ORGS.equals(view) ? byOrg : byPoint).setSelected(true);
    }

    String dir() {
        return order.getSelectionModel().getSelectedIndex() == 1 ? "asc" : "desc";
    }

    Instant from() {
        LocalDate d = fromPicker.getValue() == null ? LocalDate.now(ZONE).minusDays(defaultDays - 1L) : fromPicker.getValue();
        return d.atStartOfDay(ZONE).toInstant();
    }

    Instant to() {
        LocalDate d = toPicker.getValue() == null ? LocalDate.now(ZONE) : toPicker.getValue();
        return d.plusDays(1).atStartOfDay(ZONE).toInstant();
    }

    Long supervisorId() {
        SupOption o = supervisor.getValue();
        return o == null ? null : o.id();
    }

    private boolean updatingSupervisors;

    private void updateSupervisors(List<Map<String, Object>> list) {
        Long selected = supervisorId();
        List<SupOption> options = new ArrayList<>();
        options.add(new SupOption(null, "Все супервайзеры"));
        options.add(new SupOption(0L, "Без супервайзера"));
        for (Map<String, Object> s : list) {
            options.add(new SupOption(((Number) s.get("id")).longValue(), String.valueOf(s.get("name"))));
        }
        updatingSupervisors = true;
        try {
            supervisor.getItems().setAll(options);
            supervisor.getSelectionModel().select(options.stream()
                    .filter(o -> java.util.Objects.equals(o.id(), selected)).findFirst().orElse(options.get(0)));
        } finally {
            updatingSupervisors = false;
        }
    }

    String inn() {
        OrgOption o = org.getValue();
        return o == null ? "" : o.inn();
    }

    public void refresh() {
        String view = view();
        Instant from = from();
        Instant to = to();
        String inn = inn();
        String dir = dir();
        Long sup = supervisorId();
        MainView.runAsync(() -> {
            List<Map<String, Object>> rows = api.summary(view, from, to, inn, null, dir, sup);
            List<Map<String, Object>> sups;
            try {
                sups = api.supervisors();
            } catch (Exception e) {
                sups = null;   // старый центр без супервайзеров
            }
            List<Map<String, Object>> supList = sups;
            List<Map<String, Object>> orgs = VIEW_ORGS.equals(view) && inn.isBlank()
                    ? rows : api.summary(VIEW_ORGS, from, to, null, null, null);
            String method = null;
            try {
                JsonNode m = api.summaryMethod();
                List<String> groups = new ArrayList<>();
                m.path("markedGroupsRu").forEach(g -> groups.add(g.asText()));
                method = "Маркируемые группы: " + String.join(", ", groups) + ". " + m.path("formula").asText("");
            } catch (Exception ignored) {
                // старый центр без описания метода — оставляем подсказку по умолчанию
            }
            String methodText = method;
            Platform.runLater(() -> {
                updateOrgs(orgs);
                if (supList != null) {
                    updateSupervisors(supList);
                }
                supervisor.setDisable(VIEW_ORGS.equals(view));
                setColumns(VIEW_ORGS.equals(view) ? ORG_COLUMNS : POINT_COLUMNS);
                table.getSortOrder().clear();
                table.setItems(FXCollections.observableArrayList(rows));
                if (methodText != null) {
                    hint.setText(methodText + " Клик по заголовку сортирует по любому столбцу.");
                }
                totals.setText(totalsText(rows, VIEW_ORGS.equals(view)));
                statusLabel.setText("Сводка: " + rows.size() + (VIEW_ORGS.equals(view) ? " юрлиц" : " ТТ"));
            });
        });
    }

    static String totalsText(List<Map<String, Object>> rows, boolean orgs) {
        long receipts = 0;
        long items = 0;
        long unmarked = 0;
        long rated = 0;
        for (Map<String, Object> r : rows) {
            receipts += num(r.get("receipts"));
            items += num(r.get("markedGroupReceipts"));
            unmarked += num(r.get("unmarkedGroupReceipts"));
            if (r.get("rank") != null) {
                rated++;
            }
        }
        String share = items == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", unmarked * 100.0 / items);
        return (orgs ? "Юрлиц: " : "ТТ: ") + rows.size() + " (в рейтинге " + rated + "), чеков " + receipts
                + ", чеков с маркируемыми группами " + items + ", из них без марки " + unmarked + " (" + share + ")";
    }

    private void updateOrgs(List<Map<String, Object>> orgRows) {
        String selected = inn();
        List<OrgOption> options = new ArrayList<>();
        options.add(new OrgOption("", "Все юрлица"));
        for (Map<String, Object> r : orgRows) {
            String inn = r.get("inns") == null ? "" : String.valueOf(r.get("inns"));
            if (!inn.isBlank() && !inn.contains(",")) {
                options.add(new OrgOption(inn, String.valueOf(r.get("orgName"))));
            }
        }
        options.subList(1, options.size()).sort(Comparator.comparing(OrgOption::label, String.CASE_INSENSITIVE_ORDER));
        if (selected != null && !selected.isBlank() && options.stream().noneMatch(o -> o.inn().equals(selected))) {
            options.add(new OrgOption(selected, "ИНН " + selected));
        }
        org.getItems().setAll(options);
        org.getSelectionModel().select(options.stream().filter(o -> o.inn().equals(selected)).findFirst()
                .orElse(options.get(0)));
    }

    private void setColumns(List<String[]> specs) {
        table.getColumns().clear();
        for (String[] spec : specs) {
            String key = spec[0];
            TableColumn<Map<String, Object>, Object> col = new TableColumn<>(spec[1]);
            col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue().get(key)));
            col.setComparator(SummaryPane::compareValues);
            col.setPrefWidth(Double.parseDouble(spec[2]));
            col.setCellFactory(c -> new TableCell<>() {
                @Override
                protected void updateItem(Object item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty ? null : format(key, item));
                    getStyleClass().remove("bad-share");
                    Map<String, Object> row = getTableRow() == null ? null : getTableRow().getItem();
                    if (!empty && "unmarkedPercent".equals(key) && isTop3(row)) {
                        getStyleClass().add("bad-share");
                    }
                }
            });
            if (!"tradePoint".equals(key) && !"orgName".equals(key) && !"kkts".equals(key) && !"supervisorName".equals(key)) {
                col.setStyle("-fx-alignment: CENTER-RIGHT;");
            }
            table.getColumns().add(col);
        }
    }

    static String format(String key, Object v) {
        if (v == null) {
            return "rank".equals(key) || key.toLowerCase(Locale.ROOT).contains("percent") ? "—" : "";
        }
        if (v instanceof Number n && key.toLowerCase(Locale.ROOT).contains("percent")) {
            return String.format(Locale.ROOT, "%.1f", n.doubleValue());
        }
        if (v instanceof Number n && "revenueRub".equals(key)) {
            return String.format(Locale.forLanguageTag("ru"), "%,.2f", n.doubleValue());
        }
        return String.valueOf(v);
    }

    /** Числа — по значению, строки — без учёта регистра, пустые всегда в конце списка по возрастанию. */
    static int compareValues(Object a, Object b) {
        if (a == null || b == null) {
            return a == null ? (b == null ? 0 : 1) : -1;
        }
        if (a instanceof Number x && b instanceof Number y) {
            return Double.compare(x.doubleValue(), y.doubleValue());
        }
        return String.valueOf(a).compareToIgnoreCase(String.valueOf(b));
    }

    /** Три худших места выделяются в столбце доли. */
    static boolean isTop3(Map<String, Object> row) {
        return row != null && row.get("rank") instanceof Number n && n.intValue() <= 3
                && row.get("unmarkedPercent") instanceof Number p && p.doubleValue() > 0;
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0;
    }

    public void export(String format) {
        String view = view();
        String base = VIEW_ORGS.equals(view) ? "ofd-summary-legal" : "ofd-summary-tt";
        FileChooser fc = new FileChooser();
        fc.setInitialFileName(base + "." + format);
        fc.getExtensionFilters().add("csv".equals(format)
                ? new FileChooser.ExtensionFilter("CSV", "*.csv")
                : new FileChooser.ExtensionFilter("Excel", "*.xlsx"));
        File file = fc.showSaveDialog(table.getScene().getWindow());
        if (file == null) {
            return;
        }
        Instant from = from();
        Instant to = to();
        String inn = inn();
        String dir = dir();
        Long sup = supervisorId();
        MainView.runAsync(() -> {
            try {
                Files.write(file.toPath(), api.summaryExport(view, format, from, to, inn, null, dir, sup));
                Platform.runLater(() -> statusLabel.setText("Экспорт: " + file.getName()));
            } catch (Exception ex) {
                Platform.runLater(() -> statusLabel.setText("Экспорт ошибка: " + ex.getMessage()));
            }
        });
    }

    private static String[] c(String key, String title, int width) {
        return new String[] {key, title, String.valueOf(width)};
    }
}
