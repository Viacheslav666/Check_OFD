package ru.ofd.marking.client;

/** Запуск {@link SummaryScreenshot} с classpath (без module-path JavaFX). */
public final class SummaryScreenshotLauncher {
    private SummaryScreenshotLauncher() {
    }

    public static void main(String[] args) {
        javafx.application.Application.launch(SummaryScreenshot.class, args);
    }
}
