package ru.ofd.agentui;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import ru.ofd.marking.contract.AgentRegistrationDto;
import ru.ofd.marking.ofd.OfdKeyChecker;

/**
 * Точка входа ofd-agent-ui.jar:
 * <pre>
 *   tray                                — значок в трее (автозапуск при входе пользователя)
 *   settings                            — окно настроек (само запросит права администратора)
 *   check --out файл [--inn ИНН,..]     — проверка ключа для установщика; ключ — из OFD_CHECK_KEY или stdin
 *   registration --out файл [--names файл-проверки] [--wait-seconds N]   — файл регистрации для центра
 *   screenshots папка                   — снимки окон с демо-данными (для документации)
 * </pre>
 */
public final class UiMain {
    private UiMain() {
    }

    public static void main(String[] args) throws Exception {
        String cmd = args.length == 0 ? "settings" : args[0];
        Map<String, String> opt = options(args);
        Path dir = opt.containsKey("install-dir") ? Path.of(opt.get("install-dir")) : WinOps.installDir();
        switch (cmd) {
            case "check" -> System.exit(check(opt));
            case "registration" -> System.exit(registration(dir, opt));
            case "tray" -> {
                lookAndFeel();
                AgentConfig cfg = AgentConfig.load(dir);
                TrayApp app = new TrayApp(dir, cfg.port);
                SwingUtilities.invokeAndWait(() -> {
                    try {
                        app.start();
                    } catch (Exception e) {
                        JOptionPane.showMessageDialog(null, "Значок в трее недоступен: " + e.getMessage());
                        System.exit(1);
                    }
                });
            }
            case "settings" -> {
                lookAndFeel();
                AgentConfig cfg = AgentConfig.load(dir);
                boolean writable = WinOps.canWrite(cfg.yml());
                if (!writable && WinOps.isWindows() && !opt.containsKey("no-elevate")) {
                    try {
                        WinOps.openSettingsElevated();
                        return;
                    } catch (Exception ignored) {
                        // покажем окно только для просмотра
                    }
                }
                SwingUtilities.invokeLater(() -> new SettingsWindow(cfg, writable).setVisible(true));
            }
            case "screenshots" -> screenshots(Path.of(args.length > 1 ? args[1] : "screens"));
            case "icon" -> {
                // icon <файл.png> <размер> — значок для сборки .ico установщика
                int size = Integer.parseInt(args.length > 2 ? args[2] : "256");
                ImageIO.write(Icons.app(size), "png", Path.of(args.length > 1 ? args[1] : "icon.png").toFile());
            }
            default -> {
                System.err.println("Неизвестная команда: " + cmd + " (tray | settings | check | registration | screenshots)");
                System.exit(2);
            }
        }
    }

    static Map<String, String> options(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            if (!args[i].startsWith("--")) continue;
            String k = args[i].substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) m.put(k, args[++i]);
            else m.put(k, "true");
        }
        return m;
    }

    /**
     * Проверка ключа для установщика. Результат — UTF-8 (с BOM) построчно: ok=1|0, error=…, org=ИНН\tНазвание\tКасс.
     * Ключ не принимается в командной строке (видна в списке процессов).
     */
    static int check(Map<String, String> opt) throws Exception {
        String key = System.getenv("OFD_CHECK_KEY");
        if (key == null || key.isBlank()) {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            key = in.readLine();
        }
        List<String> inns = AgentConfig.split(opt.getOrDefault("inn", ""));
        OfdKeyChecker.Result r = new OfdKeyChecker(opt.getOrDefault("base-url", "https://ofd.ru")).check(key, inns);
        String text = formatCheck(r);
        if (opt.containsKey("out")) {
            Files.writeString(Path.of(opt.get("out")), "\uFEFF" + text, StandardCharsets.UTF_8);
        } else {
            System.out.print(text);
        }
        return r.ok() ? 0 : 1;
    }

    static String formatCheck(OfdKeyChecker.Result r) {
        StringBuilder b = new StringBuilder();
        b.append("ok=").append(r.ok() ? 1 : 0).append("\r\n");
        if (r.error() != null) b.append("error=").append(r.error().replace("\r", " ").replace("\n", " ")).append("\r\n");
        for (OfdKeyChecker.Org o : r.orgs()) {
            b.append("org=").append(o.inn()).append('\t')
                    .append(o.name() == null ? "" : o.name().replace('\t', ' ').replace("\n", " ")).append('\t')
                    .append(o.kktCount()).append("\r\n");
        }
        return b.toString();
    }

    /** Разбор файла проверки: ИНН → название. */
    static Map<String, String> parseCheckNames(String text) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String line : text.replace("\uFEFF", "").split("\r?\n")) {
            if (!line.startsWith("org=")) continue;
            String[] p = line.substring(4).split("\t", -1);
            if (p.length >= 2 && !p[1].isBlank()) m.put(p[0], p[1]);
        }
        return m;
    }

    static int registration(Path dir, Map<String, String> opt) throws Exception {
        AgentConfig cfg = AgentConfig.load(dir);
        Map<String, String> names = new LinkedHashMap<>();
        if (opt.containsKey("names") && Files.isRegularFile(Path.of(opt.get("names")))) {
            names.putAll(parseCheckNames(Files.readString(Path.of(opt.get("names")), StandardCharsets.UTF_8)));
        }
        String version = null;
        int wait = Integer.parseInt(opt.getOrDefault("wait-seconds", "0"));
        long deadline = System.currentTimeMillis() + wait * 1000L;
        LocalStatusClient client = new LocalStatusClient(cfg.port);
        do {
            try {
                var st = client.fetch();
                version = st.path("version").asText(null);
                Map<String, String> fromAgent = RegistrationBuilder.namesFromStatus(st);
                fromAgent.forEach(names::putIfAbsent);
                if (names.keySet().containsAll(cfg.inns)) break;
            } catch (Exception ignored) {
                // служба ещё стартует
            }
            if (System.currentTimeMillis() < deadline) Thread.sleep(3000);
        } while (System.currentTimeMillis() < deadline);
        AgentRegistrationDto r = RegistrationBuilder.build(cfg, names, RegistrationBuilder.localAddresses(),
                RegistrationBuilder.hostName(), version);
        List<Path> outs = new ArrayList<>();
        for (String o : opt.getOrDefault("out", dir.resolve(AgentRegistrationDto.FILE_NAME).toString()).split(";")) {
            if (!o.isBlank()) outs.add(Path.of(o.trim()));
        }
        for (Path p : outs) {
            RegistrationBuilder.write(r, p);
            System.out.println("registration file: " + p);
        }
        return 0;
    }

    static void lookAndFeel() {
        try {
            if (WinOps.isWindows()) {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } else {
                for (UIManager.LookAndFeelInfo i : UIManager.getInstalledLookAndFeels()) {
                    if ("Nimbus".equals(i.getName())) UIManager.setLookAndFeel(i.getClassName());
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- снимки окон с демо-данными ----------

    static void screenshots(Path out) throws Exception {
        lookAndFeel();
        Files.createDirectories(out);
        SwingUtilities.invokeAndWait(() -> {
            try {
                AgentConfig cfg = new AgentConfig(Path.of("C:\\OFD-Agent"));
                cfg.apiKey = "d3m0-key-not-real-0000";
                cfg.inns = List.of("635001808204", "6316000000");
                cfg.allowedIps = List.of("192.168.31.196");
                SettingsWindow w = new SettingsWindow(cfg, true);
                OrgItem a = new OrgItem("635001808204", "ООО «Северный ветер»");
                a.kktCount = 4;
                OrgItem b = new OrgItem("6316000000", "ИП Иванов Иван Иванович");
                b.kktCount = 1;
                w.demo(List.of(a, b), "d3m0-key-not-real-0000", new OfdKeyChecker.Result(true, null, List.of(
                        new OfdKeyChecker.Org(a.inn, a.name, 4), new OfdKeyChecker.Org(b.inn, b.name, 1))));
                var demo = new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
                        {"orgsText":"ООО «Северный ветер», ИП Иванов Иван Иванович","kktCount":5,"receiptsStored":18234,
                         "allowedIps":["192.168.31.196"],"version":"2.2.0","cron":"0 */15 * * * *",
                         "orgs":[{"inn":"635001808204","name":"ООО «Северный ветер»"}]}""");
                LocalStatusClient.Snapshot ok = new LocalStatusClient.Snapshot(LocalStatusClient.Health.OK, "Работает",
                        demo.get("orgsText").asText(), Instant.now().minusSeconds(240), null, demo);
                w.applySnapshot(ok);
                w.setVisible(true);
                w.validate();
                save(w.getContentPane(), out.resolve("settings.png"));
                w.dispose();

                TrayApp tray = new TrayApp(Path.of("C:\\OFD-Agent"), 18500);
                tray.apply(ok);
                javax.swing.JFrame f = new javax.swing.JFrame();
                f.setUndecorated(true);
                javax.swing.JPanel p = new javax.swing.JPanel(new java.awt.BorderLayout());
                p.setBackground(new Color(0x1F, 0x2A, 0x36));
                f.setContentPane(p);
                f.setSize(420, 330);
                f.setVisible(true);
                tray.menu().show(p, 20, 20);
                javax.swing.JLabel tip = new javax.swing.JLabel("<html><div style='padding:4px'>"
                        + LocalStatusClient.tooltip(ok).replace("\n", "<br>") + "</div></html>");
                tip.setOpaque(true);
                tip.setBackground(new Color(0xFF, 0xFF, 0xE1));
                tip.setBorder(javax.swing.BorderFactory.createLineBorder(Color.GRAY));
                p.add(tip, java.awt.BorderLayout.SOUTH);
                javax.swing.JPanel icons = new javax.swing.JPanel();
                icons.setOpaque(false);
                for (LocalStatusClient.Health h : LocalStatusClient.Health.values()) {
                    icons.add(new javax.swing.JLabel(new javax.swing.ImageIcon(Icons.status(h, 32))));
                }
                p.add(icons, java.awt.BorderLayout.EAST);
                f.validate();
                saveWithPopup(f, tray.menu(), out.resolve("tray-menu.png"));
                tray.menu().setVisible(false);
                f.dispose();

                StatusPanel sp = new StatusPanel(ok, 18500);
                javax.swing.JFrame sf = new javax.swing.JFrame("Статус агента ОФД");
                sf.setContentPane(sp);
                sf.pack();
                sf.setVisible(true);
                save(sp, out.resolve("status.png"));
                sf.dispose();
                for (LocalStatusClient.Health h : LocalStatusClient.Health.values()) {
                    ImageIO.write(Icons.status(h, 64), "png", out.resolve("icon-" + h.name().toLowerCase() + ".png").toFile());
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        System.exit(0);
    }

    private static void save(Component c, Path file) throws Exception {
        BufferedImage img = new BufferedImage(c.getWidth(), c.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        c.paint(g);
        g.dispose();
        ImageIO.write(img, "png", file.toFile());
    }

    private static void saveWithPopup(javax.swing.JFrame f, javax.swing.JPopupMenu menu, Path file) throws Exception {
        java.awt.Container p = f.getContentPane();
        BufferedImage img = new BufferedImage(p.getWidth(), p.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        p.paint(g);
        menu.pack();
        java.awt.Dimension d = menu.getPreferredSize();
        menu.setSize(d);
        menu.doLayout();
        Graphics2D g2 = (Graphics2D) g.create(20, 20, d.width, d.height);
        menu.paint(g2);
        g2.dispose();
        g.dispose();
        ImageIO.write(img, "png", file.toFile());
    }
}
