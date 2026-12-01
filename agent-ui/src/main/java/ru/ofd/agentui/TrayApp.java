package ru.ofd.agentui;

import java.awt.AWTException;
import java.awt.Dimension;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import ru.ofd.marking.contract.AgentRegistrationDto;

/**
 * Значок агента в трее: цвет — состояние (зелёный/красный/серый), подсказка — юрлица и время последней синхронизации.
 * Меню: Открыть настройки, Статус, Перезапустить службу, Открыть логи, Сохранить файл регистрации, Выход.
 */
public class TrayApp {

    private final Path installDir;
    private final int port;
    private final LocalStatusClient client;
    private volatile LocalStatusClient.Snapshot last;
    private TrayIcon icon;
    private final JPopupMenu menu = new JPopupMenu();
    private final JMenuItem header = new JMenuItem("Агент ОФД");
    private final ScheduledExecutorService poll = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tray-poll");
        t.setDaemon(true);
        return t;
    });

    public TrayApp(Path installDir, int port) {
        this.installDir = installDir;
        this.port = port;
        this.client = new LocalStatusClient(port);
        buildMenu();
    }

    public JPopupMenu menu() {
        return menu;
    }

    void buildMenu() {
        header.setEnabled(false);
        menu.add(header);
        menu.addSeparator();
        add("Открыть настройки", this::openSettings);
        add("Статус", this::showStatus);
        add("Перезапустить службу", this::restart);
        add("Открыть логи", this::openLogs);
        add("Сохранить файл регистрации…", this::saveRegistration);
        menu.addSeparator();
        add("Выход", this::exit);
    }

    private void add(String text, Runnable action) {
        JMenuItem i = new JMenuItem(text);
        i.addActionListener(e -> action.run());
        menu.add(i);
    }

    public void start() throws AWTException {
        if (!SystemTray.isSupported()) {
            throw new AWTException("Системный трей недоступен");
        }
        icon = new TrayIcon(Icons.status(LocalStatusClient.Health.UNKNOWN, 16), "Агент ОФД");
        icon.setImageAutoSize(true);
        // JPopupMenu (а не AWT PopupMenu): нормальная кириллица и тот же вид, что в окнах.
        JWindow anchor = new JWindow();
        anchor.setAlwaysOnTop(true);
        icon.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger() || SwingUtilities.isRightMouseButton(e)) {
                    anchor.setLocation(e.getX(), e.getY());
                    anchor.setSize(new Dimension(1, 1));
                    anchor.setVisible(true);
                    menu.show(anchor.getContentPane(), 0, 0);
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() >= 2) showStatus();
            }
        });
        menu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
            }

            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
                anchor.setVisible(false);
            }

            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
                anchor.setVisible(false);
            }
        });
        SystemTray.getSystemTray().add(icon);
        poll.scheduleWithFixedDelay(this::refresh, 0, 15, TimeUnit.SECONDS);
    }

    void refresh() {
        LocalStatusClient.Snapshot s = client.snapshot();
        LocalStatusClient.Snapshot prev = last;
        last = s;
        SwingUtilities.invokeLater(() -> apply(s));
        if (icon != null && prev != null && prev.health() != s.health() && s.health() == LocalStatusClient.Health.ERROR) {
            icon.displayMessage("Агент ОФД", s.headline() + (s.lastError() == null ? "" : ": " + s.lastError()),
                    TrayIcon.MessageType.WARNING);
        }
    }

    void apply(LocalStatusClient.Snapshot s) {
        header.setText("Агент ОФД — " + s.headline());
        if (icon != null) {
            icon.setImage(Icons.status(s.health(), 16));
            icon.setToolTip(LocalStatusClient.tooltip(s));
        }
    }

    void openSettings() {
        try {
            WinOps.openSettingsElevated();
        } catch (Exception e) {
            error("Не удалось открыть настройки: " + e.getMessage());
        }
    }

    void showStatus() {
        LocalStatusClient.Snapshot s = last != null ? last : client.snapshot();
        StatusPanel p = new StatusPanel(s, port);
        JOptionPane pane = new JOptionPane(p, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null,
                new Object[] {"Закрыть"});
        JDialog d = pane.createDialog("Статус агента ОФД");
        d.setIconImage(Icons.app(64));
        d.setAlwaysOnTop(true);
        d.setVisible(true);
    }

    void restart() {
        int a = JOptionPane.showConfirmDialog(null, "Перезапустить службу агента ОФД?\nСбор чеков прервётся на ~30 секунд.",
                "Перезапуск службы", JOptionPane.OK_CANCEL_OPTION);
        if (a != JOptionPane.OK_OPTION) return;
        try {
            WinOps.restartService();
        } catch (Exception e) {
            error("Не удалось перезапустить службу: " + e.getMessage());
        }
    }

    void openLogs() {
        try {
            WinOps.openLogs(installDir.resolve("data").resolve("ofd-agent.log"));
        } catch (Exception e) {
            error("Не удалось открыть логи: " + e.getMessage());
        }
    }

    void saveRegistration() {
        try {
            AgentConfig cfg = AgentConfig.load(installDir);
            Map<String, String> names = last == null ? Map.of() : RegistrationBuilder.namesFromStatus(last.raw());
            String version = last == null || last.raw() == null ? null : last.raw().path("version").asText(null);
            AgentRegistrationDto r = RegistrationBuilder.build(cfg, names, RegistrationBuilder.localAddresses(),
                    RegistrationBuilder.hostName(), version);
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Сохранить файл регистрации агента");
            fc.setSelectedFile(Path.of(System.getProperty("user.home"), "Desktop", AgentRegistrationDto.FILE_NAME).toFile());
            if (fc.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return;
            RegistrationBuilder.write(r, fc.getSelectedFile().toPath());
            JOptionPane.showMessageDialog(null, "Файл сохранён: " + fc.getSelectedFile()
                    + "\nВ центре Check_OFD: «Агенты» → «Добавить агента из файла».", "Файл регистрации",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (java.nio.file.AccessDeniedException e) {
            error("Нет доступа к настройкам агента (нужны права администратора).\nОткройте «Настройки» → «Сохранить файл регистрации».");
        } catch (Exception e) {
            error("Не удалось сохранить файл регистрации: " + e.getMessage());
        }
    }

    void exit() {
        if (icon != null) SystemTray.getSystemTray().remove(icon);
        poll.shutdownNow();
        System.exit(0);
    }

    private static void error(String msg) {
        JOptionPane.showMessageDialog(null, msg, "Агент ОФД", JOptionPane.WARNING_MESSAGE);
    }
}
