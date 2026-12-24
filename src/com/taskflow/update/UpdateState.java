package com.taskflow.update;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Properties;

/**
 * 更新检查的本地状态：上次检查日期、用户点了「稍后」的版本、上次更新成功到哪个版本。
 *
 * <p>存在用户配置目录（%LOCALAPPDATA%\TaskFlow），不放在数据目录里——
 * 数据目录可能被切到 U 盘/网盘，检查频率这种机器状态不该跟着数据走。
 */
public final class UpdateState {

    private static final String KEY_LAST_CHECK = "lastCheck";
    private static final String KEY_SNOOZE = "snooze";
    private static final String KEY_UPDATED_TO = "updatedTo";

    private UpdateState() {
    }

    /** 更新相关的本地状态目录（%LOCALAPPDATA%\TaskFlow）。 */
    public static Path stateDir() {
        String base = System.getenv("LOCALAPPDATA");
        return (base == null || base.isBlank())
                ? Path.of(System.getProperty("user.home"), ".taskflow")
                : Path.of(base, "TaskFlow");
    }

    private static Path file() {
        return stateDir().resolve("update-state.properties");
    }

    private static Properties load() {
        Properties p = new Properties();
        Path f = file();
        if (Files.isRegularFile(f)) {
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                p.load(r);
            } catch (Exception ignore) {
                // 读坏了就当没检查过，重新查一次即可
            }
        }
        return p;
    }

    private static void save(Properties p) {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8)) {
                p.store(w, "taskflow update state");
            }
        } catch (Exception ignore) {
            // 存不了顶多每次启动都查一次，不影响功能
        }
    }

    /** 今天是否已经自动查过（一天只查一次）。 */
    public static boolean checkedToday() {
        String v = load().getProperty(KEY_LAST_CHECK, "");
        return LocalDate.now().toString().equals(v);
    }

    public static void markChecked() {
        Properties p = load();
        p.setProperty(KEY_LAST_CHECK, LocalDate.now().toString());
        save(p);
    }

    /** 用户点了「稍后」的版本；同一个版本不再反复弹。 */
    public static String snoozed() {
        return load().getProperty(KEY_SNOOZE, "");
    }

    public static void snooze(String version) {
        Properties p = load();
        p.setProperty(KEY_SNOOZE, version == null ? "" : version);
        save(p);
    }

    /** 上次自动更新到的版本，用来在启动时打一句「已更新」。 */
    public static String updatedTo() {
        return load().getProperty(KEY_UPDATED_TO, "");
    }

    public static void clearSnooze() {
        Properties p = load();
        p.remove(KEY_SNOOZE);
        save(p);
    }
}
