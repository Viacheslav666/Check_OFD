package ru.ofd.marking.client.ui;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import ru.ofd.marking.client.ApiClient;

/** Экран «Тара и разлив»: классы чеков, литры и сальдо. */
public class TaraPane {

    private final ApiClient api;
    private final Label statusLabel;
    private final TableView<Map<String, Object>> table = MainView.mapTable();
    private final TextField inn = new TextField();
    private final ComboBox<String> klass = new ComboBox<>();
    private final TextArea detail = new TextArea();

    public TaraPane(ApiClient api, Label statusLabel) {
        this.api = api;
        this.statusLabel = statusLabel;
    }

    public BorderPane build() {
        MainView.setupColumns(table, "docDateTime:Время", "tradePoint:ТТ", "orgName:Юрлицо", "docNumber:ФД",
                "beerLiters:Пиво, л", "petCapacityLiters:ПЭТ, л", "saldoLiters:Сальдо, л", "taraClass:Класс");
        klass.getItems().setAll("", "ok", "pet_over", "beer_over", "unknown_volume");
        klass.setValue("");
        inn.setPromptText("ИНН юрлица (фильтр)");
        Button load = new Button("Показать");
        load.setOnAction(e -> refresh());
        table.setOnMouseClicked(e -> {
            Map<String, Object> row = table.getSelectionModel().getSelectedItem();
            if (row == null || row.get("receiptId") == null) {
                return;
            }
            long id = ((Number) row.get("receiptId")).longValue();
            MainView.runAsync(() -> {
                JsonNode node = api.receipt(id);
                Platform.runLater(() -> detail.setText(node.toPrettyString()));
            });
        });
        detail.setEditable(false);
        detail.setPrefRowCount(8);
        HBox filters = new HBox(8, new Label("Юрлицо"), inn, new Label("Класс"), klass, load);
        VBox top = new VBox(8, MainView.title("Тара и разлив"), filters);
        top.setPadding(new Insets(16));
        BorderPane p = new BorderPane();
        p.setTop(top);
        p.setCenter(table);
        p.setBottom(detail);
        BorderPane.setMargin(table, new Insets(0, 16, 8, 16));
        BorderPane.setMargin(detail, new Insets(0, 16, 16, 16));
        return p;
    }

    public void refresh() {
        String innValue = inn.getText();
        String classValue = klass.getValue();
        MainView.runAsync(() -> {
            JsonNode page = api.taraReceipts(innValue, classValue);
            List<Map<String, Object>> rows = new ArrayList<>();
            if (page.isArray()) {
                for (JsonNode n : page) {
                    rows.add(MainView.apiMapper(n));
                }
            }
            Platform.runLater(() -> {
                table.setItems(FXCollections.observableArrayList(rows));
                statusLabel.setText("Тара: " + rows.size() + " чеков");
            });
        });
    }
}
