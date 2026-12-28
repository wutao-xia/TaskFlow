package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.service.TaskService;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/**
 * 回收站页：顶栏「回收站」点进来就是这一页，跟任务组/任务一样是切页，不再弹窗。
 *
 * <p>原来是个 Dialog，问题很实在：回收站是要在里面慢慢挑（恢复几条、彻底删几条）的地方，
 * 弹窗一开就挡住列表，想对照任务组还得先关掉；窗体能拖不能缩放，长标题看不全。
 * 做成页以后跟其它页共用顶栏导航、共用宽度，表格也能跟着窗口长。
 */
public final class RecyclePage extends BorderPane {

    private final TaskService svc;
    private final Runnable onChange;

    private final TextField kw = new TextField();
    private final Label count = new Label();
    private final TableView<Model.DeletedTask> table = new TableView<>();
    private final TableView<Model.Folder> folderTable = new TableView<>();
    private final TabPane tabs = new TabPane();

    private int keepDays = 30;

    public RecyclePage(TaskService svc, Runnable onChange) {
        this.svc = svc;
        this.onChange = onChange;
        getStyleClass().add("page");

        Label title = new Label("回收站");
        title.getStyleClass().add("page-title");
        Label hint = new Label("删除是软删，进来的任务和任务组都能恢复；「彻底删除」才真删记录和附件文件，不可找回。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        VBox box = new VBox(12, title, hint, buildTabs());
        box.setPadding(new Insets(12, 14, 14, 14));
        VBox.setVgrow(tabs, Priority.ALWAYS);
        setCenter(box);
    }

    /** 每次切进这一页都重新读库：别的地方删了/恢复了，这里必须跟着变。 */
    public void refresh() {
        keepDays = UiPrefs.load(svc.dataDir()).getInt(SettingsPage.KEY_KEEP_DAYS, 30);
        if (keepDays <= 0) {
            keepDays = 30;
        }
        reloadTasks();
        reloadFolders();
    }

    /** 自动化预览用：切到「已删除任务组」页签。 */
    public void selectFolderTab() {
        tabs.getSelectionModel().select(1);
    }

    private TabPane buildTabs() {
        tabs.getTabs().addAll(new Tab("已删除任务", buildTaskPane()),
                new Tab("已删除任务组", buildFolderPane()));
        tabs.getStyleClass().add("flat-tabs");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        return tabs;
    }

    // ---------------- 已删除任务 ----------------

    private VBox buildTaskPane() {
        kw.setPromptText("标题 / 负责人 / 发布人");
        kw.setPrefWidth(260);
        Button search = new Button("查询");
        search.getStyleClass().add("btn-primary");
        search.setOnAction(e -> reloadTasks());
        kw.setOnAction(e -> reloadTasks());
        count.getStyleClass().add("muted");

        TableColumn<Model.DeletedTask, String> cTitle = col("任务标题", 260,
                d -> d.title());
        TableColumn<Model.DeletedTask, String> cOwner = col("负责人", 78,
                d -> blank(d.owner()));
        TableColumn<Model.DeletedTask, String> cReq = col("发布人", 78,
                d -> blank(d.requester()));
        TableColumn<Model.DeletedTask, String> cFolder = col("所属任务组", 200,
                d -> blank(d.folderName()));
        // 用完整日期时间：只显示 “12-23 10:30” 时跨年记录会看不出是哪一年
        TableColumn<Model.DeletedTask, String> cTime = col("删除时间", 150,
                d -> com.taskflow.core.Times.fullDisplay(d.deletedAt()));
        // 快过保留期的要先恢复：只剩几天时给橙字，超期给红字，别等清理完才发现恢复不了
        TableColumn<Model.DeletedTask, String> cLeft = col("剩余保留", 88, d -> {
            long left = leftDays(d.deletedAt(), keepDays);
            return left < 0 ? "已超期" : left + " 天";
        });
        cLeft.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                if (empty || v == null) {
                    setStyle("");
                } else if (v.startsWith("已超期")) {
                    setStyle("-fx-text-fill: " + Theme.ink("#b42318") + "; -fx-font-weight: bold;");
                } else if (v.length() <= 3) {
                    setStyle("-fx-text-fill: " + Theme.ink("#a45c00") + ";");
                } else {
                    setStyle("-fx-text-fill: " + Theme.ink("#5b6472") + ";");
                }
            }
        });
        table.getColumns().addAll(List.of(cTitle, cOwner, cReq, cFolder, cTime, cLeft));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setPlaceholder(new Label("回收站里没有已删除的任务"));

        Button restore = new Button("恢复选中");
        restore.getStyleClass().add("btn-ghost");
        restore.setMinWidth(Region.USE_PREF_SIZE);
        restore.setOnAction(e -> restoreTasks(restore));

        Button purge = new Button("彻底删除");
        purge.getStyleClass().add("btn-danger");
        purge.setMinWidth(Region.USE_PREF_SIZE);
        purge.setOnAction(e -> purgeTasks());

        // 双击直接恢复：翻到那一条最常见的动作就是“把它弄回来”
        table.setRowFactory(tv -> {
            TableRow<Model.DeletedTask> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    restore.fire();
                }
            });
            return row;
        });

        // 全选：清理时经常是“全都要删”，一条条勾太费事；反过来手动点掉几条，勾选框也要跟着变成未选
        CheckBox all = new CheckBox("全选");
        all.setOnAction(e -> {
            if (all.isSelected()) {
                table.getSelectionModel().selectAll();
            } else {
                table.getSelectionModel().clearSelection();
            }
        });
        table.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<Model.DeletedTask>) c -> {
                    int n = table.getSelectionModel().getSelectedItems().size();
                    all.setSelected(n > 0 && n == table.getItems().size());
                });

        Button empty = new Button("清空回收站");
        empty.getStyleClass().add("btn-danger");
        empty.setMinWidth(Region.USE_PREF_SIZE);
        empty.setOnAction(e -> wipeAll());

        HBox top = new HBox(8, kw, search, count);
        top.setAlignment(Pos.CENTER_LEFT);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox actions = new HBox(8, all, restore, purge, gap, empty);
        actions.setAlignment(Pos.CENTER_LEFT);

        Label keepHint = new Label("保留期只做提醒，不会自动删数据：超期的条目仍可恢复；"
                + "确认不要的用「彻底删除」，也可以在「数据体检」里一键清理。");
        keepHint.getStyleClass().add("muted");
        keepHint.setWrapText(true);

        VBox box = new VBox(10, top, table, actions, keepHint);
        box.setPadding(new Insets(10, 4, 4, 4));
        VBox.setVgrow(table, Priority.ALWAYS);
        return box;
    }

    private void reloadTasks() {
        String key = kw.getText() == null ? "" : kw.getText().trim();
        List<Model.DeletedTask> items = svc.deletedTasks(key);
        table.getItems().setAll(items);
        count.setText("共 " + svc.deletedTaskCount() + " 条已删除任务"
                + (key.isEmpty() ? "" : "（当前筛选 " + items.size() + " 条）"));
    }

    private void restoreTasks(Button trigger) {
        List<Model.DeletedTask> picked = new ArrayList<>(table.getSelectionModel().getSelectedItems());
        if (picked.isEmpty()) {
            Dialogs.info("请先选择要恢复的任务（Ctrl / Shift 可多选）");
            return;
        }
        long over = 0;
        for (Model.DeletedTask t : picked) {
            if (leftDays(t.deletedAt(), keepDays) < 0) {
                over++;
            }
        }
        if (over > 0 && !Dialogs.confirm("选中的 " + picked.size() + " 条里有 " + over
                + " 条已超过保留期（" + keepDays + " 天）。\n\n"
                + "超期不会自动删数据，仍然可以恢复；如果确认不要了，"
                + "建议直接「彻底删除」腾出位置。\n\n继续恢复？")) {
            return;
        }
        int ok = 0;
        for (Model.DeletedTask t : picked) {
            try {
                // 期间可能已被另一个入口彻底删掉，只有真的改了行才算恢复
                if (svc.restoreTask(t.id())) {
                    ok++;
                }
            } catch (Exception ex) {
                Dialogs.error("「" + t.title() + "」恢复失败：" + ex.getMessage());
            }
        }
        refresh();
        notifyChange();
        if (ok > 1) {
            Dialogs.info(ok == picked.size() ? "已恢复 " + ok + " 条任务"
                    : "已恢复 " + ok + " 条，另有 " + (picked.size() - ok) + " 条已经不在回收站里了");
        }
    }

    private void purgeTasks() {
        List<Model.DeletedTask> picked = new ArrayList<>(table.getSelectionModel().getSelectedItems());
        if (picked.isEmpty()) {
            Dialogs.info("请先选择要彻底删除的任务（Ctrl / Shift 可多选）");
            return;
        }
        String head = picked.size() == 1
                ? "确定彻底删除任务「" + picked.get(0).title() + "」？\n\n"
                : "确定彻底删除选中的 " + picked.size() + " 条任务？\n\n";
        if (!Dialogs.confirm(head
                + "将永久删除这些任务及其状态流转、提交轮次与问题记录，并删除附件文件，"
                + "此操作不可恢复。\n经验备忘会保留，但解除与任务的关联。")) {
            return;
        }
        int done = 0;
        for (Model.DeletedTask t : picked) {
            try {
                svc.permanentDeleteTask(t.id());
                done++;
            } catch (Exception ex) {
                Dialogs.error("「" + t.title() + "」彻底删除失败：" + ex.getMessage());
            }
        }
        refresh();
        notifyChange();
        if (done > 1) {
            Dialogs.info("已彻底删除 " + done + " 条任务");
        }
    }

    // ---------------- 已删除任务组 ----------------

    private VBox buildFolderPane() {
        TableColumn<Model.Folder, String> fcName = col("任务组名称", 260, Model.Folder::name);
        TableColumn<Model.Folder, String> fcReq = col("发布人", 90, f -> blank(f.requester()));
        TableColumn<Model.Folder, String> fcTime = col("计划时间", 120, f -> blank(f.scheduledAt()));
        TableColumn<Model.Folder, Number> fcCount = new TableColumn<>("未完成任务");
        fcCount.setCellValueFactory(d -> new javafx.beans.property.SimpleIntegerProperty(
                d.getValue().openCount()));
        fcCount.setPrefWidth(90);
        folderTable.getColumns().addAll(List.of(fcName, fcReq, fcTime, fcCount));
        folderTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        // 和任务页签一致：可以多选，才有「全选」的意义
        folderTable.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        folderTable.setPlaceholder(new Label("回收站里没有已归档的任务组"));

        Button restoreFolder = new Button("恢复选中任务组");
        restoreFolder.getStyleClass().add("btn-ghost");
        restoreFolder.setMinWidth(Region.USE_PREF_SIZE);
        restoreFolder.setOnAction(e -> restoreFolders());
        folderTable.setRowFactory(tv -> {
            TableRow<Model.Folder> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    restoreFolder.fire();
                }
            });
            return row;
        });

        Button purgeFolder = new Button("彻底删除");
        purgeFolder.getStyleClass().add("btn-danger");
        purgeFolder.setMinWidth(Region.USE_PREF_SIZE);
        purgeFolder.setOnAction(e -> purgeFolders());

        CheckBox all = new CheckBox("全选");
        all.setOnAction(e -> {
            if (all.isSelected()) {
                folderTable.getSelectionModel().selectAll();
            } else {
                folderTable.getSelectionModel().clearSelection();
            }
        });
        folderTable.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<Model.Folder>) c -> {
                    int n = folderTable.getSelectionModel().getSelectedItems().size();
                    all.setSelected(n > 0 && n == folderTable.getItems().size());
                });

        Button empty = new Button("清空回收站");
        empty.getStyleClass().add("btn-danger");
        empty.setMinWidth(Region.USE_PREF_SIZE);
        empty.setOnAction(e -> wipeAll());

        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox actions = new HBox(8, all, restoreFolder, purgeFolder, gap, empty);
        actions.setAlignment(Pos.CENTER_LEFT);

        Label hint = new Label("任务组删除是归档，组内任务仍保留；彻底删除只允许没有未删除任务的空组。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        VBox box = new VBox(10, folderTable, actions, hint);
        box.setPadding(new Insets(10, 4, 4, 4));
        VBox.setVgrow(folderTable, Priority.ALWAYS);
        return box;
    }

    private void reloadFolders() {
        folderTable.getItems().setAll(svc.archivedFolders());
    }

    private void restoreFolders() {
        List<Model.Folder> picked = new ArrayList<>(folderTable.getSelectionModel().getSelectedItems());
        if (picked.isEmpty()) {
            Dialogs.info("请先选择要恢复的任务组（Ctrl / Shift 可多选）");
            return;
        }
        int ok = 0;
        for (Model.Folder f : picked) {
            try {
                svc.restoreFolder(f.id());
                ok++;
            } catch (Exception ex) {
                Dialogs.error("「" + f.name() + "」恢复失败：" + ex.getMessage());
            }
        }
        refresh();
        notifyChange();
        if (picked.size() > 1) {
            Dialogs.info("已恢复 " + ok + " 个任务组");
        }
    }

    private void purgeFolders() {
        List<Model.Folder> picked = new ArrayList<>(folderTable.getSelectionModel().getSelectedItems());
        if (picked.isEmpty()) {
            Dialogs.info("请先选择要彻底删除的任务组（Ctrl / Shift 可多选）");
            return;
        }
        String head = picked.size() == 1
                ? "确定彻底删除任务组「" + picked.get(0).name() + "」？\n\n"
                : "确定彻底删除选中的 " + picked.size() + " 个任务组？\n\n";
        if (!Dialogs.confirm(head
                + "这些任务组的附件文件会被删除，任务组记录不可恢复。\n"
                + "仅允许删除没有未完成任务的空组；已在回收站的任务和经验备忘不会被删除，"
                + "但会解除与该任务组的关联（变为未分组）。")) {
            return;
        }
        int done = 0;
        int failed = 0;
        String lastErr = null;
        for (Model.Folder f : picked) {
            try {
                svc.permanentDeleteFolder(f.id());
                done++;
            } catch (Exception ex) {
                failed++;
                lastErr = ex.getMessage();
            }
        }
        refresh();
        notifyChange();
        if (picked.size() > 1) {
            Dialogs.info("已彻底删除 " + done + " 个任务组"
                    + (failed > 0 ? "；" + failed + " 个没删掉（组里还有未删除的任务）" : ""));
        } else if (failed > 0) {
            Dialogs.error("彻底删除失败：" + (lastErr == null ? "任务组里还有未删除的任务" : lastErr));
        }
    }

    // ---------------- 清空回收站 ----------------

    /** 任务 + 任务组一次清完；先把手上有多少条说清楚，再做。 */
    private void wipeAll() {
        int taskCount = svc.deletedTaskCount();
        int folderCount = svc.archivedFolders().size();
        if (taskCount == 0 && folderCount == 0) {
            Dialogs.info("回收站已经是空的");
            return;
        }
        if (!Dialogs.confirm("清空回收站？\n\n"
                + "会彻底删除 " + taskCount + " 条已删除任务"
                + (folderCount > 0 ? " 和 " + folderCount + " 个已归档任务组" : "")
                + "，连同它们的流转记录、提测轮次与问题、清单和附件文件。\n"
                + "任务组里要是有没删掉的任务，会被跳过（不动那些任务）。\n\n"
                + "此操作不可恢复。")) {
            return;
        }
        int[] r = svc.emptyRecycleBin();
        refresh();
        notifyChange();
        String msg = "已彻底删除 " + r[0] + " 条任务";
        if (r[1] > 0) {
            msg += "、" + r[1] + " 个任务组";
        }
        if (r[2] > 0) {
            msg += "；另有 " + r[2] + " 个任务组里还有未删除的任务，没有动它们";
        }
        Dialogs.info(msg);
    }

    // ---------------- 小工具 ----------------

    /** 任务/任务组列表都要同一个「取值 → 列」的写法，省得每个列重复四行。 */
    private static <T> TableColumn<T, String> col(String title, double width,
                                                  java.util.function.Function<T, String> getter) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                getter.apply(d.getValue())));
        c.setPrefWidth(width);
        return c;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }

    /** 距离保留期到期还有几天：负数表示已超期。 */
    private long leftDays(String deletedAt, int keep) {
        try {
            java.time.LocalDate dd = java.time.LocalDate.parse(
                    deletedAt.substring(0, Math.min(10, deletedAt.length())));
            long passed = java.time.temporal.ChronoUnit.DAYS.between(dd, java.time.LocalDate.now());
            return keep - passed;
        } catch (RuntimeException e) {
            return keep;
        }
    }

    private void notifyChange() {
        if (onChange != null) {
            onChange.run();
        }
    }
}
