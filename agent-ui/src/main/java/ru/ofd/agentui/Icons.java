package ru.ofd.agentui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/** Значок агента: «чек» на цветном круге (зелёный — работает, красный — ошибка, серый — нет данных). */
public final class Icons {
    private Icons() {
    }

    public static final Color GREEN = new Color(0x2E, 0xA0, 0x43);
    public static final Color RED = new Color(0xD1, 0x34, 0x38);
    public static final Color GREY = new Color(0x8A, 0x8A, 0x8A);

    public static Color color(LocalStatusClient.Health h) {
        return switch (h) {
            case OK -> GREEN;
            case ERROR -> RED;
            default -> GREY;
        };
    }

    public static BufferedImage status(LocalStatusClient.Health h, int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(color(h));
        g.fillOval(0, 0, size - 1, size - 1);
        // белый «чек» (листок с полосками)
        int w = Math.round(size * 0.46f);
        int hh = Math.round(size * 0.60f);
        int x = (size - w) / 2;
        int y = (size - hh) / 2;
        g.setColor(Color.WHITE);
        g.fillRoundRect(x, y, w, hh, Math.max(2, size / 10), Math.max(2, size / 10));
        g.setColor(color(h));
        g.setStroke(new BasicStroke(Math.max(1f, size / 16f)));
        for (int i = 1; i <= 3; i++) {
            int ly = y + hh * i / 4;
            g.drawLine(x + w / 5, ly, x + w - w / 5, ly);
        }
        g.dispose();
        return img;
    }

    /** Значок приложения для окон (зелёный). */
    public static BufferedImage app(int size) {
        return status(LocalStatusClient.Health.OK, size);
    }

    static Font small(Font base) {
        return base.deriveFont(Math.max(10f, base.getSize2D() - 1.5f));
    }
}
