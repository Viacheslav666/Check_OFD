package ru.ofd.agentui;

import java.awt.Desktop;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Действия Windows: перезапуск службы (с UAC), открытие логов, запуск окна настроек от администратора. */
public final class WinOps {
    private WinOps() {
    }

    public static final String SERVICE = "ofd-agent";

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    /** Путь к javaw.exe этой же JRE. */
    public static String javaw() {
        Path home = Path.of(System.getProperty("java.home"));
        Path w = home.resolve("bin").resolve(isWindows() ? "javaw.exe" : "java");
        return w.toString();
    }

    /** Путь к этому jar (ofd-agent-ui.jar). */
    public static Path selfJar() {
        try {
            return Path.of(WinOps.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (Exception e) {
            return Path.of("ofd-agent-ui.jar");
        }
    }

    /** Папка агента: родитель папки ui (C:/OFD-Agent/ui/ofd-agent-ui.jar → C:/OFD-Agent). */
    public static Path installDir() {
        String p = System.getProperty("ofd.agent.dir", System.getenv("OFD_AGENT_DIR"));
        if (p != null && !p.isBlank()) return Path.of(p);
        Path jar = selfJar().toAbsolutePath();
        Path dir = jar.getParent();
        if (dir != null && dir.getFileName() != null && dir.getFileName().toString().equalsIgnoreCase("ui")) dir = dir.getParent();
        if (dir != null && Files.exists(dir.resolve("ofd-agent.xml"))) return dir;
        return Path.of(isWindows() ? "C:\\OFD-Agent" : ".");
    }

    private static String psQuote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    /** Запуск PowerShell-команды от имени администратора (окно UAC). */
    public static void runElevatedPowerShell(String command) throws Exception {
        String inner = "-NoProfile -WindowStyle Hidden -Command " + command;
        String outer = "Start-Process -Verb RunAs -WindowStyle Hidden -FilePath powershell.exe -ArgumentList " + psQuote(inner);
        new ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command", outer).start();
    }

    public static void restartService() throws Exception {
        if (!isWindows()) throw new IllegalStateException("Только для Windows");
        runElevatedPowerShell("Restart-Service -Name " + SERVICE + " -Force");
    }

    /** Открыть лог в Блокноте (папка агента доступна только администраторам — откроется через UAC). */
    public static void openLogs(Path log) throws Exception {
        if (isWindows()) {
            runElevatedPowerShell("Start-Process notepad.exe -ArgumentList " + psQuote("\"" + log + "\""));
        } else if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(log.toFile());
        }
    }

    /** Открыть окно настроек от имени администратора (нужно для записи agent.yml). */
    public static void openSettingsElevated() throws Exception {
        List<String> args = new ArrayList<>();
        if (isWindows()) {
            String al = psQuote("-jar") + "," + psQuote("\"" + selfJar() + "\"") + "," + psQuote("settings");
            new ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command",
                    "Start-Process -Verb RunAs -FilePath " + psQuote(javaw()) + " -ArgumentList " + al).start();
            return;
        }
        args.add(javaw());
        args.add("-jar");
        args.add(selfJar().toString());
        args.add("settings");
        new ProcessBuilder(args).start();
    }

    /** Обновить правило брандмауэра под новый белый список (скрипт Set-AgentAllowedIps.ps1 из папки агента). */
    public static Process updateFirewall(Path installDir, List<String> ips) throws Exception {
        Path script = installDir.resolve("Set-AgentAllowedIps.ps1");
        return new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.toString(),
                "-InstallDir", installDir.toString(), "-AllowedIps", String.join(",", ips)).redirectErrorStream(true).start();
    }

    /** Можно ли писать agent.yml (окно настроек открыто от администратора). */
    public static boolean canWrite(Path file) {
        try {
            if (!Files.exists(file)) return Files.isWritable(file.getParent());
            try (var ch = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.WRITE,
                    java.nio.file.StandardOpenOption.APPEND)) {
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }
}
