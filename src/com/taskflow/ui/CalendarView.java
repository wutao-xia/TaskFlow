package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.core.Statuses;
import com.taskflow.db.TaskDao;
import com.taskflow.service.TaskService;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.RowConstraints;
import javafx.scene.layout.VBox;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 月历视图：按「计划完成日」把任务铺到日历上。
 *
 * <p>列表回答“有哪些活”，日历回答“哪天要交”。同一个日期格子里的任务按状态色区分，
 * 点一下就进详情；格子里超过 3 条折成「还有 N 条」，不把格子撑爆。
 */
final class CalendarView {

    private static final int MAX_CHIPS = 3;
    private static final String[] WEEK = {"一", "二", "三", "四", "五", "六", "日"};

    private final TaskService svc;
    private final Consumer<Model.Task> onOpen;

    private final VBox root = new VBox(10);
    private final Label monthTitle = new Label();
    private final Label tip = new Label();
    private final Label badTip = new Label();
    private final GridPane grid = new GridPane();

    private YearMonth cursor = YearMonth.now();

    CalendarView(TaskService svc, Consumer<Model.Task> onOpen) {
        this.svc = svc;
        this.onOpen = onOpen;

        monthTitle.getStyleClass().add("cal-title");

        Button prev = new Button("‹");
        prev.getStyleClass().add("btn-ghost");
        prev.setOnAction(e -> shift(-1));
        Button next = new Button("›");
        next.getStyleClass().add("btn-ghost");
        next.setOnAction(e -> shift(1));
        Button today = new Button("今天");
        today.getStyleClass().add("btn-ghost");
        today.setOnAction(e -> {
            cursor = YearMonth.now();
            refresh();
        });

        tip.getStyleClass().add("muted");
        tip.setText("格子里的条＝计划完成日落在这一天；点任务看详情");

        // 脏日期提示单独放底部一行：塞进顶栏会把月份标题和翻月按钮挤没
        badTip.setStyle("-fx-text-fill: " + Theme.ink("#c0392b") + "; -fx-font-size: 12px;");
        badTip.setWrapText(true);
        badTip.setVisible(false);
        badTip.setManaged(false);

        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox head = new HBox(8, prev, monthTitle, next, today, gap, tip);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(2, 2, 2, 2));

        grid.getStyleClass().add("cal-grid");
        for (int i = 0; i < 7; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(100.0 / 7);
            cc.setHgrow(Priority.ALWAYS);
            grid.getColumnConstraints().add(cc);
        }
        grid.setMaxWidth(Double.MAX_VALUE);
        grid.setMaxHeight(Double.MAX_VALUE);

        VBox.setVgrow(grid, Priority.ALWAYS);
        root.getChildren().addAll(head, weekdayRow(), grid, badTip);
        root.setPadding(new Insets(12));
        root.getStyleClass().add("cal-root");
        VBox.setVgrow(root, Priority.ALWAYS);

        refresh();
    }

    Node node() {
        return root;
    }

    private Node weekdayRow() {
        HBox row = new HBox(0);
        for (String w : WEEK) {
            Label l = new Label("周" + w);
            l.getStyleClass().add("cal-week");
            l.setMaxWidth(Double.MAX_VALUE);
            l.setAlignment(Pos.CENTER);
            HBox.setHgrow(l, Priority.ALWAYS);
            row.getChildren().add(l);
        }
        return row;
    }

    private void shift(int delta) {
        cursor = cursor.plusMonths(delta);
        refresh();
    }

    /** 切到指定月份（自检/截图用）。 */
    void showMonth(YearMonth m) {
        cursor = m;
        refresh();
    }

    YearMonth month() {
        return cursor;
    }

    /** 用最新数据重画当前月。 */
    void refresh() {
        monthTitle.setText(cursor.getYear() + " 年 " + cursor.getMonthValue() + " 月");

        LocalDate first = cursor.atDay(1);
        int offset = first.getDayOfWeek().getValue() - 1;   // 周一开头
        LocalDate start = first.minusDays(offset);
        LocalDate end = start.plusDays(41);

        Map<String, java.util.List<Model.Task>> byDay = new HashMap<>();
        List<Model.Task> tasks = svc.tasks(new TaskDao.Filter("", "", start.toString(), end.toString(),
                "", 0, true, "plan", true, "", "", false, false, ""));
        int badDates = 0;
        for (Model.Task t : tasks) {
            String d = t.planEnd() == null ? "" : t.planEnd().trim();
            if (d.isEmpty()) {
                continue;
            }
            String day = d.length() >= 10 ? d.substring(0, 10) : d;
            if (!isDate(day)) {
                // 日期不是有效值（手工改库、导入错数据）时，SQL 的字符串区间比较仍可能把它捞出来，
                // 但没有任何格子能对应上。直接丢掉会让这条任务在日历上凭空消失，所以单独计数并提示。
                badDates++;
                continue;
            }
            byDay.computeIfAbsent(day, k -> new java.util.ArrayList<>()).add(t);
        }
        tip.setText("格子里的条＝计划完成日落在这一天；点任务看详情");
        badTip.setVisible(badDates > 0);
        badTip.setManaged(badDates > 0);
        if (badDates > 0) {
            badTip.setText("⚠ 另有 " + badDates + " 条任务的计划完成日不是有效日期，排不到日历上；"
                    + "去任务列表里把这天改好，它就会回到日历上。");
        }

        grid.getChildren().clear();
        grid.getRowConstraints().clear();
        LocalDate today = LocalDate.now();
        for (int row = 0; row < 6; row++) {
            RowConstraints rc = new RowConstraints();
            rc.setPercentHeight(100.0 / 6);
            rc.setVgrow(Priority.ALWAYS);
            grid.getRowConstraints().add(rc);
            for (int col = 0; col < 7; col++) {
                LocalDate d = start.plusDays(row * 7L + col);
                grid.add(cell(d, today, byDay.getOrDefault(d.toString(), List.of())), col, row);
            }
        }
    }

    /** 能不能当日期用（前 10 位能解析成 LocalDate）。 */
    private static boolean isDate(String s) {
        try {
            LocalDate.parse(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private Node cell(LocalDate d, LocalDate today, List<Model.Task> items) {
        Label day = new Label(String.valueOf(d.getDayOfMonth()));
        day.getStyleClass().add("cal-day");
        Label count = new Label(items.isEmpty() ? "" : items.size() + " 条");
        count.getStyleClass().add("cal-day-count");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox top = new HBox(4, day, gap, count);
        top.setAlignment(Pos.CENTER_LEFT);

        VBox box = new VBox(3, top);
        box.getStyleClass().add("cal-cell");
        box.setPadding(new Insets(5, 6, 5, 6));
        box.setMinSize(0, 0);
        box.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);

        if (d.getMonthValue() != cursor.getMonthValue()) {
            box.getStyleClass().add("cal-cell-out");
        }
        if (d.equals(today)) {
            box.getStyleClass().add("cal-cell-today");
        }

        int shown = 0;
        for (Model.Task t : items) {
            if (shown >= MAX_CHIPS) {
                Label more = new Label("还有 " + (items.size() - MAX_CHIPS) + " 条");
                more.getStyleClass().add("cal-more");
                more.setOnMouseClicked(e -> onOpen.accept(items.get(MAX_CHIPS)));
                box.getChildren().add(more);
                break;
            }
            box.getChildren().add(chip(t));
            shown++;
        }
        return box;
    }

    private Node chip(Model.Task t) {
        String color = Statuses.color(t.status());
        Label l = new Label(t.title());
        l.getStyleClass().add("cal-chip");
        l.setStyle("-fx-border-color: transparent transparent transparent " + color + ";"
                + "-fx-text-fill: " + (Statuses.DONE.equals(t.status()) ? "#98a2b3" : "#374151") + ";");
        l.setMaxWidth(Double.MAX_VALUE);
        l.setTooltip(new Tooltip(t.title() + "\n" + svc.statusName(t.status())
                + (t.owner() == null || t.owner().isBlank() ? "" : " · " + t.owner())));
        l.setOnMouseClicked(e -> onOpen.accept(t));
        l.setCursor(javafx.scene.Cursor.HAND);
        return l;
    }
}
