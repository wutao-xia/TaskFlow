package com.taskflow.ui;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 界面偏好（每页条数、默认排序、上次搜索词）落在数据目录的 ui-prefs.properties。
 * 和窗口位置分开存：窗口那份是给 WindowState 用的，两者互相不覆盖。
 */
public final class UiPrefs {

    private final Path file;
    private final Properties props = new Properties();

    private UiPrefs(Path dir) {
        this.file = dir.resolve("ui-prefs.properties");
    }

    public static UiPrefs load(Path dir) {
        UiPrefs p = new UiPrefs(dir);
        if (Files.isRegularFile(p.file)) {
            try (InputStream in = Files.newInputStream(p.file)) {
                p.props.load(in);
            } catch (IOException ignored) {
                // 配置坏了就当没有，走默认值，不影响使用
            }
        }
        return p;
    }

    public String get(String key, String fallback) {
        String v = props.getProperty(key);
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    public int getInt(String key, int fallback) {
        try {
            return Integer.parseInt(get(key, String.valueOf(fallback)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public boolean getBool(String key, boolean fallback) {
        String v = get(key, String.valueOf(fallback));
        return "true".equalsIgnoreCase(v) || "1".equals(v);
    }

    /** 立即落盘：偏好项很少、写得也少，直接同步写最省心。 */
    public void put(String key, String value) {
        if (value == null) {
            props.remove(key);
        } else {
            props.setProperty(key, value);
        }
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file)) {
                props.store(out, "TaskFlow ui preferences");
            }
        } catch (IOException ignored) {
            // 记不住偏好不影响使用
        }
    }

    public void putInt(String key, int value) {
        put(key, String.valueOf(value));
    }

    public void putBool(String key, boolean value) {
        put(key, String.valueOf(value));
    }
}
