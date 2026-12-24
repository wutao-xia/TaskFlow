package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.core.Statuses;
import com.taskflow.service.TaskService;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.effect.DropShadow;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/**
 * 桌面小组件：一条一条列出未完成任务，钉住后浮在其它窗口上面。
 *
 * <p>为什么要它：主窗一关就看不见进度了，但“今天还有几条没干完”是全天都要瞄一眼的信息。
 * 组件只读不写，双击一条直接跳主窗打开详情，避免在小窗里做编辑这种别扭事。
 */
public final class Widget {

    public static final String KEY_SHOW = "widget.show";
    public static final String KEY_PIN = "widget.pin";
    public static final String KEY_X = "widget.x";
    public static final String KEY_Y = "widget.y";
    /** 组件口径：today = 只显示今天到期和已逾期的，all = 全部未完成。 */
    public static final String KEY_SCOPE = "widget.scope";
    private static final int MAX_ROWS = 10;

    private final TaskService svc;
    private final UiPrefs prefs;
    private final Consumer<Model.Task> onOpen;
    private final Runnable onOpenMain;

    private Stage stage;
    private VBox root;
    private VBox rows;
    private Label head;
    private Label foot;
    private Button pinBtn;
    private Button scopeBtn;
    private Timeline timer;
    private double dragX;
    private double dragY;
    private Runnable onVisibility;

    public Widget(TaskService svc, UiPrefs prefs, Consumer<Model.Task> onOpen, Runnable onOpenMain) {
        this.svc = svc;
        this.prefs = prefs;
        this.onOpen = onOpen;
        this.onOpenMain = onOpenMain;
    }

    public boolean isShowing() {
        return stage != null && stage.isShowing();
    }

    /** 显示/隐藏变化时通知外面（顶栏「组件」后面的小点靠它保持准确）。 */
    public void setOnVisibility(Runnable r) {
        this.onVisibility = r;
    }

    private void fireVisibility() {
        if (onVisibility != null) {
            onVisibility.run();
        }
    }

    public void toggle() {
        if (isShowing()) {
            hide();
        } else {
            show();
        }
    }

    public void show() {
        if (stage == null) {
            build();
        }
        refresh();
        stage.show();
        stage.toFront();
        prefs.putBool(KEY_SHOW, true);
        fireVisibility();
        String shot = System.getProperty("taskflow.screenshot.widget");
        if (shot != null && !shot.isBlank()) {
            Screenshot.capture(stage.getScene(), shot, true);
            return;
        }
        if (timer == null) {
            timer = new Timeline(new KeyFrame(Duration.seconds(60), e -> refresh()));
            timer.setCycleCount(Timeline.INDEFINITE);
        }
        timer.play();
    }

    public void hide() {
        if (timer != null) {
            timer.stop();
        }
        if (stage != null) {
            savePos();
            stage.hide();
        }
        prefs.putBool(KEY_SHOW, false);
        fireVisibility();
    }

    public void close() {
        if (timer != null) {
            timer.stop();
        }
        if (stage != null) {
            stage.close();
        }
    }

    /** 外部数据变了（改任务、删任务）时叫一下。 */
    public void refreshIfShowing() {
        if (isShowing()) {
            refresh();
        }
    }

    private void build() {
        stage = new Stage(StageStyle.UNDECORATED);
        stage.setTitle("TaskFlow 未完成");
        if (Dialogs.ownerWindow() != null) {
            stage.initOwner(Dialogs.ownerWindow());
        }
        stage.setAlwaysOnTop(prefs.getBool(KEY_PIN, true));

        Label title = new Label("未完成");
        title.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: " + Theme.ink("#111827") + ";");
        title.setMinWidth(Region.USE_PREF_SIZE);
        head = new Label();
        head.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#6b7280") + ";");

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        pinBtn = new Button();
        pinBtn.setFocusTraversable(false);
        pinBtn.setStyle("-fx-background-color: transparent; -fx-font-size: 12px; -fx-cursor: hand;");
        syncPinBtn();
        pinBtn.setOnAction(e -> {
            boolean pin = !stage.isAlwaysOnTop();
            stage.setAlwaysOnTop(pin);
            prefs.putBool(KEY_PIN, pin);
            syncPinBtn();
        });

        // 口径切换：干活时只看“今天 + 逾期”，收尾时切回全部
        scopeBtn = new Button();
        scopeBtn.setFocusTraversable(false);
        syncScopeBtn();
        scopeBtn.setOnAction(e -> {
            boolean today = !"today".equals(prefs.get(KEY_SCOPE, "today"));
            prefs.put(KEY_SCOPE, today ? "today" : "all");
            syncScopeBtn();
            refresh();
        });

        Button open = new Button("↗");        open.setFocusTraversable(false);
        open.setStyle("-fx-background-color: transparent; -fx-font-size: 12px; -fx-cursor: hand;");
        open.setTooltip(new Tooltip("打开主窗口"));
        open.setOnAction(e -> {
            if (onOpenMain != null) {
                onOpenMain.run();
            }
        });

        Button closeBtn = new Button("×");
        closeBtn.setFocusTraversable(false);
        closeBtn.setStyle("-fx-background-color: transparent; -fx-font-size: 14px; -fx-cursor: hand;"
                + " -fx-text-fill: " + Theme.ink("#6b7280") + ";");
        closeBtn.setTooltip(new Tooltip("关闭组件（顶栏「组件」可再打开）"));
        closeBtn.setOnAction(e -> hide());

        HBox bar = new HBox(6, title, head, sp, scopeBtn, pinBtn, open, closeBtn);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(8, 8, 6, 10));

        rows = new VBox(0);
        rows.setPadding(new Insets(0, 6, 4, 6));

        foot = new Label();
        foot.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#6b7280") + ";");
        foot.setPadding(new Insets(2, 10, 8, 10));
        foot.setWrapText(true);

        VBox box = new VBox(0, bar, rows, foot);
        root = box;
        box.setStyle("-fx-background-color: white; -fx-background-radius: 10;"
                + " -fx-border-color: #e5e7eb; -fx-border-radius: 10;");
        box.setEffect(new DropShadow(14, 0, 4, Color.rgb(17, 24, 39, 0.18)));

        Scene scene = new Scene(box);
        scene.setFill(Color.TRANSPARENT);
        stage.setScene(scene);
        stage.setWidth(340);
        stage.setHeight(360);

        // 位置：记住上次；第一次出现在右上角（不压住任务栏）
        double x = prefs.getInt(KEY_X, Integer.MIN_VALUE);
        double y = prefs.getInt(KEY_Y, Integer.MIN_VALUE);
        javafx.geometry.Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        if (x == Integer.MIN_VALUE || y == Integer.MIN_VALUE) {
            x = vb.getMaxX() - 320;
            y = vb.getMinY() + 80;
        }
        stage.setX(x);
        stage.setY(y);

        // 拖动：只有顶部那条能拖，正文里还要能点任务
        bar.setOnMousePressed(e -> {
            dragX = e.getSceneX();
            dragY = e.getSceneY();
        });
        bar.setOnMouseDragged(e -> {
            stage.setX(e.getScreenX() - dragX);
            stage.setY(e.getScreenY() - dragY);
        });
        bar.setOnMouseReleased(e -> savePos());
        stage.setOnHidden(e -> savePos());

        // 右键菜单：小窗没有标题栏，刷新/置顶/隐藏这些常用动作只能靠右键
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        javafx.scene.control.MenuItem refreshItem = new javafx.scene.control.MenuItem("刷新");
        refreshItem.setOnAction(e -> refresh());
        javafx.scene.control.MenuItem pinItem = new javafx.scene.control.MenuItem("取消置顶 / 置顶");
        pinItem.setOnAction(e -> {
            boolean pin = !stage.isAlwaysOnTop();
            stage.setAlwaysOnTop(pin);
            prefs.putBool(KEY_PIN, pin);
            syncPinBtn();
        });
        javafx.scene.control.MenuItem hideItem = new javafx.scene.control.MenuItem("隐藏组件");
        hideItem.setOnAction(e -> hide());
        menu.getItems().addAll(refreshItem, pinItem, new javafx.scene.control.SeparatorMenuItem(), hideItem);
        box.setOnContextMenuRequested(e -> menu.show(box, e.getScreenX(), e.getScreenY()));
    }

    private void syncScopeBtn() {
        boolean today = "today".equals(prefs.get(KEY_SCOPE, "today"));
        scopeBtn.setText(today ? "今天" : "全部");
        scopeBtn.setStyle("-fx-background-color: " + (today ? "#eef3ff" : "#f4f5f7") + ";"
                + " -fx-text-fill: " + (today ? "#2f6fed" : "#5b6472") + ";"
                + " -fx-font-size: 10.5px; -fx-padding: 1 6 1 6; -fx-background-radius: 9;"
                + " -fx-cursor: hand;");
        scopeBtn.setTooltip(new Tooltip(today
                ? "当前只看今天到期和已逾期的，点一下切到全部未完成"
                : "当前显示全部未完成，点一下只看今天和逾期"));
    }

    private void syncPinBtn() {
        boolean pin = stage.isAlwaysOnTop();
        // 小窗里只放图标，文字会把标题和任务名挤成省略号
        pinBtn.setText(pin ? "📌" : "📍");
        pinBtn.setStyle("-fx-background-color: transparent; -fx-font-size: 11px; -fx-cursor: hand;"
                + " -fx-text-fill: " + (pin ? "#2f6fed" : "#6b7280") + ";");
        pinBtn.setTooltip(new Tooltip(pin ? "已置于其它窗口上层，点一下取消" : "点一下钉在最上层"));
    }

    private void savePos() {
        if (stage != null && stage.isShowing()) {
            prefs.putInt(KEY_X, (int) Math.round(stage.getX()));
            prefs.putInt(KEY_Y, (int) Math.round(stage.getY()));
        }
    }

    private void refresh() {
        if (rows == null) {
            return;
        }
        List<Model.Task> open = new ArrayList<>();
        boolean todayOnly = "today".equals(prefs.get(KEY_SCOPE, "today"));
        LocalDate now = LocalDate.now();
        for (Model.Task t : svc.tasks("")) {
            if (Statuses.DONE.equals(t.status()) || Statuses.CANCELED.equals(t.status())) {
                continue;
            }
            if (todayOnly) {
                LocalDate d = date(t.planEnd());
                if (d == null || d.isAfter(now)) {
                    continue;
                }
            }
            open.add(t);
        }
        open.sort(Comparator.comparing((Model.Task t) -> {
            LocalDate d = date(t.planEnd());
            return d == null ? LocalDate.MAX : d;
        }));
        long late = open.stream().filter(t -> {
            LocalDate d = date(t.planEnd());
            return d != null && d.isBefore(now);
        }).count();
        long todayN = open.stream().filter(t -> now.equals(date(t.planEnd()))).count();
        head.setText("共 " + open.size() + " 条");

        rows.getChildren().clear();
        if (open.isEmpty()) {
            Label empty = new Label(todayOnly ? "今天没有要到期的任务" : "没有未完成任务，休息一下");
            empty.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.ink("#9aa3af") + "; -fx-padding: 12 4 12 6;");
            rows.getChildren().add(empty);
        }
        int n = Math.min(MAX_ROWS, open.size());
        for (int i = 0; i < n; i++) {
            rows.getChildren().add(row(open.get(i)));
        }
        if (open.size() > n) {
            Label more = new Label("还有 " + (open.size() - n) + " 条，去主窗看全部");
            more.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#2f6fed") + "; -fx-padding: 4 4 2 6;"
                    + " -fx-cursor: hand;");
            more.setOnMouseClicked(e -> {
                if (onOpenMain != null) {
                    onOpenMain.run();
                }
            });
            rows.getChildren().add(more);
        }
        foot.setText(todayOnly
                ? "逾期 " + late + " 条 · 今天到期 " + todayN + " 条 · 双击打开详情"
                : "逾期 " + late + " 条 · 今天到期 " + todayN + " 条 · 全部未完成 · 双击打开详情");
        // 高度按条数算：只有 2 条任务时不要留一大片空白，也别把最后一行切一半
        int shown = Math.min(MAX_ROWS, open.size());
        double h = 44 + Math.max(1, shown) * 26 + 38;
        if (open.size() > shown) {
            h += 22;
        }
        if (stage != null) {
            stage.setHeight(Math.max(130, Math.min(560, h)));
        }
    }

    private HBox row(Model.Task t) {
        Label dot = new Label("•");
        LocalDate d = date(t.planEnd());
        String color = "#9aa3af";
        if (d != null) {
            long r = ChronoUnit.DAYS.between(LocalDate.now(), d);
            color = r < 0 ? "#d92d20" : r == 0 ? "#b54708" : "#12b76a";
        }
        dot.setStyle("-fx-text-fill: " + color + "; -fx-font-size: 14px;");

        Label name = new Label(t.title());
        name.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.ink("#111827") + ";");
        name.setMaxWidth(240);
        name.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        Label due = new Label(d == null ? "未排期" : d.toString().substring(5));
        due.setStyle("-fx-font-size: 10.5px; -fx-text-fill: " + color + ";");

        HBox h = new HBox(6, dot, name, sp, due);
        h.setAlignment(Pos.CENTER_LEFT);
        h.setPadding(new Insets(4, 4, 4, 4));
        h.setStyle("-fx-background-radius: 6;");
        h.setOnMouseEntered(e -> h.setStyle("-fx-background-color: #f3f5f9; -fx-background-radius: 6;"));
        h.setOnMouseExited(e -> h.setStyle("-fx-background-radius: 6;"));
        h.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                if (onOpen != null) {
                    onOpen.accept(t);
                }
            }
        });
        Tooltip.install(h, new Tooltip(t.title() + "\n任务组：" + (t.folderName() == null ? "-" : t.folderName())
                + "\n计划完成：" + (t.planEnd() == null || t.planEnd().isBlank() ? "未排期" : t.planEnd())
                + "\n双击打开详情"));
        return h;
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
}
