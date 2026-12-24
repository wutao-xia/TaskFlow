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
    /** 更新前那份备份的落点：下一个版本第一次启动时按它恢复数据。 */
    private static final String KEY_PENDING_BACKUP = "pendingBackup";
    private static final String KEY_PENDING_VERSION = "pendingVersion";
    /** 这次点了「立即安装」准备装的版本，用来在回滚之后知道"失败的是哪一版"。 */
    private static final String KEY_ATTEMPT = "attemptVersion";
    /** 装过但起不来的版本：自动检查时不再反复推它（否则回滚一次就陷入死循环）。 */
    private static final String KEY_SKIP = "skipVersion";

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

    /**
     * 记下「更新前备份在哪、要更新到哪个版本」。
     *
     * <p>为什么不在安装脚本里搬数据：脚本只能看到程序目录，看不到用户把数据目录挪到哪了
     * （可能在 D 盘、U 盘、网盘）；而进程退出前自己知道真实路径，写在这里最准。
     */
    public static void markPendingRestore(Path backup, String version) {
        Properties p = load();
        p.setProperty(KEY_PENDING_BACKUP, backup == null ? "" : backup.toString());
        p.setProperty(KEY_PENDING_VERSION, version == null ? "" : version);
        save(p);
    }

    public static String pendingBackup() {
        return load().getProperty(KEY_PENDING_BACKUP, "");
    }

    public static String pendingVersion() {
        return load().getProperty(KEY_PENDING_VERSION, "");
    }

    /** 恢复动作走完（成功、无需恢复、失败）都要清掉，否则每次启动都会重复处理。 */
    public static void clearPendingRestore() {
        Properties p = load();
        p.remove(KEY_PENDING_BACKUP);
        p.remove(KEY_PENDING_VERSION);
        save(p);
    }

    public static void setUpdatedTo(String version) {
        Properties p = load();
        p.setProperty(KEY_UPDATED_TO, version == null ? "" : version);
        save(p);
    }

    /** 记下"这次要装哪个版本"。回滚后靠它知道失败的是哪一版。 */
    public static void markAttempt(String version) {
        Properties p = load();
        p.setProperty(KEY_ATTEMPT, version == null ? "" : version);
        save(p);
    }

    public static String attemptedVersion() {
        return load().getProperty(KEY_ATTEMPT, "");
    }

    /** 把某个版本标成"装过但起不来"，自动检查不再推它。 */
    public static void markSkip(String version) {
        Properties p = load();
        p.setProperty(KEY_SKIP, version == null ? "" : version);
        save(p);
    }

    public static String skippedVersion() {
        return load().getProperty(KEY_SKIP, "");
    }

    /** 用户手动装了更新的版本，旧的黑名单就作废了。 */
    public static void clearSkipIfBelow(String version) {
        String skip = skippedVersion();
        if (!skip.isBlank() && version != null && UpdateChecker.compare(version, skip) >= 0) {
            Properties p = load();
            p.remove(KEY_SKIP);
            save(p);
        }
    }
}
