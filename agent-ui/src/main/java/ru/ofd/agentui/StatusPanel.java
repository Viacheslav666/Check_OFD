package ru.ofd.agentui;

import com.fasterxml.jackson.databind.JsonNode;
import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JPanel;

/** Окно «Статус»: состояние службы, юрлица по названию, последняя синхронизация, ошибка. */
public class StatusPanel extends JPanel {

    public StatusPanel(LocalStatusClient.Snapshot s, int port) {
        super(new GridBagLayout());
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(3, 4, 3, 10);
        JLabel head = new JLabel(s.headline(), new ImageIcon(Icons.status(s.health(), 28)), JLabel.LEFT);
        head.setFont(head.getFont().deriveFont(java.awt.Font.BOLD, head.getFont().getSize2D() + 2f));
        c.gridwidth = 2;
        add(head, c);
        c.gridwidth = 1;
        JsonNode r = s.raw();
        row(c, 1, "Юрлица:", s.orgsText() == null || s.orgsText().isBlank() ? "—" : s.orgsText());
        row(c, 2, "Последняя синхронизация:", LocalStatusClient.human(s.lastSuccess()));
        row(c, 3, "Касс / чеков на агенте:", r == null ? "—" : r.path("kktCount").asText() + " / " + r.path("receiptsStored").asText());
        row(c, 4, "IP центра (белый список):", r == null ? "—" : String.join(", ", iter(r.path("allowedIps"))));
        row(c, 5, "Порт агента:", String.valueOf(port));
        row(c, 6, "Версия:", r == null ? "—" : r.path("version").asText("—"));
        if (s.lastError() != null) {
            JLabel l = new JLabel("<html><div style='width:360px'>" + SettingsWindow.esc(s.lastError()) + "</div></html>");
            l.setForeground(Icons.RED);
            c.gridy = 7;
            c.gridx = 0;
            add(new JLabel("Ошибка:"), c);
            c.gridx = 1;
            add(l, c);
        }
    }

    private void row(GridBagConstraints c, int y, String k, String v) {
        c.gridy = y;
        c.gridx = 0;
        JLabel kl = new JLabel(k);
        kl.setForeground(new Color(0x60, 0x60, 0x60));
        add(kl, c);
        c.gridx = 1;
        add(new JLabel("<html><div style='width:360px'>" + SettingsWindow.esc(v) + "</div></html>"), c);
    }

    private static java.util.List<String> iter(JsonNode a) {
        java.util.List<String> l = new java.util.ArrayList<>();
        a.forEach(n -> l.add(n.asText()));
        return l;
    }
}
