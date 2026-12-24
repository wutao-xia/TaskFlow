package com.taskflow.update;

import com.taskflow.ui.Dialogs;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 更新相关的界面：启动时静默检查、手动检查、下载进度、安装重启。
 *
 * <p>规矩：检查走后台线程，任何网络失败都只是「不提」，绝不在启动时弹错误框打扰人；
 * 只有用户主动点「检查更新」才把失败原因说出来。
 */
public final class UpdateUI {

    private UpdateUI() {
    }

    /**
     * 启动时调用：一天最多查一次，有新版才弹窗；用户点过「稍后」的版本不再提。
     * 不是 jpackage 安装形态（源码运行、便携解压）时不自动查，避免开发时被打扰。
     */
    public static void startBackground(Window owner, Path dataDir) {
        if (UpdateChecker.currentVersion() == null || Updater.appDir() == null) {
            return;
        }
        if (UpdateState.checkedToday()) {
            return;
        }
        final Path dataDirFinal = resolveDataDir(dataDir);
        Thread t = new Thread(() -> {
            UpdateChecker.Release r = null;
            try {
                r = UpdateChecker.check();
                log("auto check ok, current=" + UpdateChecker.currentVersion()
                        + ", latest=" + (r == null ? "(none)" : r.version()));
            } catch (Exception e) {
                // 启动时静默失败：今天网络不通，明天再试（但要留痕，否则永远查不出为什么没提示）
                log("auto check failed: " + e);
                UpdateState.markChecked();
                return;
            }
            UpdateState.markChecked();
            final UpdateChecker.Release rel = r;
            if (rel == null) {
                return;
            }
            if (rel.version().equals(UpdateState.snoozed())) {
                log("skip: version " + rel.version() + " was snoozed");
                return;
            }
            Platform.runLater(() -> {
                if (owner == null || !owner.isShowing()) {
                    log("skip prompt: owner not showing");
                    return;
                }
                log("prompting version " + rel.version());
                offer(owner, dataDirFinal, rel, false);
            });
        }, "taskflow-update-check");
        t.setDaemon(true);
        t.start();
    }

    /** 帮助 ▸ 检查更新：用户主动触发，失败要说清楚。 */
    public static void checkManually(Window owner, Path dataDir) {
        String cur = UpdateChecker.currentVersion();
        if (cur == null) {
            Dialogs.info("当前是开发/源码运行状态，没有版本号，检查更新只对安装版有效。");
            return;
        }
        final Path dataDirFinal = resolveDataDir(dataDir);
        Stage busy = busyStage(owner, "正在检查更新…", "正在向 GitHub 查询最新版本，请稍候");
        Thread t = new Thread(() -> {
            UpdateChecker.Release r = null;
            Exception err = null;
            try {
                r = UpdateChecker.check();
            } catch (Exception e) {
                err = e;
            }
            UpdateState.markChecked();
            final UpdateChecker.Release rel = r;
            final Exception e2 = err;
            Platform.runLater(() -> {
                busy.close();
                if (e2 != null) {
                    Dialogs.error("检查更新失败：" + rootMessage(e2)
                            + "\n\n网络不通时可以到发布页手动下载：\n" + UpdateChecker.RELEASES_PAGE);
                    return;
                }
                if (rel == null) {
                    Dialogs.info("已经是最新版本（V" + cur + "）。");
                    return;
                }
                UpdateState.clearSnooze();
                offer(owner, dataDirFinal, rel, true);
            });
        }, "taskflow-update-manual");
        t.setDaemon(true);
        t.start();
    }

    /** 发现新版本：说清楚改了什么、装完会发生什么，再让用户决定。 */
    private static void offer(Window owner, Path dataDir, UpdateChecker.Release r, boolean fromMenu) {
        String notes = r.notes() == null ? "" : r.notes().trim();
        if (notes.length() > 800) {
            notes = notes.substring(0, 800) + "…";
        }
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        Dialogs.attach(a);
        a.setTitle("发现新版本");
        a.setHeaderText("V" + UpdateChecker.currentVersion() + "  →  V" + r.version());
        long mb = r.size() / (1024 * 1024);
        a.setContentText((notes.isEmpty() ? "有新版本可用。" : notes)
                + "\n\n安装包 " + (mb > 0 ? mb + " MB" : "大小未知")
                + "，下载完成后会自动关闭程序、覆盖安装并重新打开。"
                + "\n任务数据不在程序目录里，更新不会动它（更新前还会自动备份一份数据库）。");
        a.getDialogPane().setPrefWidth(620);
        ButtonType now = new ButtonType("立即更新", ButtonBar.ButtonData.OK_DONE);
        ButtonType later = new ButtonType("稍后", ButtonBar.ButtonData.CANCEL_CLOSE);
        a.getButtonTypes().setAll(now, later);
        Optional<ButtonType> picked = a.showAndWait();
        if (picked.isPresent() && picked.get() == now) {
            download(owner, dataDir, r);
        } else {
            // 手动点的「稍后」只跳这一次；启动时弹的「稍后」按版本记住
            UpdateState.snooze(r.version());
        }
    }

    private static void download(Window owner, Path dataDir, UpdateChecker.Release r) {
        Path appDir = Updater.appDir();
        if (appDir == null) {
            Dialogs.error("当前不是安装版（拿不到程序目录），无法自动覆盖安装。\n"
                    + "请到发布页手动下载：" + UpdateChecker.RELEASES_PAGE);
            return;
        }
        if (!Updater.canWrite(appDir)) {
            Dialogs.error("程序目录没有写权限，自动覆盖装不上：\n" + appDir
                    + "\n\n两种办法：\n1. 把程序放到自己可写的目录（如 D:\\TaskFlow）再更新；\n"
                    + "2. 右键以管理员身份运行本程序后再点检查更新。");
            return;
        }

        AtomicBoolean cancelled = new AtomicBoolean(false);
        Label head = new Label("正在下载 V" + r.version() + "…");
        head.setStyle("-fx-font-size: 14px; -fx-font-weight: bold;");
        ProgressBar bar = new ProgressBar(0);
        bar.setPrefWidth(420);
        Label pct = new Label("0%");
        Label hint = new Label("下载中断会自动换镜像重试，全程不需要操作");
        hint.getStyleClass().add("muted");
        Button cancel = new Button("取消");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bottom = new HBox(spacer, pct, cancel);
        bottom.setSpacing(12);
        bottom.setAlignment(Pos.CENTER_RIGHT);
        VBox box = new VBox(12, head, bar, hint, bottom);
        box.setPadding(new Insets(18));

        Stage st = new Stage();
        st.initOwner(owner);
        st.initModality(Modality.WINDOW_MODAL);
        st.setTitle("下载更新");
        Scene scene = new Scene(box);
        try {
            scene.getStylesheets().add(UpdateUI.class.getResource("/app.css").toExternalForm());
        } catch (Exception ignore) {
            // 没样式表也能用
        }
        st.setScene(scene);
        st.setResizable(false);
        st.setOnCloseRequest(e -> cancelled.set(true));
        cancel.setOnAction(e -> {
            cancelled.set(true);
            cancel.setDisable(true);
            head.setText("正在取消…");
        });
        st.show();

        Thread t = new Thread(() -> {
            try {
                Path zip = UpdateChecker.download(r,
                        p -> Platform.runLater(() -> {
                            bar.setProgress(p / 100.0);
                            pct.setText(p + "%");
                        }),
                        cancelled::get);
                Platform.runLater(() -> {
                    st.close();
                    confirmInstall(owner, dataDir, r, zip);
                });
            } catch (CancellationException ce) {
                Platform.runLater(st::close);
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    st.close();
                    Dialogs.error("下载失败：" + rootMessage(ex)
                            + "\n\n可以到发布页手动下载：" + UpdateChecker.RELEASES_PAGE);
                });
            }
        }, "taskflow-update-download");
        t.setDaemon(true);
        t.start();
    }

    private static void confirmInstall(Window owner, Path dataDir, UpdateChecker.Release r, Path zip) {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        Dialogs.attach(a);
        a.setTitle("更新已下载");
        a.setHeaderText("V" + r.version() + " 已经下载好了");
        a.setContentText("点「立即安装」后：程序关闭 → 覆盖原目录 → 自动重新打开。\n"
                + "整个过程十几秒，不要手动去开程序。\n\n"
                + "更新前会把数据库备份到数据目录的 backup 文件夹；"
                + "新版本第一次启动时会自动核对数据，万一没接上会直接从这份备份恢复。");
        ButtonType go = new ButtonType("立即安装", ButtonBar.ButtonData.OK_DONE);
        ButtonType later = new ButtonType("稍后（保留安装包）", ButtonBar.ButtonData.CANCEL_CLOSE);
        a.getButtonTypes().setAll(go, later);
        Optional<ButtonType> picked = a.showAndWait();
        if (picked.isEmpty() || picked.get() != go) {
            Dialogs.info("安装包留在这里，随时可以再更新：\n" + zip);
            return;
        }

        Path appDir = Updater.appDir();
        Path backup = Updater.backupDb(dataDir, r.version());
        // 记下备份位置：新版本第一次启动时按它核对/恢复数据（脚本看不到数据目录，进程自己知道）
        UpdateState.markPendingRestore(backup, r.version());
        try {
            Updater.applyAndRestart(appDir, zip);
        } catch (Exception e) {
            UpdateState.clearPendingRestore();
            Dialogs.error("启动安装脚本失败：" + rootMessage(e));
            return;
        }
        // 脚本在等这个进程消失，先让 JavaFX 正常收尾，再确保进程退出
        Platform.exit();
        System.exit(0);
    }

    private static Stage busyStage(Window owner, String title, String message) {
        Label head = new Label(title);
        head.setStyle("-fx-font-size: 14px; -fx-font-weight: bold;");
        Label sub = new Label(message);
        sub.getStyleClass().add("muted");
        ProgressBar bar = new ProgressBar();
        bar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        bar.setPrefWidth(380);
        VBox box = new VBox(12, head, sub, bar);
        box.setPadding(new Insets(18));
        Stage st = new Stage();
        st.initOwner(owner);
        st.initModality(Modality.WINDOW_MODAL);
        st.setTitle("检查更新");
        Scene scene = new Scene(box);
        try {
            scene.getStylesheets().add(UpdateUI.class.getResource("/app.css").toExternalForm());
        } catch (Exception ignore) {
            // 同上
        }
        st.setScene(scene);
        st.setResizable(false);
        st.show();
        return st;
    }

    private static String rootMessage(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) {
            c = c.getCause();
        }
        String m = c.getMessage();
        return (m == null || m.isBlank()) ? c.getClass().getSimpleName() : m;
    }

    /** 拿不到外部传进来的数据目录时，用默认工作区（更新前备份用，拿不到就不备份）。 */
    private static Path resolveDataDir(Path given) {
        if (given != null) {
            return given;
        }
        try {
            return new com.taskflow.db.AppPaths().root();
        } catch (Throwable e) {
            return null;
        }
    }

    /** 更新模块自己的流水账：排查"为什么不提示"时只能靠它（javaw 没有控制台）。 */
    private static void log(String msg) {
        try {
            Path dir = UpdateState.stateDir();
            java.nio.file.Files.createDirectories(dir);
            String line = java.time.LocalDateTime.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                    + "  " + msg + System.lineSeparator();
            java.nio.file.Files.writeString(dir.resolve("update.log"), line,
                    java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Throwable ignore) {
            // 日志写不了不能影响更新
        }
    }
}
