package com.taskflow.ui;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.util.Duration;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * 启动截图，用于自动化验证界面能正常渲染。
 * 仅当设置了 -Dtaskflow.screenshot=<png 路径> 时生效，截完即退出。
 */
public final class Screenshot {

    private Screenshot() {
    }

    public static void maybeCapture(Scene scene) {
        String out = System.getProperty("taskflow.screenshot");
        if (out == null || out.isBlank()) {
            return;
        }
        capture(scene, out, true);
    }

    /** 截详情弹窗用：只截图不退出程序。 */
    public static void captureDialog(Scene scene) {        String out = System.getProperty("taskflow.screenshot.detail");
        if (out == null || out.isBlank()) {
            return;
        }
        capture(scene, out, true);
    }

    /**
     * 截任意弹窗：属性 taskflow.screenshot.xxx 有值就延迟截图并退出。
     * 弹窗用 showAndWait 时，截图完成会触发 Platform.exit 把阻塞解开。
     */
    public static void captureWindow(javafx.stage.Window w, String prop) {
        String out = System.getProperty(prop);
        if (out == null || out.isBlank() || w == null || w.getScene() == null) {
            return;
        }
        capture(w.getScene(), out, true);
    }

    /**
     * 整屏截图：弹出菜单（ContextMenu）属于独立 popup 窗口，scene 快照拿不到，
     * 只能抓屏幕。截完同样退出。
     */
    public static void captureScreen(String out, long delayMillis) {
        if (out == null || out.isBlank()) {
            return;
        }
        PauseTransition delay = new PauseTransition(Duration.millis(Math.max(200, delayMillis)));
        delay.setOnFinished(e -> {
            try {
                // 用 AWT Robot 抓整屏：弹出菜单在独立 popup 窗口里，JavaFX scene 快照取不到
                java.awt.Robot awtRobot = new java.awt.Robot();
                java.awt.Rectangle rect = new java.awt.Rectangle(
                        java.awt.Toolkit.getDefaultToolkit().getScreenSize());
                BufferedImage buffer = awtRobot.createScreenCapture(rect);
                File file = new File(out);
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                ImageIO.write(buffer, "png", file);
                System.out.println("[Screenshot] screen saved: " + file.getAbsolutePath()
                        + " @" + java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime() + "ms");
            } catch (Exception ex) {
                ex.printStackTrace();
            }
            exitHard();
        });
        delay.play();
    }

    /**
     * 场景快照直接写文件，不进退出流程。
     *
     * <p>给「一次跑完多步、每步都要留证据」的自动化验证用（比如键盘流转面板：
     * 先截面板、再按数字、再截主窗），不能像 capture 那样截一张就把进程干掉。
     */
    public static void saveScene(Scene scene, String out) {
        if (scene == null || out == null || out.isBlank()) {
            return;
        }
        try {
            WritableImage img = scene.snapshot(null);
            int w = (int) img.getWidth();
            int h = (int) img.getHeight();
            BufferedImage buffer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            PixelReader reader = img.getPixelReader();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    buffer.setRGB(x, y, reader.getArgb(x, y));
                }
            }
            File file = new File(out);
            if (file.getParentFile() != null) {
                file.getParentFile().mkdirs();
            }
            ImageIO.write(buffer, "png", file);
            System.out.println("[Screenshot] saved: " + file.getAbsolutePath());
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    public static void capture(Scene scene, String out, boolean exitAfter) {
        // 默认 1.6 秒等首帧稳定；需要等分帧补卡/滚动到底再截时用 -Dtaskflow.screenshot.delay=<毫秒>
        long delayMs = 1600;
        String custom = System.getProperty("taskflow.screenshot.delay");
        if (custom != null && !custom.isBlank()) {
            try {
                delayMs = Math.max(200, Long.parseLong(custom.trim()));
            } catch (NumberFormatException ignored) {
                // 写错了就按默认来，截图本身不该因为参数笔误失败
            }
        }
        PauseTransition delay = new PauseTransition(Duration.millis(delayMs));
        delay.setOnFinished(e -> {
            try {
                WritableImage img = scene.snapshot(null);
                int w = (int) img.getWidth();
                int h = (int) img.getHeight();
                BufferedImage buffer = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                PixelReader reader = img.getPixelReader();
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        buffer.setRGB(x, y, reader.getArgb(x, y));
                    }
                }
                File file = new File(out);
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                ImageIO.write(buffer, "png", file);
                System.out.println("[Screenshot] saved: " + file.getAbsolutePath()
                        + " @" + java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime() + "ms");
            } catch (Exception ex) {
                ex.printStackTrace();
            }
            if (exitAfter) {
                exitHard();
            }
        });
        delay.play();
    }

    /**
     * 截图后收工。
     *
     * <p>以前是 Platform.exit() 再补一记 halt，结果踩了 JavaFX 的坑：
     * 快照刚完成、弹窗/托盘还开着的时候销毁窗口，glass.dll 里会 0xc0000005 直接把 JVM 崩掉
     * （截图是好的，但进程退出码变成 1，还会往当前目录扔一个 hs_err_pid*.log）。
     * 进程马上就要走，没有任何东西需要优雅关闭，直接 halt 最干净。
     */
    private static void exitHard() {
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
