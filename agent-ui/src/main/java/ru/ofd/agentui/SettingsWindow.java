package ru.ofd.agentui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import javax.swing.border.TitledBorder;
import ru.ofd.marking.contract.AgentRegistrationDto;
import ru.ofd.marking.ofd.OfdKeyChecker;

/**
 * Окно «Настройки агента ОФД»: ключ API (скрыт, есть «Показать»), юрлица по названию (ИНН — мелко и в подсказке),
 * IP центрального сервера, интервал сбора, «Проверить подключение», «Сохранить» (служба подхватит за ~10 с),
 * «Сохранить файл регистрации».
 */
public class SettingsWindow extends JFrame {

    static final String KEY_HINT = "<html>Где взять: войдите в <b>lk.ofd.ru</b> → «Настройки» → «Управление передачей данных» "
            + "(раздел «API / интеграция») → скопируйте ключ API и вставьте сюда.<br>Ключ хранится только на этом компьютере "
            + "(в agent.yml) и никуда не передаётся.</html>";
    static final String IP_HINT = "<html>IP сервера Check_OFD (ESM Monitor), который забирает чеки. Только с этих адресов "
            + "агент отвечает. Несколько — через запятую; можно подсеть: 10.10.50.0/24. Обычно <b>192.168.31.196</b>.</html>";

    static final int[] INTERVALS = {5, 10, 15, 30, 60, 120, 180, 360};

    private final AgentConfig cfg;
    private final boolean writable;
    private final JPasswordField key = new JPasswordField(36);
    private final JCheckBox showKey = new JCheckBox("Показать");
    private final JButton check = new JButton("Проверить подключение");
    private final JLabel checkResult = new JLabel(" ");
    private final DefaultListModel<OrgItem> orgModel = new DefaultListModel<>();
    private final JList<OrgItem> orgs = new JList<>(orgModel);
    private final JTextField ips = new JTextField(30);
    private final JComboBox<String> interval = new JComboBox<>();
    private final JLabel statusLine = new JLabel(" ");
    private final JButton save = new JButton("Сохранить");
    private final JButton saveReg = new JButton("Сохранить файл регистрации…");
    private final char echo;
    private String customCron;

    public SettingsWindow(AgentConfig cfg, boolean writable) {
        super("Настройки агента ОФД");
        this.cfg = cfg;
        this.writable = writable;
        char e = key.getEchoChar();
        this.echo = key.getFont().canDisplay(e) ? e : '*';
        key.setEchoChar(this.echo);
        setIconImage(Icons.app(64));
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        build();
        load();
        pack();
        setMinimumSize(new Dimension(640, getHeight()));
        setLocationRelativeTo(null);
    }

    private void build() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

        JPanel head = new JPanel(new BorderLayout(10, 4));
        JLabel title = new JLabel("Агент ОФД — сбор чеков для Check_OFD");
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 3f));
        head.add(new JLabel(new ImageIcon(Icons.app(36))), BorderLayout.WEST);
        head.add(title, BorderLayout.CENTER);
        head.add(statusLine, BorderLayout.SOUTH);
        if (!writable) {
            JLabel ro = new JLabel("<html><b>Окно открыто без прав администратора</b> — посмотреть можно, сохранить нельзя. "
                    + "Откройте «Настройки агента ОФД» из меню значка в трее (запросит права).</html>");
            ro.setForeground(new Color(0x9A, 0x5B, 0x00));
            head.add(ro, BorderLayout.NORTH);
        }
        root.add(head, BorderLayout.NORTH);

        JPanel form = new JPanel();
        form.setLayout(new javax.swing.BoxLayout(form, javax.swing.BoxLayout.Y_AXIS));

        // 1. Ключ
        JPanel k = section("1. Ключ API ОФД");
        GridBagConstraints c = gbc();
        k.add(new JLabel("Ключ API:"), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        k.add(key, c);
        c.gridx = 2;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        k.add(showKey, c);
        c.gridx = 1;
        c.gridy = 1;
        c.gridwidth = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        k.add(hint(KEY_HINT), c);
        c.gridy = 2;
        JPanel checkRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        checkRow.add(check);
        checkRow.add(javax.swing.Box.createHorizontalStrut(10));
        checkRow.add(checkResult);
        k.add(checkRow, c);
        form.add(k);

        // 2. Юрлица
        JPanel o = section("2. Юрлица, чеки которых собирать");
        orgs.setCellRenderer(new OrgItem.Renderer());
        orgs.setVisibleRowCount(4);
        orgs.setToolTipText("");
        orgs.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int i = orgs.locationToIndex(e.getPoint());
                if (i >= 0 && writable) {
                    OrgItem it = orgModel.get(i);
                    it.selected = !it.selected;
                    orgs.repaint();
                }
            }
        });
        GridBagConstraints c2 = gbc();
        c2.weightx = 1;
        c2.fill = GridBagConstraints.BOTH;
        JScrollPane sp = new JScrollPane(orgs);
        sp.setPreferredSize(new Dimension(520, 118));
        sp.setMinimumSize(new Dimension(320, 118));
        c2.weighty = 1;
        o.add(sp, c2);
        c2.gridy = 1;
        c2.weighty = 0;
        o.add(hint("<html>Список заполняется кнопкой «Проверить подключение»: агент спрашивает у ОФД, какие юрлица "
                + "доступны по ключу, и показывает их названия. Снимите галочку, если чеки юрлица собирать не нужно.</html>"), c2);
        form.add(o);

        // 3. Центр
        JPanel s = section("3. Центральный сервер");
        GridBagConstraints c3 = gbc();
        s.add(new JLabel("IP центра:"), c3);
        c3.gridx = 1;
        c3.weightx = 1;
        c3.fill = GridBagConstraints.HORIZONTAL;
        s.add(ips, c3);
        c3.gridy = 1;
        s.add(hint(IP_HINT), c3);
        c3.gridy = 2;
        s.add(hint("Порт агента: " + cfg.port + " (в брандмауэре открыт только для IP центра; меняется переустановкой)"), c3);
        form.add(s);

        // 4. Интервал
        JPanel iv = section("4. Как часто забирать чеки из ОФД");
        GridBagConstraints c4 = gbc();
        iv.add(new JLabel("Интервал:"), c4);
        c4.gridx = 1;
        interval.setPrototypeDisplayValue("каждые 30 минут      ");
        for (int m : INTERVALS) interval.addItem(m < 60 ? "каждые " + m + " минут" : m == 60 ? "каждый час" : "каждые " + m / 60 + " ч");
        iv.add(interval, c4);
        c4.gridx = 2;
        c4.weightx = 1;
        c4.fill = GridBagConstraints.HORIZONTAL;
        iv.add(hint("  ОФД отдаёт не чаще 1 запроса в 2 с; 15 минут подходит почти всем."), c4);
        form.add(iv);

        root.add(form, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(saveReg, BorderLayout.WEST);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton close = new JButton("Закрыть");
        right.add(save);
        right.add(close);
        buttons.add(right, BorderLayout.EAST);
        root.add(buttons, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().setDefaultButton(save);

        showKey.addActionListener(e -> key.setEchoChar(showKey.isSelected() ? (char) 0 : echo));
        check.addActionListener(e -> runCheck());
        save.addActionListener(e -> doSave());
        saveReg.addActionListener(e -> saveRegistration());
        close.addActionListener(e -> dispose());
        if (!writable) {
            save.setEnabled(false);
            key.setEditable(false);
            ips.setEditable(false);
            interval.setEnabled(false);
        }
    }

    private void load() {
        key.setText(cfg.apiKey);
        ips.setText(String.join(", ", cfg.allowedIps.isEmpty() ? List.of("192.168.31.196") : cfg.allowedIps));
        int m = AgentConfig.intervalMinutes(cfg.cron);
        int idx = -1;
        for (int i = 0; i < INTERVALS.length; i++) if (INTERVALS[i] == m) idx = i;
        if (idx < 0) {
            customCron = cfg.cron;
            interval.addItem("своё расписание: " + cfg.cron);
            idx = interval.getItemCount() - 1;
        }
        interval.setSelectedIndex(idx);
        for (String inn : cfg.inns) orgModel.addElement(new OrgItem(inn, null));
        refreshStatus();
    }

    /** Названия юрлиц и состояние — из службы (если она работает). */
    private void refreshStatus() {
        new SwingWorker<LocalStatusClient.Snapshot, Void>() {
            @Override
            protected LocalStatusClient.Snapshot doInBackground() {
                return new LocalStatusClient(cfg.port).snapshot();
            }

            @Override
            protected void done() {
                try {
                    applySnapshot(get());
                } catch (Exception ignored) {
                }
            }
        }.execute();
    }

    void applySnapshot(LocalStatusClient.Snapshot s) {
        Map<String, String> names = RegistrationBuilder.namesFromStatus(s.raw());
        for (int i = 0; i < orgModel.size(); i++) {
            OrgItem it = orgModel.get(i);
            if (it.name == null && names.containsKey(it.inn)) it.name = names.get(it.inn);
        }
        orgs.repaint();
        statusLine.setIcon(new ImageIcon(Icons.status(s.health(), 14)));
        statusLine.setText("<html>Служба: <b>" + esc(s.headline()) + "</b> · последняя синхронизация: "
                + LocalStatusClient.human(s.lastSuccess()) + "</html>");
    }

    private void runCheck() {
        String k = new String(key.getPassword()).trim();
        check.setEnabled(false);
        checkResult.setForeground(Color.DARK_GRAY);
        checkResult.setIcon(new ImageIcon(Icons.status(LocalStatusClient.Health.UNKNOWN, 14)));
        checkResult.setText("Проверяю ключ в ОФД… (до минуты)");
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        List<String> known = new ArrayList<>();
        for (int i = 0; i < orgModel.size(); i++) known.add(orgModel.get(i).inn);
        new SwingWorker<OfdKeyChecker.Result, Void>() {
            @Override
            protected OfdKeyChecker.Result doInBackground() {
                return new OfdKeyChecker(cfg.baseUrl).check(k, known);
            }

            @Override
            protected void done() {
                setCursor(Cursor.getDefaultCursor());
                check.setEnabled(true);
                try {
                    showCheckResult(get());
                } catch (Exception e) {
                    showCheckResult(OfdKeyChecker.Result.fail(String.valueOf(e.getMessage())));
                }
            }
        }.execute();
    }

    void showCheckResult(OfdKeyChecker.Result r) {
        if (!r.ok()) {
            checkResult.setForeground(Icons.RED);
            checkResult.setIcon(new ImageIcon(Icons.status(LocalStatusClient.Health.ERROR, 14)));
            checkResult.setText("<html><div style='width:330px'>" + esc(r.error()) + "</div></html>");
            return;
        }
        Map<String, OrgItem> old = new LinkedHashMap<>();
        for (int i = 0; i < orgModel.size(); i++) old.put(orgModel.get(i).inn, orgModel.get(i));
        orgModel.clear();
        boolean wasEmpty = cfg.inns.isEmpty();
        for (OfdKeyChecker.Org o : r.orgs()) {
            OrgItem it = new OrgItem(o.inn(), o.name() != null ? o.name() : old.containsKey(o.inn()) ? old.get(o.inn()).name : null);
            it.kktCount = o.kktCount();
            it.selected = wasEmpty || cfg.inns.contains(o.inn());
            orgModel.addElement(it);
        }
        checkResult.setForeground(Icons.GREEN);
        checkResult.setIcon(new ImageIcon(Icons.status(LocalStatusClient.Health.OK, 14)));
        checkResult.setText("Ключ работает. Найдено юрлиц: " + r.orgs().size());
    }

    private void doSave() {
        String k = new String(key.getPassword()).trim();
        if (k.isEmpty()) {
            error("Введите ключ API ОФД.");
            return;
        }
        List<String> inns = new ArrayList<>();
        for (int i = 0; i < orgModel.size(); i++) if (orgModel.get(i).selected) inns.add(orgModel.get(i).inn);
        if (inns.isEmpty()) {
            error("Отметьте хотя бы одно юрлицо (нажмите «Проверить подключение», чтобы получить список).");
            return;
        }
        List<String> ipList = AgentConfig.split(ips.getText());
        String ipErr = IpList.validate(ipList);
        if (ipErr != null) {
            error(ipErr);
            return;
        }
        int sel = interval.getSelectedIndex();
        String cron = sel < INTERVALS.length ? AgentConfig.cronForMinutes(INTERVALS[sel]) : customCron;
        boolean ipsChanged = !ipList.equals(cfg.allowedIps);
        try {
            cfg.save(k, inns, ipList, cron);
            cfg.apiKey = k;
            cfg.inns = inns;
            cfg.allowedIps = ipList;
            cfg.cron = cron;
        } catch (Exception e) {
            error("Не удалось сохранить agent.yml: " + e.getMessage());
            return;
        }
        String fw = "";
        if (ipsChanged && WinOps.isWindows()) {
            try {
                Process p = WinOps.updateFirewall(cfg.installDir, ipList);
                fw = p.waitFor() == 0 ? "\nБрандмауэр обновлён под новый список IP." : "\nВнимание: брандмауэр обновить не удалось — запустите Set-AgentAllowedIps.ps1.";
            } catch (Exception e) {
                fw = "\nВнимание: брандмауэр обновить не удалось (" + e.getMessage() + ").";
            }
        }
        JOptionPane.showMessageDialog(this, "Настройки сохранены. Служба применит их сама в течение ~10 секунд, "
                + "перезапуск не нужен." + fw, "Сохранено", JOptionPane.INFORMATION_MESSAGE);
        refreshStatus();
    }

    private void saveRegistration() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Сохранить файл регистрации агента");
        Path desktop = Path.of(System.getProperty("user.home"), "Desktop");
        fc.setSelectedFile(desktop.resolve(AgentRegistrationDto.FILE_NAME).toFile());
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Map<String, String> names = new LinkedHashMap<>();
        for (int i = 0; i < orgModel.size(); i++) if (orgModel.get(i).name != null) names.put(orgModel.get(i).inn, orgModel.get(i).name);
        try {
            AgentRegistrationDto r = RegistrationBuilder.build(cfg, names, RegistrationBuilder.localAddresses(),
                    RegistrationBuilder.hostName(), null);
            RegistrationBuilder.write(r, fc.getSelectedFile().toPath());
            JOptionPane.showMessageDialog(this, "Файл сохранён:\n" + fc.getSelectedFile()
                    + "\n\nВ центре Check_OFD: «Агенты» → «Добавить агента из файла».\nВ файле есть токен агента "
                    + "(ключа ОФД нет) — передавайте его только по защищённому каналу.", "Файл регистрации",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception e) {
            error(e.getMessage());
        }
    }

    // --- для скриншотов и тестов ---
    void demo(List<OrgItem> items, String keyText, OfdKeyChecker.Result result) {
        orgModel.clear();
        items.forEach(orgModel::addElement);
        key.setText(keyText);
        if (result != null) showCheckResult(result);
    }

    private void error(String msg) {
        JOptionPane.showMessageDialog(this, msg, "Проверьте настройки", JOptionPane.WARNING_MESSAGE);
    }

    private static JPanel section(String title) {
        JPanel p = new JPanel(new GridBagLayout());
        TitledBorder b = BorderFactory.createTitledBorder(title);
        b.setTitleFont(b.getTitleFont() == null ? new JLabel().getFont().deriveFont(Font.BOLD)
                : b.getTitleFont().deriveFont(Font.BOLD));
        p.setBorder(BorderFactory.createCompoundBorder(b, BorderFactory.createEmptyBorder(2, 6, 6, 6)));
        p.setAlignmentX(0f);
        return p;
    }

    private static GridBagConstraints gbc() {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(3, 3, 3, 3);
        return c;
    }

    private static JComponent hint(String html) {
        JLabel l = new JLabel(html.startsWith("<html>") ? html.replace("<html>", "<html><div style='width:430px'>")
                .replace("</html>", "</div></html>") : html);
        l.setFont(Icons.small(l.getFont()));
        l.setForeground(new Color(0x5A, 0x5A, 0x5A));
        return l;
    }

    static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
