package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.core.Statuses;
import com.taskflow.service.TaskService;

import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 快到期的任务提醒。
 *
 * <p>设计取舍：启动就弹一个“你有 10 条逾期”的框很容易变成噪音，所以
 * <ul>
 *   <li>只在真有逾期 / 今天到期 / N 天内到期时才弹；</li>
 *   <li>一天最多打扰一次（点“今天不再提醒”就记住日期）；</li>
 *   <li>非模态，弹出来还能直接点后面的主窗，不挡手；</li>
 *   <li>提前天数、开关都在设置里，默认开、默认 3 天。</li>
 * </ul>
 */
public final class Reminder {

    public static final String KEY_ENABLED = "remind.enabled";
    public static final String KEY_DAYS = "remind.days";
    public static final String KEY_DISMISS = "remind.dismissed";
    /** 今天是否已经弹过：避免长时间开着程序时，后台检查每半小时弹一次。 */
    public static final String KEY_SHOWN = "remind.shownOn";

    private Reminder() {
    }

    /** 逾期 + 今天到期 + 未来 days 天内到期，按日期升序（没日期的最后）。 */
    public static List<Model.Task> dueList(TaskService svc, int days) {
        LocalDate today = LocalDate.now();
        LocalDate limit = today.plusDays(Math.max(0, days));
        List<Model.Task> out = new ArrayList<>();
        for (Model.Task t : svc.tasks("")) {
            if (Statuses.DONE.equals(t.status()) || Statuses.CANCELED.equals(t.status())) {
                continue;
            }
            LocalDate d = date(t.planEnd());
            if (d == null || d.isAfter(limit)) {
                continue;
            }
            out.add(t);
        }
        out.sort(Comparator.comparing((Model.Task t) -> {
            LocalDate d = date(t.planEnd());
            return d == null ? LocalDate.MAX : d;
        }));
        return out;
    }

    /** 剩余天数：负数=逾期，0=今天。日期认不出返回 null。 */
    public static Long remainDays(String planEnd) {
        LocalDate d = date(planEnd);
        return d == null ? null : ChronoUnit.DAYS.between(LocalDate.now(), d);
    }

    private static LocalDate date(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        try {
            return LocalDate.parse(s);
        } catch (Exception ex) {
            return null;
        }
    }

    /** 启动时调用：该提醒就弹，不该就静默。 */
    public static void maybeShow(TaskService svc, UiPrefs prefs, Runnable openToday) {
        maybeShow(svc, prefs, openToday, null);
    }

    /**
     * 启动时调用（带“打开某条任务”回调）：双击清单里的一行就打开那条任务，
     * 而不是笼统地跳到今日待办——文案说双击打开详情，就得真的打开详情。
     */
    public static void maybeShow(TaskService svc, UiPrefs prefs, Runnable openToday,
                                 java.util.function.Consumer<Model.Task> onOpenTask) {
        if (prefs == null || !prefs.getBool(KEY_ENABLED, true)) {
            return;
        }
        if (LocalDate.now().toString().equals(prefs.get(KEY_DISMISS, ""))) {
            return;
        }
        // 已经开始挂着程序的话，启动那次弹过就不再打扰（用户点“今天不再提醒”之前也只看一次）
        if (LocalDate.now().toString().equals(prefs.get(KEY_SHOWN, ""))) {
            return;
        }
        int days = Math.max(0, prefs.getInt(KEY_DAYS, 3));
        List<Model.Task> list = dueList(svc, days);
        if (list.isEmpty()) {
            return;
        }
        prefs.put(KEY_SHOWN, LocalDate.now().toString());
        show(svc, prefs, list, openToday, onOpenTask);
    }

    /** 设置页「立即看一次」：不管开关和今天是否已忽略，都弹出来。 */
    public static void showNow(TaskService svc, UiPrefs prefs, Runnable openToday) {
        showNow(svc, prefs, openToday, null);
    }

    public static void showNow(TaskService svc, UiPrefs prefs, Runnable openToday,
                               java.util.function.Consumer<Model.Task> onOpenTask) {
        int days = daysOf(prefs);
        List<Model.Task> list = dueList(svc, days);
        if (list.isEmpty()) {
            Dialogs.info("近 " + days + " 天内没有要到期的任务，不用盯。");
            return;
        }
        show(svc, prefs, list, openToday, onOpenTask);
    }

    private static void show(TaskService svc, UiPrefs prefs, List<Model.Task> list, Runnable openToday) {
        show(svc, prefs, list, openToday, null);
    }

    private static void show(TaskService svc, UiPrefs prefs, List<Model.Task> list, Runnable openToday,
                             java.util.function.Consumer<Model.Task> onOpenTask) {
        long late = list.stream().filter(t -> {
            Long r = remainDays(t.planEnd());
            return r != null && r < 0;
        }).count();
        long todayN = list.stream().filter(t -> {
            Long r = remainDays(t.planEnd());
            return r != null && r == 0;
        }).count();
        long soonN = list.size() - late - todayN;

        // 到期提醒一天弹一次，留条历史，免得关掉就再也想不起来今天提醒过什么
        svc.logNotify(0, "DUE", "到期提醒：逾期 " + late + " 条、今日到期 " + todayN
                + (soonN > 0 ? "、" + soonN + " 条即将到期" : ""));

        Dialog<ButtonType> d = new Dialog<>();
        d.initModality(javafx.stage.Modality.NONE);
        if (Dialogs.ownerWindow() != null) {
            d.initOwner(Dialogs.ownerWindow());
        }
        d.setTitle("到期提醒");
        d.setHeaderText("有 " + list.size() + " 条任务要盯一下"
                + (late > 0 ? "，其中逾期 " + late + " 条" : "")
                + (todayN > 0 ? "，今天到期 " + todayN + " 条" : "")
                + (soonN > 0 ? "，近 " + daysOf(prefs) + " 天到期 " + soonN + " 条" : ""));

        TableView<Model.Task> tv = new TableView<>();
        tv.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        tv.setFixedCellSize(30);
        tv.setPrefHeight(Math.min(300, 34 + 30.0 * Math.min(list.size(), 8)));

        TableColumn<Model.Task, String> when = new TableColumn<>("提醒");
        when.setPrefWidth(96);
        when.setCellValueFactory(cd -> new SimpleStringProperty(remindText(cd.getValue())));
        when.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                setStyle(empty ? "" : "-fx-font-weight: bold; -fx-text-fill: "
                        + (v != null && v.startsWith("逾期") ? "#d92d20"
                        : v != null && v.startsWith("今天") ? "#b54708" : "#5b6472") + ";");
            }
        });

        TableColumn<Model.Task, String> title = new TableColumn<>("任务");
        title.setPrefWidth(230);
        title.setCellValueFactory(cd -> new SimpleStringProperty(cd.getValue().title()));

        TableColumn<Model.Task, String> folder = new TableColumn<>("任务组");
        folder.setPrefWidth(130);
        folder.setCellValueFactory(cd -> new SimpleStringProperty(
                cd.getValue().folderName() == null ? "-" : cd.getValue().folderName()));

        TableColumn<Model.Task, String> owner = new TableColumn<>("负责人");
        owner.setPrefWidth(80);
        owner.setCellValueFactory(cd -> new SimpleStringProperty(
                cd.getValue().owner() == null || cd.getValue().owner().isBlank()
                        ? "-" : cd.getValue().owner()));

        TableColumn<Model.Task, String> plan = new TableColumn<>("计划完成");
        plan.setPrefWidth(96);
        plan.setCellValueFactory(cd -> new SimpleStringProperty(
                cd.getValue().planEnd() == null ? "-" : cd.getValue().planEnd()));

        tv.getColumns().addAll(List.of(when, title, folder, owner, plan));
        tv.getItems().addAll(list);
        tv.setPlaceholder(new Label("没有要到期的任务"));

        Label hint = new Label("双击一条可以直接打开详情；“今天不再提醒”只影响今天。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        VBox box = new VBox(8, tv, hint);
        box.setPadding(new Insets(4, 0, 0, 0));
        VBox.setVgrow(tv, Priority.ALWAYS);
        d.getDialogPane().setContent(box);
        d.getDialogPane().setPrefWidth(720);
        Theme.applyPane(d.getDialogPane());

        ButtonType openType = new ButtonType("打开今日待办", ButtonBar.ButtonData.LEFT);
        ButtonType muteType = new ButtonType("今天不再提醒", ButtonBar.ButtonData.LEFT);
        d.getDialogPane().getButtonTypes().addAll(openType, muteType, ButtonType.CLOSE);

        Button openBtn = (Button) d.getDialogPane().lookupButton(openType);
        openBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            d.close();
            if (openToday != null) {
                openToday.run();
            }
        });
        Button muteBtn = (Button) d.getDialogPane().lookupButton(muteType);
        muteBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            if (prefs != null) {
                prefs.put(KEY_DISMISS, LocalDate.now().toString());
            }
            d.close();
        });

        tv.setRowFactory(v -> {
            javafx.scene.control.TableRow<Model.Task> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(ev -> {
                if (ev.getClickCount() == 2 && !row.isEmpty()) {
                    d.close();
                    if (onOpenTask != null) {
                        onOpenTask.accept(row.getItem());
                    } else if (openToday != null) {
                        openToday.run();
                    }
                }
            });
            return row;
        });

        String shot = System.getProperty("taskflow.screenshot.remind");
        if (shot != null && !shot.isBlank()) {
            d.show();
            Screenshot.capture(d.getDialogPane().getScene(), shot, true);
            return;
        }
        // 非模态：提醒归提醒，别把主界面锁死
        d.setOnCloseRequest(e -> {
        });
        d.show();
    }

    private static int daysOf(UiPrefs prefs) {
        return prefs == null ? 3 : Math.max(0, prefs.getInt(KEY_DAYS, 3));
    }

    /**
     * 单条任务的自定义提醒：到点就弹一个小窗（非模态，不锁主界面）。
     * <p>弹出即标记已提醒，不会重复打扰；改过提醒时间会重置标记，重新到点再提醒。
     * 已完成 / 已取消的任务不再提醒——这是“提醒了也没用”的场景。
     */
    public static void checkTaskReminders(TaskService svc, java.util.function.Consumer<Model.Task> onOpen) {
        List<Model.Task> due;
        try {
            due = svc.dueReminders(null);
        } catch (RuntimeException ex) {
            return; // 提醒失败不该影响主流程
        }
        if (due.isEmpty()) {
            return;
        }
        for (Model.Task t : due) {
            svc.markRemindFired(t.id());
            if (Statuses.DONE.equals(t.status()) || Statuses.CANCELED.equals(t.status())) {
                continue;
            }
            // 留一条历史，错过了还能在「通知历史」里翻到
            svc.logNotify(t.id(), "TASK", "单条提醒：" + t.title());
            showOne(svc, t, onOpen);
        }
    }

    private static void showOne(TaskService svc, Model.Task t,
                               java.util.function.Consumer<Model.Task> onOpen) {
        Dialog<ButtonType> d = new Dialog<>();
        d.initModality(javafx.stage.Modality.NONE);
        if (Dialogs.ownerWindow() != null) {
            d.initOwner(Dialogs.ownerWindow());
        }
        d.setTitle("任务提醒");
        d.setHeaderText(null);

        Label kicker = new Label("⏰ 任务提醒");
        kicker.setStyle("-fx-text-fill: " + Theme.ink("#b54708") + "; -fx-font-size: 12px; -fx-font-weight: bold;");

        Label head = new Label(t.title());
        head.setWrapText(true);
        head.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;");

        String status = svc.statusName(t.status());
        Label meta = new Label(status
                + "　负责人：" + (t.owner() == null || t.owner().isBlank() ? "-" : t.owner())
                + "　计划完成：" + (t.planEnd() == null || t.planEnd().isBlank() ? "-" : t.planEnd())
                + (t.folderName() == null ? "" : "　任务组：" + t.folderName()));
        meta.getStyleClass().add("muted");
        meta.setWrapText(true);

        VBox box = new VBox(6, kicker, head, meta);
        box.setPadding(new Insets(10, 8, 4, 8));
        box.setPrefWidth(380);
        d.getDialogPane().setContent(box);
        Theme.applyPane(d.getDialogPane());

        ButtonType openType = new ButtonType("打开详情", ButtonBar.ButtonData.LEFT);
        ButtonType snoozeType = new ButtonType("10 分钟后再提醒", ButtonBar.ButtonData.LEFT);
        d.getDialogPane().getButtonTypes().addAll(openType, snoozeType, ButtonType.CLOSE);
        Button openBtn = (Button) d.getDialogPane().lookupButton(openType);
        openBtn.getStyleClass().add("btn-primary");
        openBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            d.close();
            if (onOpen != null) {
                onOpen.accept(t);
            }
        });
        // 正忙的时候按“稍后”：改到 10 分钟后，fired 标记同时被重置
        Button snoozeBtn = (Button) d.getDialogPane().lookupButton(snoozeType);
        snoozeBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            try {
                svc.setRemind(t.id(),
                        java.time.LocalDateTime.now().plusMinutes(10)
                                .format(Dialogs.REMIND_FMT), "");
            } catch (RuntimeException ignored) {
                // 稍后失败不该挡住关窗
            }
            d.close();
        });
        d.show();
        Screenshot.captureWindow(d.getDialogPane().getScene().getWindow(),
                "taskflow.screenshot.taskRemind");
    }

    private static String remindText(Model.Task t) {        Long r = remainDays(t.planEnd());
        if (r == null) {
            return "-";
        }
        if (r < 0) {
            return "逾期 " + (-r) + " 天";
        }
        if (r == 0) {
            return "今天到期";
        }
        return r + " 天后";
    }
}
