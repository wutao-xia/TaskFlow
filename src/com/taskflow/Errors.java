package com.taskflow;

import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.TextArea;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 全局未捕获异常处理。
 * 正式运行用 javaw 启动，没有控制台，线程里抛出的异常会被静默吞掉，界面表现为“点了没反应”。
 * 这里统一：追加写入数据目录 logs/error-yyyyMMdd.log，并在 JavaFX 线程弹窗提示日志位置。
 */
public final class Errors {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static volatile Path logFile;
    private static volatile String lastKey = "";
    private static volatile long lastPopupMs = 0L;

    private Errors() {
    }

    /** 在 main 最早处安装，尽量覆盖启动期异常。 */
    public static void install() {
        try {
            Path dir = resolveLogDir();
            Files.createDirectories(dir);
            logFile = dir.resolve("error-" + LocalDate.now() + ".log");
        } catch (Exception ignored) {
            // 连日志目录都建不出来时，只能放弃落盘，仍尝试弹窗
            logFile = null;
        }
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> report(thread, ex));
    }

    /** 供业务代码在不便继续抛出的 catch 里主动记录。 */
    public static void log(Throwable ex) {
        report(Thread.currentThread(), ex);
    }

    private static Path resolveLogDir() {
        String override = System.getProperty("taskflow.data.dir");
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim(), "logs");
        }
        return Path.of(System.getProperty("user.home"), "Documents", "TaskFlow", "logs");
    }

    private static void report(Thread thread, Throwable ex) {
        if (ex == null) {
            return;
        }
        String stack = stackTrace(ex);
        Path file = write(thread, ex, stack);

        // 同类异常短时间内可能在多个事件里连续触发，避免弹窗叠成一片
        String key = ex.getClass().getName() + ":" + String.valueOf(ex.getMessage());
        long now = System.currentTimeMillis();
        boolean duplicate = key.equals(lastKey) && now - lastPopupMs < 3000;
        lastKey = key;
        lastPopupMs = now;
        if (duplicate) {
            return;
        }

        String location = file == null ? "（日志目录不可写）" : file.toString();
        showOnFx(ex, location, stack);
    }

    private static Path write(Thread thread, Throwable ex, String stack) {
        Path file = logFile;
        String block = "[" + LocalDateTime.now().format(TS) + "] 线程 " + thread.getName()
                + "\n" + stack + "\n";
        if (file == null) {
            // 日志目录建不出来（典型：数据目录只读、放在只读共享盘上）时，
            // 尤其不能把栈一起吞掉——那等于异常彻底蒸发，只剩一句“操作未能完成”。
            // 控制台启动能看到，javaw 启动至少还有弹窗里的栈。
            System.err.println(block);
            return null;
        }
        try {
            Files.writeString(file, block, StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println(block);
            return null;
        }
        return file;
    }

    private static void showOnFx(Throwable ex, String location, String stack) {
        Runnable show = () -> {
            try {
                Alert alert = new Alert(Alert.AlertType.ERROR);
                alert.setTitle("程序出现异常");
                alert.setHeaderText("操作未能完成：" + safeMessage(ex));
                alert.setContentText("详细错误已记录到：\n" + location);

                String brief = stack.length() > 4000 ? stack.substring(0, 4000) : stack;
                TextArea area = new TextArea(brief);
                area.setEditable(false);
                area.setWrapText(false);
                area.setMaxWidth(Double.MAX_VALUE);
                area.setMaxHeight(Double.MAX_VALUE);
                GridPane.setVgrow(area, Priority.ALWAYS);
                GridPane.setHgrow(area, Priority.ALWAYS);
                GridPane pane = new GridPane();
                pane.setMaxWidth(Double.MAX_VALUE);
                pane.add(area, 0, 0);
                alert.getDialogPane().setExpandableContent(pane);
                alert.getDialogPane().setPrefWidth(640);
                alert.show();
            } catch (Throwable ignored) {
                // 弹窗本身失败时不能再抛，否则又回到未捕获处理器形成循环
            }
        };
        try {
            if (Platform.isFxApplicationThread()) {
                show.run();
            } else {
                Platform.runLater(show);
            }
        } catch (Throwable ignored) {
            // JavaFX 尚未初始化或已关闭，放弃界面提示
        }
    }

    private static String safeMessage(Throwable ex) {
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        return msg.length() > 300 ? msg.substring(0, 300) + "…" : msg;
    }

    private static String stackTrace(Throwable ex) {
        StringWriter sw = new StringWriter();
        ex.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
