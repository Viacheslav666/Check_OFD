package ru.ofd.marking.client;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import javax.imageio.ImageIO;
import ru.ofd.marking.client.ui.MainView;

/** Снимки вкладки «Супервайзеры» и сводки с фильтром по супервайзеру. Запускать под xvfb против демо-центра. */
public class SupervisorsScreenshot extends Application {

    @Override
    public void start(Stage stage) throws Exception {
        Path out = Path.of(System.getProperty("ofd.screenshots.dir", "artifacts/screenshots"));
        Files.createDirectories(out);
        ClientConfig config = ClientConfig.load();
        ApiClient api = new ApiClient(config);
        MainView main = new MainView(api, config);
        BorderPane root = new BorderPane(main);
        String banner = System.getProperty("ofd.banner", "");
        if (!banner.isBlank()) {
            Label b = new Label(banner);
            b.setMaxWidth(Double.MAX_VALUE);
            b.setStyle("-fx-background-color: #b7791f; -fx-text-fill: white; -fx-font-weight: bold; -fx-padding: 6 16;");
            root.setTop(b);
        }
        Scene scene = new Scene(root, 1600, 900);
        scene.getStylesheets().add(getClass().getResource("/styles.css").toExternalForm());
        stage.setScene(scene);
        stage.show();
        main.selectTab("Супервайзеры");
        new Thread(() -> {
            try {
                Thread.sleep(5000);
                shot(scene, out.resolve("supervisors-tab.png"));
                Platform.runLater(() -> {
                    main.selectTab("Сводка");
                    main.summaryPane().refresh();
                });
                Thread.sleep(4000);
                shot(scene, out.resolve("summary-with-supervisors.png"));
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

    /** Запуск с classpath (без module-path JavaFX). */
    public static final class Launcher {
        public static void main(String[] args) {
            Application.launch(SupervisorsScreenshot.class, args);
        }
    }
}
