package ru.ofd.marking.client.ui;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import ru.ofd.marking.client.ApiClient;

/** Справочник «имя + цена → объём» и очередь неизвестных пар. */
public class PetVolumePane {

    private final ApiClient api;
    private final Label statusLabel;
    private final TableView<Map<String, Object>> rules = MainView.mapTable();
    private final TableView<Map<String, Object>> unknown = MainView.mapTable();
    private final TextField inn = new TextField();
    private final TextField name = new TextField();
    private final TextField price = new TextField();
    private final TextField liters = new TextField();
    private final TextField comment = new TextField();
    private final CheckBox active = new CheckBox("Активно");
    private Long editingId;

    public PetVolumePane(ApiClient api, Label statusLabel) {
        this.api = api;
        this.statusLabel = statusLabel;
        active.setSelected(true);
    }

    public BorderPane build() {
        MainView.setupColumns(rules, "inn:ИНН", "nameNorm:Имя", "priceRubles:Цена, ₽", "liters:Литры", "active:Активно", "comment:Комментарий");
        MainView.setupColumns(unknown, "orgName:Юрлицо", "inn:ИНН", "name:Имя", "priceRubles:Цена, ₽", "receipts:Чеков");
        rules.getSelectionModel().selectedItemProperty().addListener((o, a, row) -> {
            if (row == null) return;
            editingId = row.get("id") == null ? null : ((Number) row.get("id")).longValue();
            inn.setText(str(row.get("inn")));
            name.setText(str(row.get("nameNorm")));
            price.setText(str(row.get("priceRubles")));
            liters.setText(str(row.get("liters")));
            comment.setText(str(row.get("comment")));
            active.setSelected(!Boolean.FALSE.equals(row.get("active")));
        });
        unknown.setOnMouseClicked(e -> {
            Map<String, Object> row = unknown.getSelectionModel().getSelectedItem();
            if (row == null) return;
            editingId = null;
            inn.setText(str(row.get("inn")));
            name.setText(str(row.get("name")));
            price.setText(str(row.get("priceRubles")));
        });
        Button add = new Button("Новое");
        add.setOnAction(e -> { editingId = null; inn.clear(); name.clear(); price.clear(); liters.clear(); comment.clear(); });
        Button save = new Button("Сохранить");
        save.setOnAction(e -> save());
        Button recompute = new Button("Пересчитать чеки");
        recompute.setOnAction(e -> MainView.runAsync(() -> {
            api.recomputeTara();
            Platform.runLater(() -> statusLabel.setText("Пересчёт тары выполнен"));
            refresh();
        }));
        HBox form = new HBox(8, new Label("ИНН"), inn, new Label("Имя"), name, new Label("Цена"), price,
                new Label("Литры"), liters, comment, active, add, save, recompute);
        form.setPadding(new Insets(8, 0, 0, 0));
        inn.setPrefColumnCount(12);
        name.setPrefColumnCount(16);
        VBox top = new VBox(8, MainView.title("Справочник объёмов ПЭТ"), form, new Label("Неизвестные пары имя+цена"));
        top.setPadding(new Insets(16));
        VBox center = new VBox(8, rules, unknown);
        center.setPadding(new Insets(0, 16, 16, 16));
        BorderPane p = new BorderPane();
        p.setTop(top);
        p.setCenter(center);
        return p;
    }

    public void refresh() {
        MainView.runAsync(() -> {
            List<Map<String, Object>> ruleRows = api.petVolumes();
            List<Map<String, Object>> unknownRows = api.unknownPet();
            Platform.runLater(() -> {
                rules.setItems(FXCollections.observableArrayList(ruleRows));
                unknown.setItems(FXCollections.observableArrayList(unknownRows));
            });
        });
    }

    private void save() {
        Map<String, Object> body = new HashMap<>();
        body.put("inn", inn.getText().trim());
        body.put("nameNorm", name.getText().trim());
        body.put("priceRubles", new java.math.BigDecimal(price.getText().trim().replace(',', '.')));
        body.put("liters", new java.math.BigDecimal(liters.getText().trim().replace(',', '.')));
        body.put("active", active.isSelected());
        body.put("comment", comment.getText());
        Long id = editingId;
        MainView.runAsync(() -> {
            api.savePetVolume(body, id);
            Platform.runLater(() -> statusLabel.setText("Правило объёма сохранено"));
            refresh();
        });
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }
}
