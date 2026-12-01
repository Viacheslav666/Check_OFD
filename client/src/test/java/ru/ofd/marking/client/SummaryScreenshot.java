package ru.ofd.marking.client;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javax.imageio.ImageIO;
import ru.ofd.marking.client.ui.MainView;
import ru.ofd.marking.client.ui.SummaryPane;

/** Снимки вкладки «Сводка» (По ТТ / По юрлицам) для отчёта. Запускать под xvfb против демо-центра. */
public class SummaryScreenshot extends Application {

    @Override
    public void start(Stage stage) throws Exception {
        Path out = Path.of(System.getProperty("ofd.screenshots.dir", "artifacts/screenshots"));
        Files.createDirectories(out);
        ClientConfig config = ClientConfig.load();
        ApiClient api = new ApiClient(config);
        MainView main = new MainView(api, config);
        String banner = System.getProperty("ofd.banner", "");
        BorderPane root = new BorderPane(main);
        if (!banner.isBlank()) {
            Label b = new Label(banner);
            b.setMaxWidth(Double.MAX_VALUE);
            b.setStyle("-fx-background-color: #b7791f; -fx-text-fill: white; -fx-font-weight: bold; -fx-padding: 6 16;");
            root.setTop(b);
        }
        Scene scene = new Scene(root, 1600, 760);
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
        stage.setScene(scene);
        stage.show();
        main.selectTab(0);
        main.summaryPane().refresh();
        new Thread(() -> {
            try {
                Thread.sleep(4000);
                shot(scene, out.resolve("summary-tt-rating.png"));
                Platform.runLater(() -> main.summaryPane().showView(SummaryPane.VIEW_ORGS));
                Thread.sleep(3000);
                shot(scene, out.resolve("summary-legal-entities.png"));
                Thread.sleep(500);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                Platform.exit();
            }
        }, "shot").start();
    }

    private static void shot(Scene scene, Path file) throws Exception {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                WritableImage img = scene.snapshot(null);
                File f = file.toFile();
                ImageIO.write(SwingFXUtils.fromFXImage(img, null), "png", f);
                System.out.println("Wrote " + f.getAbsolutePath());
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                done.countDown();
            }
        });
        done.await();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
