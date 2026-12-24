package com.taskflow.ui;

import com.taskflow.service.TaskService;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.stage.Modality;
import javafx.stage.Window;

/** 任务详情弹窗：复用详情面板，双击列表行打开。 */
public final class TaskDetailDialog {

    private TaskDetailDialog() {
    }

    public static void open(Window owner, TaskService svc, long taskId, Runnable onChanged) {
        open(owner, svc, taskId, onChanged, true);
    }

    /** block=false 仅用于自动化预览截图，正常使用走上面那个。 */
    public static void open(Window owner, TaskService svc, long taskId, Runnable onChanged, boolean block) {
        open(owner, svc, taskId, java.util.List.of(taskId), onChanged, block);
    }

    /**
     * 带「上一条 / 下一条」的详情弹窗。
     * ids 是当前列表页的任务 id 顺序，浏览时不用关窗再点下一行。
     */
    public static void open(Window owner, TaskService svc, long taskId,
                            java.util.List<Long> ids, Runnable onChanged, boolean block) {
        Dialog<ButtonType> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
            dialog.initModality(Modality.WINDOW_MODAL);
        }
        dialog.setTitle("任务详情");
        dialog.setResizable(true);

        long[] current = {taskId};
        // 详情面板里的按钮改动数据后，先刷新弹窗自身，再通知主列表
        DetailPane[] holder = new DetailPane[1];
        DetailPane pane = new DetailPane(svc, () -> {
            if (holder[0] != null) {
                holder[0].show(current[0]);
            }
            onChanged.run();
        }, () -> onChanged.run());
        holder[0] = pane;
        pane.show(current[0]);
        pane.setPrefWidth(700);
        pane.setPrefHeight(620);

        dialog.getDialogPane().setContent(pane);
        dialog.getDialogPane().setPrefSize(740, 690);
        ButtonType prevType = new ButtonType("‹ 上一条", ButtonBar.ButtonData.LEFT);
        ButtonType nextType = new ButtonType("下一条 ›", ButtonBar.ButtonData.LEFT);
        dialog.getDialogPane().getButtonTypes().addAll(prevType, nextType,
                new ButtonType("关闭", ButtonBar.ButtonData.CANCEL_CLOSE));

        int startIdx = ids.indexOf(taskId);
        java.util.function.IntConsumer go = idx -> {
            current[0] = ids.get(idx);
            holder[0].show(current[0]);
        };
        javafx.scene.control.Button prevBtn =
                (javafx.scene.control.Button) dialog.getDialogPane().lookupButton(prevType);
        javafx.scene.control.Button nextBtn =
                (javafx.scene.control.Button) dialog.getDialogPane().lookupButton(nextType);
        java.util.function.IntSupplier idxOf = () -> ids.indexOf(current[0]);
        Runnable syncNav = () -> {
            int i = idxOf.getAsInt();
            prevBtn.setDisable(i <= 0);
            nextBtn.setDisable(i < 0 || i >= ids.size() - 1);
            prevBtn.setTooltip(new javafx.scene.control.Tooltip(
                    i > 0 ? "上一条（第 " + i + " / " + ids.size() + " 条）" : "已经是第一条"));
            nextBtn.setTooltip(new javafx.scene.control.Tooltip(
                    i >= 0 && i < ids.size() - 1 ? "下一条（第 " + (i + 2) + " / " + ids.size() + " 条）" : "已经是最后一条"));
        };
        syncNav.run();
        prevBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            int i = idxOf.getAsInt();
            if (i > 0) {
                go.accept(i - 1);
                syncNav.run();
            }
        });
        nextBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            int i = idxOf.getAsInt();
            if (i >= 0 && i < ids.size() - 1) {
                go.accept(i + 1);
                syncNav.run();
            }
        });
        // 左右方向键也能翻页
        dialog.getDialogPane().setOnKeyPressed(e -> {
            int i = idxOf.getAsInt();
            if (e.getCode() == javafx.scene.input.KeyCode.LEFT && i > 0) {
                go.accept(i - 1);
                syncNav.run();
                e.consume();
            } else if (e.getCode() == javafx.scene.input.KeyCode.RIGHT
                    && i >= 0 && i < ids.size() - 1) {
                go.accept(i + 1);
                syncNav.run();
                e.consume();
            }
        });

        // 弹窗比主窗口大，默认居中会跑到屏幕外，这里按屏幕可用区域手动居中
        dialog.setOnShown(e -> {
            javafx.geometry.Rectangle2D area =
                    javafx.stage.Screen.getPrimary().getVisualBounds();
            javafx.stage.Window w = dialog.getDialogPane().getScene().getWindow();
            if (w != null) {
                w.setX(area.getMinX() + (area.getWidth() - w.getWidth()) / 2);
                w.setY(area.getMinY() + (area.getHeight() - w.getHeight()) / 2);
                if (w instanceof javafx.stage.Stage s) {
                    s.toFront();
                    s.requestFocus();
                }
            }
        });

        if (block) {
            dialog.showAndWait();
            onChanged.run();
        } else {
            dialog.show();
            // 自动化验证：截详情弹窗自身
            Screenshot.captureDialog(dialog.getDialogPane().getScene());
            // 自动化验证：点「未关闭问题 N」之后的样子（滚动 + 高亮）
            String jump = System.getProperty("taskflow.preview.jumpIssues");
            // 自动化验证：点「返工 N 次」之后的样子
            String rework = System.getProperty("taskflow.preview.jumpRework");
            // 自动化验证：展开某条问题（值写问题 id）的处理记录，截图另给 expandShot
            String reopen = System.getProperty("taskflow.preview.expandReopen");
            String expandShot = System.getProperty("taskflow.preview.expandShot");
            // 自动化验证：只滚到「提测与问题」看轮次结果
            String roundsShot = System.getProperty("taskflow.preview.jumpRounds");
            String shot = jump != null && !jump.isBlank() ? jump
                    : rework != null && !rework.isBlank() ? rework
                    : expandShot != null && !expandShot.isBlank() ? expandShot : roundsShot;
            if (shot != null && !shot.isBlank()) {
                if (jump != null && !jump.isBlank()) {
                    pane.focusOpenIssues();
                } else if (rework != null && !rework.isBlank()) {
                    pane.focusRework();
                } else if (reopen != null && !reopen.isBlank()) {
                    try {
                        pane.focusOpenIssues();
                        boolean ok = pane.toggleReopen(Long.parseLong(reopen.trim()));
                        System.out.println("[Detail] toggleReopen ok=" + ok);
                    } catch (NumberFormatException ex) {
                        System.out.println("[Detail] expandReopen 参数不是数字: " + reopen);
                    }
                } else {
                    pane.focusRounds();
                }
                final String outFile = shot;
                java.util.Timer timer = new java.util.Timer(true);
                timer.schedule(new java.util.TimerTask() {
                    @Override
                    public void run() {
                        javafx.application.Platform.runLater(() -> {
                            Screenshot.saveScene(dialog.getDialogPane().getScene(), outFile);
                            System.out.println("[Detail] saved: " + outFile);
                            System.out.flush();
                            Runtime.getRuntime().halt(0);
                        });
                    }
                }, 900);
            }
        }
    }
}
