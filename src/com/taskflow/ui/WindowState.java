package com.taskflow.ui;

import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * 窗口位置与大小记忆，落在数据目录 ui.properties。
 * 只记普通 bounds（不记最大化态）：自绘标题栏的最大化未必走 Stage.maximized，
 * 记关闭前实际宽高与坐标最稳，换分辨率/多屏拔掉后还能做越界回退。
 */
public final class WindowState {

    private final Path file;
    private boolean present;
    private double x;
    private double y;
    private double width;
    private double height;

    private WindowState(Path dataDir) {
        this.file = dataDir.resolve("ui.properties");
    }

    public static WindowState load(Path dataDir) {
        WindowState s = new WindowState(dataDir);
        if (!Files.isRegularFile(s.file)) {
            return s;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(s.file)) {
            p.load(in);
            s.x = parse(p, "x", Double.NaN);
            s.y = parse(p, "y", Double.NaN);
            s.width = parse(p, "width", Double.NaN);
            s.height = parse(p, "height", Double.NaN);
            s.present = !Double.isNaN(s.x) && !Double.isNaN(s.y)
                    && !Double.isNaN(s.width) && !Double.isNaN(s.height);
        } catch (IOException | NumberFormatException ignored) {
            // 配置损坏就当没有记忆，走默认居中
            s.present = false;
        }
        return s;
    }

    private static double parse(Properties p, String key, double fallback) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        return Double.parseDouble(v.trim());
    }

    /** 有合法记忆且窗口矩形至少有一部分落在当前某个屏幕内时才应用。 */
    public void apply(Stage stage) {
        if (!present || width < 520 || height < 400) {
            return;
        }
        Rectangle2D wanted = new Rectangle2D(x, y, width, height);
        List<Screen> screens = Screen.getScreens();
        boolean visible = false;
        for (Screen screen : screens) {
            Rectangle2D b = screen.getVisualBounds();
            // 相交面积足够大（至少 120x80 的标题栏/内容留在屏内），避免只留一条边找不到窗口
            double overlapW = Math.min(wanted.getMaxX(), b.getMaxX()) - Math.max(wanted.getMinX(), b.getMinX());
            double overlapH = Math.min(wanted.getMaxY(), b.getMaxY()) - Math.max(wanted.getMinY(), b.getMinY());
            if (overlapW >= 120 && overlapH >= 80) {
                visible = true;
                break;
            }
        }
        if (!visible) {
            return;
        }
        stage.setX(x);
        stage.setY(y);
        stage.setWidth(width);
        stage.setHeight(height);
    }

    /** 窗口关闭时落盘当前 bounds。 */
    public void bindSave(Stage stage) {
        stage.setOnHidden(e -> save(stage));
    }

    private void save(Stage stage) {
        try {
            Properties p = new Properties();
            p.setProperty("x", String.valueOf(Math.round(stage.getX())));
            p.setProperty("y", String.valueOf(Math.round(stage.getY())));
            p.setProperty("width", String.valueOf(Math.round(stage.getWidth())));
            p.setProperty("height", String.valueOf(Math.round(stage.getHeight())));
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file)) {
                p.store(out, "TaskFlow window state");
            }
        } catch (IOException ignored) {
            // 记不住窗口位置不影响使用
        }
    }
}
