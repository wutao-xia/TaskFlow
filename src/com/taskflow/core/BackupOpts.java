package com.taskflow.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 备份偏好：备份目录 + 定时备份。落在数据目录的 backup.properties。
 * 单独一份文件，避免和 ui.properties（窗口位置）互相覆盖。
 */
public final class BackupOpts {

    private static Path file;
    /** 自定义备份目录；空串表示用数据目录下的 backups。 */
    private static String dir = "";
    private static boolean scheduleEnabled;
    private static int hour = 20;
    private static int minute = 0;
    /** 定时备份最近一次执行日期（yyyy-MM-dd），同一天不重复跑。 */
    private static String lastAutoDate = "";

    private BackupOpts() {
    }

    /** 幂等初始化：数据目录确定后调一次即可。 */
    public static synchronized void ensure(Path dataRoot) {
        if (file != null) {
            return;
        }
        file = dataRoot.resolve("backup.properties");
        if (!Files.isRegularFile(file)) {
            return;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            return;
        }
        dir = p.getProperty("dir", "").trim();
        scheduleEnabled = Boolean.parseBoolean(p.getProperty("schedule.enabled", "false"));
        hour = clampHour((int) num(p.getProperty("schedule.hour"), 20));
        minute = clampMinute((int) num(p.getProperty("schedule.minute"), 0));
        lastAutoDate = p.getProperty("schedule.lastDate", "").trim();
    }

    private static double num(String v, double fallback) {
        if (v == null || v.isBlank()) {
            return fallback;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int clampHour(int h) {
        return Math.max(0, Math.min(23, h));
    }

    private static int clampMinute(int m) {
        return Math.max(0, Math.min(59, m));
    }

    public static synchronized String customDir() {
        return dir;
    }

    public static synchronized void setCustomDir(String path) {
        dir = path == null ? "" : path.trim();
        save();
    }

    public static synchronized boolean scheduleEnabled() {
        return scheduleEnabled;
    }

    public static synchronized int hour() {
        return hour;
    }

    public static synchronized int minute() {
        return minute;
    }

    public static synchronized String lastAutoDate() {
        return lastAutoDate;
    }

    public static synchronized void setSchedule(boolean enabled, int h, int m) {
        scheduleEnabled = enabled;
        hour = clampHour(h);
        minute = clampMinute(m);
        save();
    }

    public static synchronized void markAutoBackupRun(String date) {
        lastAutoDate = date == null ? "" : date.trim();
        save();
    }

    private static void save() {
        if (file == null) {
            return;
        }
        Properties p = new Properties();
        p.setProperty("dir", dir);
        p.setProperty("schedule.enabled", String.valueOf(scheduleEnabled));
        p.setProperty("schedule.hour", String.valueOf(hour));
        p.setProperty("schedule.minute", String.valueOf(minute));
        p.setProperty("schedule.lastDate", lastAutoDate);
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file)) {
                p.store(out, "TaskFlow backup options");
            }
        } catch (IOException ignored) {
            // 配置存不住不影响备份本身
        }
    }
}
