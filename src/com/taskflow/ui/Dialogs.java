package com.taskflow.ui;

import com.taskflow.core.DomainException;
import com.taskflow.core.Model;
import com.taskflow.db.TaskDao;
import com.taskflow.service.TaskService;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 所有弹窗集中在这里，避免散落在各处。 */
public final class Dialogs {

    /** 提醒时间统一格式：yyyy-MM-dd HH:mm。 */
    static final java.time.format.DateTimeFormatter REMIND_FMT =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private Dialogs() {
    }

    /** 主窗口，作为没有更合适 owner 时的兜底。启动时由 Main 注入。 */
    private static javafx.stage.Window MAIN_OWNER;

    public static void initOwner(javafx.stage.Window owner) {
        MAIN_OWNER = owner;
    }

    /**
     * 让弹窗挂在当前最前面的窗口上，并置顶。
     * 不设置 owner 的话，弹窗不会跟随主窗口，很容易被已经打开的详情窗/主窗口盖住看不见。
     */
    public static <D extends javafx.scene.control.Dialog<?>> D attach(D dialog) {
        javafx.stage.Window owner = frontWindow();
        if (owner != null) {
            try {
                dialog.initOwner(owner);
                dialog.initModality(javafx.stage.Modality.WINDOW_MODAL);
            } catch (IllegalStateException ignored) {
                // 已经显示过的窗口不能重新设 owner，忽略即可
            }
        }
        dialog.setOnShown(e -> {
            if (dialog.getDialogPane() != null && dialog.getDialogPane().getScene() != null
                    && dialog.getDialogPane().getScene().getWindow() instanceof javafx.stage.Stage s) {
                s.toFront();
                s.requestFocus();
            }
        });
        // 深色主题 / 字号：弹窗是独立 Scene，必须在这里统一套一遍，
        // 否则主窗黑了、弹窗还是白底（所有弹窗都走 attach，这是唯一入口）。
        if (dialog.getDialogPane() != null) {
            Theme.applyPane(dialog.getDialogPane());
        }
        return dialog;
    }

    /** 给不弹模态框的窗口（提醒、桌面组件）拿 owner 用。 */
    public static javafx.stage.Window ownerWindow() {
        return frontWindow();
    }

    /** 取当前最前面的可见窗口：优先有焦点的，否则取最后打开的那个。 */    private static javafx.stage.Window frontWindow() {
        javafx.stage.Window last = null;
        for (javafx.stage.Window w : javafx.stage.Window.getWindows()) {
            if (!w.isShowing()) {
                continue;
            }
            if (w.isFocused()) {
                return w;
            }
            last = w;
        }
        return last != null ? last : MAIN_OWNER;
    }

    public static void error(String message) {
        Alert a = attach(new Alert(Alert.AlertType.WARNING));
        a.setTitle("提示");
        a.setHeaderText(null);
        setBody(a, message);
        a.showAndWait();
    }

    public static void info(String message) {
        Alert a = attach(new Alert(Alert.AlertType.INFORMATION));
        a.setTitle("提示");
        a.setHeaderText(null);
        setBody(a, message);
        a.showAndWait();
    }

    /**
     * 把多行文本完整放进弹窗。
     *
     * <p>不能用 {@code setContentText}：Alert 默认那个文本控件在行数多的时候会按"够用就行"
     * 给高度，末尾直接变成省略号。实测"上一版没能启动…"这类长说明只显示到一半，
     * 用户看不到"数据备份在哪"和"日志在哪"—— 恰恰是最需要的两句。
     * 这里换成自己换行的 Label，并按最长一行估宽度，短提示也不会被撑成一个大白框。
     */
    private static void setBody(Alert a, String message) {
        javafx.scene.control.Label body = new javafx.scene.control.Label(message == null ? "" : message);
        body.setWrapText(true);
        int longest = 0;
        for (String line : String.valueOf(message).split("\n")) {
            // 中文字符按 1 个宽度算，ASCII 按 0.55 估，够用即可
            int w = 0;
            for (int i = 0; i < line.length(); i++) {
                w += line.charAt(i) < 128 ? 1 : 2;
            }
            longest = Math.max(longest, w);
        }
        double width = Math.min(760, Math.max(300, longest * 7.0 + 40));
        body.setPrefWidth(width);
        body.setMaxWidth(width);
        body.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        a.getDialogPane().setContent(body);
    }

    /** 是 / 否确认，默认返回 false。 */
    public static boolean confirm(String message) {
        Alert a = attach(new Alert(Alert.AlertType.CONFIRMATION));
        a.setTitle("确认");
        a.setHeaderText(null);
        setBody(a, message);
        return a.showAndWait().filter(bt -> bt == javafx.scene.control.ButtonType.OK).isPresent();
    }

    /**
     * 新建任务。preset 为当前选中的任务组，其 发布人 / 安排时间 / 地点 / 所属项目 会自动带入任务，且可当场修改。
     */
    // 新建任务时记住上次填写的任务组/项目/类别/优先级/发布人/计划天数。
    // 真实用法经常是“同一批 5 条同类别任务”，每开一次弹窗都重选一遍很烦。
    private static Long lastFolderId;
    private static Long lastProjectId;
    private static Long lastCategoryId;
    private static String lastPriority = "P2";
    private static String lastRequester = "";
    private static int lastDueDays = 7;
    private static boolean continueCreate;

    /**
     * 新建任务：勾了「建完继续建下一条」就一直开新弹窗，直到取消。
     * 返回第一个建好的任务 id（列表跳过去选中它）。
     */
    public static Optional<Long> newTask(TaskService svc, Model.Folder preset) {
        Long first = null;
        while (true) {
            Optional<Long> r = newTaskOnce(svc, preset);
            if (r.isEmpty()) {
                return first == null ? Optional.empty() : Optional.of(first);
            }
            if (first == null) {
                first = r.get();
            }
            if (!continueCreate) {
                return Optional.of(first);
            }
        }
    }

    private static Optional<Long> newTaskOnce(TaskService svc, Model.Folder preset) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("新建任务");
        dialog.setHeaderText(null);
        ButtonType ok = new ButtonType("创建", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField title = new TextField();
        title.setPromptText("一句话说明要做什么，例如：修复订单导出超时");
        TextArea desc = new TextArea();
        desc.setPromptText("背景、要做到什么程度、需要谁配合…（可留空）");
        desc.setPrefRowCount(3);

        ComboBox<String> priority = priorityBox(svc, "P2");
        // 建的时候就能定状态，省得建完再去右键标记
        ComboBox<String> statusInit = statusBox(svc, "TODO");

        ComboBox<Model.Folder> folderBox = folderBox(svc, preset);

        ComboBox<Model.DictItem> projectBox = projectBox(svc);
        ComboBox<Model.DictItem> category = categoryBox(svc, "");
        ComboBox<String> branch = branchBox(svc, "");

        PersonField requester = new PersonField(svc, "", "谁安排的");
        DatePicker scheduled = new DatePicker();
        scheduled.setPromptText("任务安排时间");
        TextField place = new TextField();
        place.setPromptText("例如：市局三楼会议室 / 现场");
        DatePicker due = new DatePicker(LocalDate.now().plusDays(7));
        // 计划开始默认今天：只填完成日的任务在时间线上只是一格，填了开始日才是一段
        DatePicker start = new DatePicker(LocalDate.now());

        // 任务组切换时把它的属性带过来（已手工填过的不覆盖）
        Runnable fillFromFolder = () -> {
            Model.Folder f = folderBox.getValue();
            if (f == null) {
                return;
            }
            if (requester.value().isBlank()) {
                requester.setValue(f.requester());
            }
            if (scheduled.getValue() == null && f.scheduledAt() != null && f.scheduledAt().length() >= 10) {
                try {
                    scheduled.setValue(LocalDate.parse(f.scheduledAt().substring(0, 10)));
                } catch (Exception ignored) {
                    // 任务组里的时间格式异常就不预填
                }
            }
            if (place.getText() == null || place.getText().isBlank()) {
                place.setText(f.place());
            }
            if (projectBox.getValue() == null && f.projectId() > 0) {
                projectBox.setValue(findInBox(svc, TaskService.DICT_PROJECT, projectBox, f.projectId()));
            }
        };
        folderBox.valueProperty().addListener((o, a, b) -> fillFromFolder.run());
        fillFromFolder.run();

        // 回填上次的选择；外面指定了任务组时以指定为准
        if (preset == null && lastFolderId != null) {
            for (Model.Folder f : folderBox.getItems()) {
                if (f != null && f.id() == lastFolderId) {
                    folderBox.setValue(f);
                    break;
                }
            }
        }
        if (lastProjectId != null) {
            Model.DictItem p = findInBox(svc, TaskService.DICT_PROJECT, projectBox, lastProjectId);
            if (p != null) {
                projectBox.setValue(p);
            }
        }
        if (lastCategoryId != null) {
            Model.DictItem c = findInBox(svc, TaskService.DICT_CATEGORY, category, lastCategoryId);
            if (c != null) {
                category.setValue(c);
            }
        }
        if (lastPriority != null && !lastPriority.isBlank()) {
            priority.setValue(lastPriority);
        }
        if (requester.value().isBlank()
                && lastRequester != null && !lastRequester.isBlank()) {
            requester.setValue(lastRequester);
        }
        if (lastDueDays > 0) {
            due.setValue(LocalDate.now().plusDays(lastDueDays));
        }
        javafx.scene.control.CheckBox cont =
                new javafx.scene.control.CheckBox("建完继续建下一条（同类任务连续录入）");
        cont.setSelected(continueCreate);

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "标题 *", title);
        addRow(grid, row++, "描述", desc);
        addRow(grid, row++, "任务组", folderPicker(svc, folderBox));
        addRow(grid, row++, "所属项目", dictPicker(svc, projectBox, TaskService.DICT_PROJECT, "项目"));
        addRow(grid, row++, "任务类别", dictPicker(svc, category, TaskService.DICT_CATEGORY, "类别"));
        addRow(grid, row++, "优先级", priority);
        addRow(grid, row++, "状态", statusInit);
        addRow(grid, row++, "发布人", requester);
        addRow(grid, row++, "安排时间", scheduled);
        addRow(grid, row++, "地点", place);
        addRow(grid, row++, "计划开始", start);
        addRow(grid, row++, "计划完成", due);
        addRow(grid, row++, "标签", branch);
        AttachBox attach = new AttachBox(svc, TaskService.OWNER_TASK, 0, true);
        addRow(grid, row++, "附件", attach.root);
        addRow(grid, row++, "", cont);

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(560);

        Node okButton = dialog.getDialogPane().lookupButton(ok);
        okButton.setDisable(true);
        title.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        // 仅自动化截图用：弹窗拍照后直接退出
        dialog.setOnShown(e -> Screenshot.captureWindow(dialog.getDialogPane().getScene().getWindow(), "taskflow.screenshot.newTask"));
        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return Optional.empty();
        }

        Model.Folder chosen = folderBox.getValue();
        Model.DictItem proj = projectBox.getValue();
        Model.DictItem cat = category.getValue();
        // 记住这一单的选择，下一条直接带出来
        continueCreate = cont.isSelected();
        lastFolderId = chosen == null ? null : chosen.id();
        lastProjectId = proj == null ? null : proj.id();
        lastCategoryId = cat == null ? null : cat.id();
        lastPriority = priority.getValue();
        lastRequester = requester.value();
        if (due.getValue() != null) {
            long days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), due.getValue());
            lastDueDays = days >= 0 && days <= 365 ? (int) days : 7;
        }
        try {
            long id = svc.createTask(new TaskDao.NewTask(
                    chosen == null ? null : chosen.id(),
                    proj == null ? null : proj.id(),
                    title.getText().trim(),
                    desc.getText(),
                    priority.getValue(),
                    requester.value(),
                    "我",
                    scheduled.getValue() == null ? "" : scheduled.getValue().toString(),
                    place.getText(),
                    due.getValue() == null ? "" : due.getValue().toString(),
                    branch.getValue() == null ? "" : branch.getValue(),
                    cat == null ? "" : cat.code(),
                    statusInit.getValue() == null || statusInit.getValue().isBlank()
                            ? "TODO" : statusInit.getValue()));
            try {
                attach.apply(id);
            } catch (DomainException e) {
                error("任务已建好，但附件没传上去：" + e.getMessage());
            }
            // 计划开始日单独落库：完成日已经写进 createTask，这里只补这一段
            if (start.getValue() != null) {
                try {
                    svc.setPlanStart(id, start.getValue().toString());
                } catch (DomainException e) {
                    error("任务已建好，但计划开始日没落上：" + e.getMessage());
                }
            }
            return Optional.of(id);
        } catch (DomainException e) {
            error(e.getMessage());
            return Optional.empty();
        }
    }

    /** 任务组（及其下的任务）被创建后通知主窗口刷新列表，由 MainWindow 注入。 */
    public static Runnable afterFolderCreated;

    /** 新建任务组：名称、所属项目、状态、安排时间、地点、发布人；可勾选顺带批量建任务。返回新 id。 */
    public static Optional<Long> newFolder(TaskService svc) {
        return newFolder(svc, true);
    }

    /**
     * 新建任务组。
     *
     * @param allowBatchTasks 是否显示「同时新建任务」；从「新增任务 / 批量新增任务」弹窗里点 + 进来时为 false，
     *                        因为外面那层本来就在建任务，这里再挂一批会重复
     */
    public static Optional<Long> newFolder(TaskService svc, boolean allowBatchTasks) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("新建任务组");
        dialog.setHeaderText(allowBatchTasks
                ? "一次安排下来的一组任务放在同一个任务组里，下面新建的任务会自动继承这里的时间和地点"
                : "新建的任务组会建好并自动选中，这里的时间和地点会带到外面正在填的任务上");
        ButtonType ok = new ButtonType("创建", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField name = new TextField();
        name.setPromptText("例如：市局数据中心迁移 · 12月批次");
        DatePicker scheduled = new DatePicker(LocalDate.now());
        TextField place = new TextField();
        place.setPromptText("例如：市局三楼会议室");
        PersonField requester = new PersonField(svc, "", "谁安排的");
        PersonField owner = new PersonField(svc, "", "谁负责推进这批任务（可空）");
        ComboBox<Model.DictItem> projectBox = projectBox(svc);
        ComboBox<Model.DictItem> stageBox = stageBox(svc, "NEW");

        // 批量加任务：勾选后出现标题行，保存时和任务组一起提交
        javafx.scene.control.CheckBox withTasks =
                new javafx.scene.control.CheckBox("同时新建任务（可加多条，一起保存）");
        javafx.scene.layout.VBox taskRows = new javafx.scene.layout.VBox(6);
        taskRows.setVisible(false);
        taskRows.setManaged(false);
        javafx.scene.control.Button addTask = new javafx.scene.control.Button("+ 再加一条");
        addTask.getStyleClass().add("btn-ghost");
        addTask.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        addTask.setVisible(false);
        addTask.setManaged(false);
        withTasks.selectedProperty().addListener((o, a, b) -> {
            taskRows.setVisible(b);
            taskRows.setManaged(b);
            addTask.setVisible(b);
            addTask.setManaged(b);
            if (b && taskRows.getChildren().isEmpty()) {
                appendTaskRow(taskRows);
            }
        });
        addTask.setOnAction(e -> appendTaskRow(taskRows));
        if (allowBatchTasks && Boolean.getBoolean("taskflow.preview.withTasks")) {
            withTasks.setSelected(true);
            appendTaskRow(taskRows);
        }

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "名称 *", name);
        addRow(grid, row++, "所属项目", projectPicker(svc, projectBox));
        addRow(grid, row++, "状态", stageBox);
        addRow(grid, row++, "安排时间", scheduled);
        addRow(grid, row++, "地点", place);
        addRow(grid, row++, "负责人", owner);
        addRow(grid, row++, "发布人", requester);
        AttachBox attach = new AttachBox(svc, TaskService.OWNER_FOLDER, 0, true);
        addRow(grid, row++, "附件", attach.root);
        if (allowBatchTasks) {
            addRow(grid, row++, "", withTasks);
            addRow(grid, row++, "", taskRows);
            addRow(grid, row++, "", addTask);
        }

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(560);
        // 高度交给内容自适应（滚动区自己封顶 600），不再写死 660，否则行少时底部一片空白
        dialog.setResizable(true);

        Node okButton = dialog.getDialogPane().lookupButton(ok);
        okButton.setDisable(true);
        name.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        // 自动化预览：截图新建任务组弹窗自身
        String shot = System.getProperty("taskflow.screenshot.newfolder");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return Optional.empty();
        }

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return Optional.empty();
        }
        Model.DictItem proj = projectBox.getValue();
        Model.DictItem stage = stageBox.getValue();
        String scheduledAt = scheduled.getValue() == null ? "" : scheduled.getValue().toString();
        try {
            long id = svc.createFolder(name.getText().trim(), nz(owner.value()), scheduledAt,
                    nz(place.getText()), nz(requester.value()),
                    proj == null ? null : proj.id(),
                    stage == null ? "NEW" : stage.code());

            try {
                attach.apply(id);
            } catch (DomainException ex) {
                error("任务组已建好，但附件没传上去：" + ex.getMessage());
            }

            List<String> titles = new java.util.ArrayList<>();
            if (withTasks.isSelected()) {
                for (Node n : taskRows.getChildren()) {
                    if (n instanceof javafx.scene.layout.HBox h && !h.getChildren().isEmpty()
                            && h.getChildren().get(0) instanceof TextField tf) {
                        String t = tf.getText() == null ? "" : tf.getText().trim();
                        if (!t.isEmpty()) {
                            titles.add(t);
                        }
                    }
                }
            }
            if (!titles.isEmpty()) {
                List<Long> made = new java.util.ArrayList<>();
                try {
                    for (String t : titles) {
                        made.add(svc.createTask(new TaskDao.NewTask(
                                id,
                                proj == null ? null : proj.id(),
                                t, "", "P2",
                                nz(requester.value()), "我",
                                scheduledAt, nz(place.getText()),
                                LocalDate.now().plusDays(7).toString(), "", "")));
                    }
                } catch (DomainException ex) {
                    // 有一条失败就整批撤回，不留下“组建好了、任务只进去一半”的状态
                    for (long tid : made) {
                        try {
                            svc.deleteTask(tid);
                        } catch (Exception ignored) {
                            // 回滚尽力而为
                        }
                    }
                    try {
                        svc.deleteFolder(id);
                    } catch (Exception ignored) {
                        // 回滚尽力而为
                    }
                    throw ex;
                }
            }
            if (afterFolderCreated != null) {
                afterFolderCreated.run();
            }
            return Optional.of(id);
        } catch (DomainException e) {
            error(e.getMessage());
            return Optional.empty();
        }
    }

    /** 任务组下拉：第一项“（不指定任务组）”，默认选中预设值。 */
    public static ComboBox<Model.Folder> folderBox(TaskService svc, Model.Folder preset) {
        ComboBox<Model.Folder> box = new ComboBox<>();
        box.getItems().add(null);
        box.getItems().addAll(svc.folders());
        box.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Model.Folder f) {
                return f == null ? "（不指定任务组）" : f.name();
            }

            @Override
            public Model.Folder fromString(String s) {
                return null;
            }
        });
        box.setValue(preset);
        box.setPrefWidth(300);
        return box;
    }

    /**
     * 批量新增任务：最上方先选任务组，下面逐条填标题，一次提交。
     * 时间 / 地点 / 发布人 / 所属项目都继承任务组，不用一条条填。返回创建条数。
     */
    public static int batchNewTasks(TaskService svc, Model.Folder preset) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("批量新增任务");
        dialog.setHeaderText("先选任务组，再逐条填标题；时间、地点、发布人、所属项目自动继承任务组");
        ButtonType ok = new ButtonType("创建", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        ComboBox<Model.Folder> folderBox = folderBox(svc, preset);
        ComboBox<String> statusBox = statusBox(svc, "TODO");

        javafx.scene.layout.VBox rows = new javafx.scene.layout.VBox(6);
        appendTaskRow(rows);
        appendTaskRow(rows);
        appendTaskRow(rows);

        javafx.scene.control.Button add = new javafx.scene.control.Button("+ 再加一条");
        add.getStyleClass().add("btn-ghost");
        add.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        add.setOnAction(e -> appendTaskRow(rows));

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "任务组", folderPicker(svc, folderBox));
        addRow(grid, row++, "初始状态", statusBox);
        addRow(grid, row++, "任务", rows);
        addRow(grid, row++, "", add);

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(580);

        // 仅自动化截图用：弹窗拍照后直接退出
        dialog.setOnShown(e -> Screenshot.captureWindow(dialog.getDialogPane().getScene().getWindow(), "taskflow.screenshot.taskBatch"));
        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return 0;
        }

        List<String> titles = new java.util.ArrayList<>();
        for (Node n : rows.getChildren()) {
            if (n instanceof javafx.scene.layout.HBox h && !h.getChildren().isEmpty()
                    && h.getChildren().get(0) instanceof TextField tf) {
                String t = tf.getText() == null ? "" : tf.getText().trim();
                if (!t.isEmpty()) {
                    titles.add(t);
                }
            }
        }
        if (titles.isEmpty()) {
            info("至少填一条任务标题");
            return 0;
        }

        Model.Folder f = folderBox.getValue();
        String st = statusBox.getValue() == null || statusBox.getValue().isBlank()
                ? "TODO" : statusBox.getValue();
        List<Long> made = new java.util.ArrayList<>();
        try {
            for (String t : titles) {
                made.add(svc.createTask(new TaskDao.NewTask(
                        f == null ? null : f.id(),
                        null,
                        t, "", "P2",
                        "", "我",
                        "", "",
                        LocalDate.now().plusDays(7).toString(), "", "", st)));
            }
            return made.size();
        } catch (DomainException e) {
            for (long id : made) {
                try {
                    svc.deleteTask(id);
                } catch (Exception ignored) {
                    // 回滚尽力而为
                }
            }
            error(e.getMessage());
            return 0;
        }
    }

    /** 任务状态下拉：码值来自 设置 ▸ 任务状态 字典，下拉里显示名称，写库存 code。 */
    public static ComboBox<String> statusBox(TaskService svc, String current) {
        ComboBox<String> box = new ComboBox<>();
        for (Model.DictItem it : svc.dict(TaskService.DICT_TASK_STATUS)) {
            box.getItems().add(it.code());
        }
        // 当前值已被停用时也保留，避免保存时把状态清掉
        if (current != null && !current.isBlank() && !box.getItems().contains(current)) {
            for (Model.DictItem it : svc.dictAll(TaskService.DICT_TASK_STATUS)) {
                if (it.code().equals(current)) {
                    box.getItems().add(current);
                    break;
                }
            }
        }
        box.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(String code) {
                return code == null ? "" : svc.statusName(code);
            }

            @Override
            public String fromString(String s) {
                return s == null ? "" : s.trim();
            }
        });
        box.setValue(current == null || current.isBlank() ? "TODO" : current);
        box.setPrefWidth(240);
        return box;
    }

    /** 批量标记状态的结果：目标状态 + 用户填的原因。 */
    public record StatusPick(String code, String remark) {
    }

    /** 批量标记状态：选状态（必选）+ 可选备注。取消返回 null。 */
    public static StatusPick chooseStatus(TaskService svc, String title, int count) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle(title);
        dialog.setHeaderText("将 " + count + " 条任务标记为：");
        ButtonType ok = new ButtonType("确定", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        ComboBox<String> status = statusBox(svc, "TODO");
        status.setPrefWidth(300);
        TextField remark = new TextField();
        remark.setPromptText("原因 / 说明（可留空）");

        GridPane grid = grid();
        addRow(grid, 0, "状态", status);
        addRow(grid, 1, "备注", remark);
        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(420);

        // 自动化：-Dtaskflow.preview.bulkRemark=<png 前缀> 时填一句备注并自动确定，
        // 专门验证「备注有没有跟着状态一起送到流转记录里」（之前这里被整个丢掉）
        final String autoBase = System.getProperty("taskflow.preview.bulkRemark");
        if (autoBase != null && !autoBase.isBlank()) {
            remark.setText("自动验证：批量标记的备注");
            dialog.setOnShown(e -> {
                java.util.Timer t = new java.util.Timer(true);
                t.schedule(new java.util.TimerTask() {
                    @Override
                    public void run() {
                        javafx.application.Platform.runLater(() -> {
                            Screenshot.saveScene(dialog.getDialogPane().getScene(),
                                    autoBase + "-dialog.png");
                            System.out.println("[BulkRemark] dialog status=" + status.getValue()
                                    + " remark=" + remark.getText());
                            dialog.setResult(ok);
                            dialog.close();
                        });
                    }
                }, 700);
            });
        }

        Optional<ButtonType> r = dialog.showAndWait();
        if (r.isEmpty() || r.get() != ok || status.getValue() == null) {
            return null;
        }
        // 备注原来被丢掉了：用户填了原因，流转记录里却是空的，等于白填
        String note = remark.getText() == null ? "" : remark.getText().trim();
        return new StatusPick(status.getValue(), note);
    }

    /** 批量改字段：一行文本输入，返回去空格后的值；取消返回 null。 */
    public static String askText(String title, String header, String prompt, String initial) {
        return askTextSuggestions(title, header, prompt, initial, null);
    }

    /** 带历史候选补全的文本输入（如批量改负责人）。suggestions 为 null 时等同普通输入框。 */
    public static String askTextSuggestions(String title, String header, String prompt, String initial,
                                            java.util.function.Supplier<List<String>> suggestions) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle(title);
        dialog.setHeaderText(header);
        ButtonType ok = new ButtonType("确定", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField field = new TextField(initial == null ? "" : initial);
        field.setPromptText(prompt);
        field.setPrefWidth(320);
        if (suggestions != null) {
            AutoComplete.attach(field, suggestions);
        }
        GridPane grid = grid();
        addRow(grid, 0, "", field);
        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(400);
        javafx.application.Platform.runLater(field::requestFocus);

        Optional<ButtonType> r = dialog.showAndWait();
        if (r.isEmpty() || r.get() != ok) {
            return null;
        }
        return field.getText() == null ? "" : field.getText().trim();
    }

    /**
     * 人员输入框：下拉选（名单）+ 旁边「+」直接新增并选中。
     * 仍可手工输入：历史里已停用的人、临时协作的人不会被名单卡住录入。
     */
    public static final class PersonField extends javafx.scene.layout.HBox {
        private final TaskService svc;
        private final javafx.scene.control.ComboBox<String> box = new javafx.scene.control.ComboBox<>();

        public PersonField(TaskService svc, String current, String prompt) {
            this.svc = svc;
            setSpacing(4);
            setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            box.setEditable(true);
            box.setPromptText(prompt);
            box.setMaxWidth(Double.MAX_VALUE);
            reload();
            setValue(current);
            javafx.scene.control.Button add = plusButton("临时加一个人，加完自动选中");
            add.setOnAction(e -> {
                String name = askText("新增人员", "只有姓名必填，部门/岗位/性别可以以后再补",
                        "姓名", box.getEditor().getText());
                if (name == null || name.isBlank()) {
                    return;
                }
                try {
                    svc.addPerson(name.trim(), "", "");
                    reload();
                    setValue(name.trim());
                } catch (DomainException ex) {
                    error(ex.getMessage());
                }
            });
            getChildren().addAll(box, add);
            javafx.scene.layout.HBox.setHgrow(box, javafx.scene.layout.Priority.ALWAYS);
        }

        private void reload() {
            String keep = box.getEditor() == null ? null : box.getEditor().getText();
            box.getItems().setAll(svc.personNames());
            if (keep != null && !keep.isBlank()) {
                box.getEditor().setText(keep);
            }
        }

        /** 当前值：以输入框里的文本为准（可编辑下拉的 getValue 可能是旧值）。 */
        public String value() {
            String t = box.getEditor() == null ? null : box.getEditor().getText();
            if (t == null || t.isBlank()) {
                return "";
            }
            return t.trim();
        }

        public void setValue(String v) {
            if (v == null || v.isBlank()) {
                box.setValue(null);
                if (box.getEditor() != null) {
                    box.getEditor().setText("");
                }
                return;
            }
            box.setValue(v);
            if (box.getEditor() != null) {
                box.getEditor().setText(v);
            }
        }
    }

    /** 从名单里选一个人员；留空表示清空。取消返回 null。 */
    public static String choosePerson(TaskService svc, String title, String header, String current) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle(title);
        dialog.setHeaderText(header);
        ButtonType ok = new ButtonType("确定", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        PersonField pf = new PersonField(svc, current, "从名单里选，也可以直接输入");
        GridPane grid = grid();
        addRow(grid, 0, "人员", pf);
        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(420);
        Optional<ButtonType> r = dialog.showAndWait();
        if (r.isEmpty() || r.get() != ok) {
            return null;
        }
        return pf.value();
    }

    public static String chooseCategory(TaskService svc, int count) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("批量改类别");
        dialog.setHeaderText("将 " + count + " 条任务的类别改为：");
        ButtonType ok = new ButtonType("确定", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        ComboBox<Model.DictItem> box = categoryBox(svc, "");
        GridPane grid = grid();
        addRow(grid, 0, "类别", box);
        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(400);

        Optional<ButtonType> r = dialog.showAndWait();
        if (r.isEmpty() || r.get() != ok || box.getValue() == null) {
            return null;
        }
        return box.getValue().code();
    }

    /** 统计：按状态 / 负责人 / 项目 分组计数，跟着当前筛选条件走。 */
    public static void stats(TaskService svc, com.taskflow.db.TaskDao.Filter f) {
        // 统计不受“隐藏已完成”和“某个具体状态”影响，否则数字永远对不上全貌
        com.taskflow.db.TaskDao.Filter base = new com.taskflow.db.TaskDao.Filter(
                f.keyword(), f.requester(), f.dateFrom(), f.dateTo(), "",
                f.folderId(), true, f.orderBy(), f.asc(), f.category(),
                f.branch(), f.onlyOverdue(), f.withNotes(), f.owner());

        java.util.Map<String, Integer> byStatus = svc.groupCount(base, "status");
        java.util.Map<String, Integer> byOwner = svc.groupCount(base, "owner");
        java.util.Map<String, Integer> byProject = svc.groupCount(base, "project");
        java.util.Map<String, Integer> byPriority = svc.groupCount(base, "priority");
        java.util.Map<String, Integer> byCategory = svc.groupCount(base, "category");
        java.util.Map<String, Integer> byFolder = svc.groupCount(base, "folder");
        int total = 0;
        for (int v : byStatus.values()) {
            total += v;
        }
        int done = byStatus.getOrDefault("DONE", 0);
        // 逾期沿用当前筛选（原来用的是全库口径，和“当前筛选下共 N 条”放在一句里，数字对不上）
        com.taskflow.db.TaskDao.Filter overdueFilter = new com.taskflow.db.TaskDao.Filter(
                base.keyword(), base.requester(), base.dateFrom(), base.dateTo(), "",
                base.folderId(), true, base.orderBy(), base.asc(), base.category(),
                base.branch(), true, base.withNotes(), base.owner());
        int overdue = svc.tasks(overdueFilter).size();
        // 未排期 / 本周到期：台账最常见的两个“漏洞”，放在标题里直接给出数字
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate weekEnd = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(
                java.time.DayOfWeek.SUNDAY));
        int noPlan = 0;
        int thisWeek = 0;
        for (Model.Task t : svc.tasks(base)) {
            if ("DONE".equals(t.status()) || "CANCELED".equals(t.status())) {
                continue;
            }
            String d = t.planEnd() == null ? "" : t.planEnd().trim();
            if (d.length() < 10) {
                noPlan++;
                continue;
            }
            try {
                java.time.LocalDate pd = java.time.LocalDate.parse(d.substring(0, 10));
                if (!pd.isBefore(today) && !pd.isAfter(weekEnd)) {
                    thisWeek++;
                }
            } catch (RuntimeException ignore) {
                // 日期格式不对就当没排期算，别让统计数字崩掉
                noPlan++;
            }
        }

        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("任务统计");
        dialog.setHeaderText(null);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        Label head = new Label("当前筛选下共 " + total + " 条（含已完成 " + done + " 条，完成率 "
                + (total == 0 ? "0" : String.valueOf(Math.round(done * 100.0 / total))) + "%），"
                + (overdue > 0 ? "其中逾期 " + overdue + " 条" : "暂无逾期")
                + (noPlan > 0 ? " · 未排期 " + noPlan + " 条" : "")
                + (thisWeek > 0 ? " · 本周到期 " + thisWeek + " 条" : ""));
        head.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: "
                + (overdue > 0 ? "#d92d20" : "#111827") + ";");

        javafx.scene.layout.FlowPane cols = new javafx.scene.layout.FlowPane(16, 12);
        cols.getChildren().addAll(
                statColumn("按状态", byStatus, svc::statusName),
                statColumn("按优先级", byPriority, k -> svc.dictName(TaskService.DICT_PRIORITY, k, k)),
                statColumn("按负责人", byOwner, k -> k),
                statColumn("按任务组", byFolder, k -> k),
                statColumn("按项目", byProject, k -> k),
                statColumn("按类别", byCategory, k -> svc.categoryName(k)));
        javafx.scene.layout.VBox root = new javafx.scene.layout.VBox(12, head,
                trendStrip(svc, svc.tasks(base)), cols);
        root.setPadding(new javafx.geometry.Insets(6, 4, 4, 4));
        dialog.getDialogPane().setContent(scrollWrap(root));
        dialog.getDialogPane().setPrefWidth(780);
        // 自动化预览：截图统计弹窗自身然后退出
        String shot = System.getProperty("taskflow.screenshot.stats");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    /**
     * 近 8 周趋势：每周「新增 N 条 / 完成 M 条」两根细柱。
     *
     * <p>六宫格只告诉你“现在压着什么”，看不出“最近是越来越忙还是越来越闲”。
     * 台账用上一个月以后，真正想知道的是这条曲线往上还是往下。
     */
    private static javafx.scene.layout.VBox trendStrip(
            com.taskflow.service.TaskService svc, java.util.List<Model.Task> tasks) {
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate thisMon = today.with(
                java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        java.time.LocalDate firstMon = thisMon.minusWeeks(7);
        int weeks = 8;
        int[] added = new int[weeks];
        int[] done = new int[weeks];

        for (Model.Task t : tasks) {
            java.time.LocalDate c = parseDate(t.createdAt());
            if (c != null) {
                long idx = java.time.temporal.ChronoUnit.WEEKS.between(firstMon, c);
                if (idx >= 0 && idx < weeks) {
                    added[(int) idx]++;
                }
            }
            if (com.taskflow.core.Statuses.DONE.equals(t.status())) {
                java.time.LocalDate d = parseDate(doneAt(svc, t.id()));
                if (d != null) {
                    long idx = java.time.temporal.ChronoUnit.WEEKS.between(firstMon, d);
                    if (idx >= 0 && idx < weeks) {
                        done[(int) idx]++;
                    }
                }
            }
        }

        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(8);
        box.setPadding(new javafx.geometry.Insets(10, 12, 12, 12));
        box.setStyle("-fx-background-color: #f8fafd; -fx-background-radius: 8; -fx-border-color: #e8ecf3;"
                + " -fx-border-radius: 8; -fx-border-width: 1;");
        javafx.scene.layout.HBox titleRow = new javafx.scene.layout.HBox(12);
        Label title = new Label("近 8 周节奏");
        title.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.ink("#111827") + ";");
        Label legend = new Label("■ 新增   ■ 完成");
        legend.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#5b6472") + ";");
        Region spacer = new Region();
        javafx.scene.layout.HBox.setHgrow(spacer, javafx.scene.layout.Priority.ALWAYS);
        titleRow.getChildren().addAll(title, spacer, legend);

        javafx.scene.layout.HBox bars = new javafx.scene.layout.HBox(14);
        bars.setAlignment(javafx.geometry.Pos.BOTTOM_LEFT);
        int max = 1;
        for (int i = 0; i < weeks; i++) {
            max = Math.max(max, Math.max(added[i], done[i]));
        }
        for (int i = 0; i < weeks; i++) {
            javafx.scene.layout.VBox col = new javafx.scene.layout.VBox(3);
            col.setAlignment(javafx.geometry.Pos.BOTTOM_CENTER);
            col.setPrefWidth(56);
            javafx.scene.layout.HBox pair = new javafx.scene.layout.HBox(3);
            pair.setAlignment(javafx.geometry.Pos.BOTTOM_CENTER);
            pair.getChildren().addAll(trendBar(added[i], max, "#2f6fed"), trendBar(done[i], max, "#0e9f6e"));
            Label sum = new Label(added[i] + " / " + done[i]);
            sum.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#5b6472") + ";");
            Label wk = new Label(i == weeks - 1 ? "本周"
                    : firstMon.plusWeeks(i).format(java.time.format.DateTimeFormatter.ofPattern("MM/dd")));
            wk.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#8b95a5") + ";");
            col.getChildren().addAll(sum, pair, wk);
            bars.getChildren().add(col);
        }
        javafx.scene.layout.HBox legendLine = new javafx.scene.layout.HBox(14);
        Label hint = new Label("柱高按这 8 周的最大值等比；数字是「新增 / 完成」。");
        hint.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#8b95a5") + ";");
        legendLine.getChildren().add(hint);
        box.getChildren().addAll(titleRow, bars, legendLine);
        return box;
    }

    private static javafx.scene.layout.VBox trendBar(int v, int max, String color) {
        javafx.scene.layout.VBox wrap = new javafx.scene.layout.VBox();
        wrap.setAlignment(javafx.geometry.Pos.BOTTOM_CENTER);
        Region bar = new Region();
        bar.setPrefWidth(13);
        bar.setMinWidth(13);
        bar.setPrefHeight(v == 0 ? 2 : Math.max(4, 62.0 * v / max));
        bar.setStyle("-fx-background-color: " + color + "; -fx-background-radius: 3;");
        wrap.getChildren().add(bar);
        return wrap;
    }

    /**
     * 通知历史：弹过的提醒留一份，关掉弹窗也还能回看。
     *
     * <p>提醒弹窗是一闪而过的：正在开会、正在改代码，随手关掉就没了。
     * 这里保留“什么时候提醒过什么”，双击还能跳回任务。
     */
    public static void notifyHistory(com.taskflow.service.TaskService svc,
            java.util.function.Consumer<Model.Task> onOpenTask) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("通知历史");
        dialog.setHeaderText(null);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        javafx.scene.control.TableView<com.taskflow.db.TaskDao.NotifyRow> tv =
                new javafx.scene.control.TableView<>();
        tv.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        tv.setPrefSize(760, 380);
        tv.setPlaceholder(new Label("还没有提醒记录：到期提醒或单条提醒弹出后会记在这里"));

        javafx.scene.control.TableColumn<com.taskflow.db.TaskDao.NotifyRow, String> when =
                new javafx.scene.control.TableColumn<>("时间");
        when.setPrefWidth(150);
        when.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().firedAt()));
        javafx.scene.control.TableColumn<com.taskflow.db.TaskDao.NotifyRow, String> kind =
                new javafx.scene.control.TableColumn<>("类型");
        kind.setPrefWidth(90);
        kind.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                "TASK".equals(d.getValue().kind()) ? "单条提醒" : "到期提醒"));
        javafx.scene.control.TableColumn<com.taskflow.db.TaskDao.NotifyRow, String> what =
                new javafx.scene.control.TableColumn<>("内容");
        what.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().message()));
        javafx.scene.control.TableColumn<com.taskflow.db.TaskDao.NotifyRow, String> taskTitle =
                new javafx.scene.control.TableColumn<>("任务");
        taskTitle.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                d.getValue().title()));
        tv.getColumns().addAll(when, kind, what, taskTitle);
        tv.getItems().setAll(svc.recentNotifications(200));

        tv.setRowFactory(v -> {
            javafx.scene.control.TableRow<com.taskflow.db.TaskDao.NotifyRow> row =
                    new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                com.taskflow.db.TaskDao.NotifyRow r = row.getItem();
                if (e.getClickCount() == 2 && r != null && r.taskId() > 0) {
                    Model.Task t = svc.task(r.taskId());
                    if (t != null) {
                        dialog.close();
                        onOpenTask.accept(t);
                    }
                }
            });
            return row;
        });

        Label hint = new Label("只记录弹过的提醒，不含系统通知；双击有任务的行可跳到任务详情。");
        hint.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#8b95a5") + ";");
        javafx.scene.layout.VBox root = new javafx.scene.layout.VBox(8, tv, hint);
        root.setPadding(new javafx.geometry.Insets(4));
        dialog.getDialogPane().setContent(root);

        String shot = System.getProperty("taskflow.screenshot.notify");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    /**
     * 附件中心：全部附件一处看齐，顺便看看磁盘上有没有没人认领的孤儿文件。
     *
     * <p>以前附件只能钻进每一条任务/任务组去看，想找“上次那张架构图挂哪了”只能翻。
     * 孤儿文件是真正会悄悄占空间的东西：记录被物理删掉、文件却留着。
     */
    public static void attachmentCenter(com.taskflow.service.TaskService svc,
            java.util.function.Consumer<Model.Task> onOpenTask) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("附件中心");
        dialog.setHeaderText(null);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        // 先算一遍「记录在、文件没了」的，列表里好逐行标出来，不用点开才知道
        java.util.List<Model.Attachment> missing = svc.missingAttachments();
        java.util.Set<Long> missingIds = new java.util.HashSet<>();
        for (Model.Attachment a : missing) {
            missingIds.add(a.id());
        }

        javafx.scene.control.TableView<Model.Attachment> tv = new javafx.scene.control.TableView<>();
        tv.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        tv.setPrefSize(860, 380);

        javafx.scene.control.TableColumn<Model.Attachment, String> name =
                new javafx.scene.control.TableColumn<>("文件名");
        name.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().fileName()));
        // 文件已经不在的行直接标红加字，不然表格看着一切正常，只有总计里那句提示在喊
        name.setCellFactory(col -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null) {
                    setText(null);
                    setStyle("");
                    return;
                }
                javafx.scene.control.TableRow<Model.Attachment> row = getTableRow();
                Model.Attachment a = row == null ? null : row.getItem();
                if (a != null && missingIds.contains(a.id())) {
                    setText(v + "（文件缺失）");
                    setStyle("-fx-text-fill: " + Theme.ink("#b42318") + ";");
                } else {
                    setText(v);
                    setStyle("");
                }
            }
        });
        javafx.scene.control.TableColumn<Model.Attachment, String> host =
                new javafx.scene.control.TableColumn<>("挂在");
        host.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(hostLabel(svc, d.getValue())));
        javafx.scene.control.TableColumn<Model.Attachment, String> size =
                new javafx.scene.control.TableColumn<>("大小");
        size.setPrefWidth(90);
        size.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(humanSize(d.getValue().size())));
        javafx.scene.control.TableColumn<Model.Attachment, String> at =
                new javafx.scene.control.TableColumn<>("上传时间");
        at.setPrefWidth(140);
        at.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().createdAt()));
        tv.getColumns().addAll(at, name, host, size);
        tv.getItems().setAll(svc.allAttachments());

        tv.setRowFactory(v -> {
            javafx.scene.control.TableRow<Model.Attachment> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                Model.Attachment a = row.getItem();
                if (e.getClickCount() == 2 && a != null
                        && com.taskflow.service.TaskService.OWNER_TASK.equals(a.ownerKind())) {
                    Model.Task t = svc.task(a.ownerId());
                    if (t != null) {
                        dialog.close();
                        onOpenTask.accept(t);
                    }
                }
            });
            return row;
        });

        long total = 0;
        for (Model.Attachment a : tv.getItems()) {
            total += a.size();
        }
        Label sum = new Label("共 " + tv.getItems().size() + " 个附件，合计 " + humanSize(total)
                + "；双击任务附件可跳到任务详情。");
        sum.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#5b6472") + ";");

        java.util.List<java.nio.file.Path> stray = svc.strayAttachmentFiles();
        long straySize = 0;
        for (java.nio.file.Path p : stray) {
            try {
                straySize += java.nio.file.Files.size(p);
            } catch (java.io.IOException ignore) {
                // 拿不到大小按 0 算
            }
        }
        Label strayLabel = new Label(stray.isEmpty()
                ? "磁盘上没有孤儿文件，附件目录是干净的。"
                : "磁盘上有 " + stray.size() + " 个孤儿文件（数据库里没有登记），占 "
                        + humanSize(straySize) + "。");
        strayLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: "
                + Theme.ink(stray.isEmpty() ? "#067647" : "#B54708") + ";");

        Button openDir = new Button("打开附件目录");
        openDir.getStyleClass().add("btn-ghost");
        openDir.setOnAction(e -> {
            try {
                java.awt.Desktop.getDesktop().open(svc.attachmentsDir().toFile());
            } catch (Exception ex) {
                Dialogs.error("打不开目录：" + ex.getMessage());
            }
        });
        Button clean = new Button(stray.isEmpty() ? "清理孤儿文件" : "清理孤儿文件（" + stray.size() + " 个）");
        clean.getStyleClass().add("btn-ghost");
        clean.setDisable(stray.isEmpty());
        clean.setOnAction(e -> {
            if (!confirm("删除磁盘上这 " + stray.size() + " 个孤儿文件？\n"
                    + "它们不在数据库里登记，删掉不影响任何任务和任务组。")) {
                return;
            }
            int n = svc.deleteStrayAttachmentFiles();
            dialog.close();
            info("已删除 " + n + " 个孤儿文件。");
        });
        javafx.scene.layout.HBox bottom = new javafx.scene.layout.HBox(8, openDir, clean);

        // 反向检查：记录还在、文件没了。换机器只拷库、手工误删都会这样，不点开看不出来
        Label missingLabel = new Label(missing.isEmpty()
                ? "所有附件记录都能在磁盘上找到对应文件。"
                : "有 " + missing.size() + " 个附件记录找不到文件（可能被手工删掉、被隔离，"
                        + "或者换机器时只拷了数据库没拷 attachments 目录）。");
        missingLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: "
                + Theme.ink(missing.isEmpty() ? "#067647" : "#b42318") + ";");
        missingLabel.setWrapText(true);
        Button dropMissing = new Button("清理失效记录（" + missing.size() + "）");
        dropMissing.getStyleClass().add("btn-ghost");
        dropMissing.setDisable(missing.isEmpty());
        dropMissing.setOnAction(e -> {
            if (!confirm("删掉这 " + missing.size() + " 条附件记录？\n\n"
                    + "只删数据库里的登记行，不动磁盘文件；文件本来也找不到了。\n"
                    + "删掉之后任务详情里不会再显示这些附件。")) {
                return;
            }
            int n = svc.deleteMissingAttachmentRecords(missing);
            dialog.close();
            info("已清理 " + n + " 条失效的附件记录。");
        });
        javafx.scene.layout.HBox bottom2 = new javafx.scene.layout.HBox(8, dropMissing);
        javafx.scene.layout.VBox root =
                new javafx.scene.layout.VBox(10, tv, sum, strayLabel, missingLabel, bottom, bottom2);
        root.setPadding(new javafx.geometry.Insets(4));
        dialog.getDialogPane().setContent(root);

        String shot = System.getProperty("taskflow.screenshot.attachments");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    private static String hostLabel(com.taskflow.service.TaskService svc, Model.Attachment a) {
        if (com.taskflow.service.TaskService.OWNER_FOLDER.equals(a.ownerKind())) {
            try {
                for (Model.Folder f : svc.folders()) {
                    if (f.id() == a.ownerId()) {
                        return f.name();
                    }
                }
            } catch (RuntimeException ignore) {
                // 组被删了退回 id
            }
            return "任务组 #" + a.ownerId();
        }
        try {
            Model.Task t = svc.task(a.ownerId());
            if (t != null) {
                return t.title();
            }
        } catch (RuntimeException ignore) {
            // 任务没了就退化成 id
        }
        return "任务 #" + a.ownerId();
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        return String.format("%.1f MB", bytes / (1024.0 * 1024));
    }

    /**
     * 星标任务清单：把标了星的几条单独列出来（今天要盯的、不能忘的）。
     *
     * <p>不塞进主列表做筛选，是因为主列表分页 + 计数都在数据库那头，
     * 半路过滤会让“共 N 条”和实际显示对不上；单独一个清单反而更清爽。
     */
    public static void starredTasks(com.taskflow.service.TaskService svc,
            java.util.Set<Long> ids,
            java.util.function.Consumer<Model.Task> onOpen,
            Runnable onChanged,
            java.util.function.Consumer<Long> onUnstar) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("★ 星标任务");
        dialog.setHeaderText(null);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        javafx.scene.control.TableView<Model.Task> tv = new javafx.scene.control.TableView<>();
        tv.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        tv.setPrefHeight(360);
        tv.setPrefWidth(760);
        tv.setPlaceholder(new Label("还没有标星的任务：在任务上右键 →「☆ 标星关注」"));

        javafx.scene.control.TableColumn<Model.Task, String> title =
                new javafx.scene.control.TableColumn<>("任务名称");
        title.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().title()));
        javafx.scene.control.TableColumn<Model.Task, String> status =
                new javafx.scene.control.TableColumn<>("状态");
        status.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                svc.statusName(d.getValue().status())));
        javafx.scene.control.TableColumn<Model.Task, String> owner =
                new javafx.scene.control.TableColumn<>("负责人");
        owner.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().owner()));
        javafx.scene.control.TableColumn<Model.Task, String> plan =
                new javafx.scene.control.TableColumn<>("计划完成");
        plan.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().planEnd()));
        plan.setPrefWidth(110);
        tv.getColumns().addAll(title, status, owner, plan);

        java.util.function.Supplier<java.util.List<Model.Task>> load = () -> {
            java.util.List<Model.Task> out = new java.util.ArrayList<>();
            for (Long id : ids) {
                try {
                    Model.Task t = svc.task(id);
                    if (t != null) {
                        out.add(t);
                    }
                } catch (RuntimeException ignore) {
                    // 任务被删了就当它不在清单里
                }
            }
            return out;
        };
        tv.getItems().setAll(load.get());

        tv.setRowFactory(v -> {
            javafx.scene.control.TableRow<Model.Task> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && row.getItem() != null) {
                    dialog.close();
                    onOpen.accept(row.getItem());
                }
            });
            return row;
        });

        Label hint = new Label("双击进详情；「取消星标」只是从这份清单里移除，不动任务本身。");
        hint.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#8b95a5") + ";");
        Button unstar = new Button("取消星标");
        unstar.getStyleClass().add("btn-ghost");
        unstar.setOnAction(e -> {
            Model.Task t = tv.getSelectionModel().getSelectedItem();
            if (t == null) {
                return;
            }
            onUnstar.accept(t.id());
            tv.getItems().setAll(load.get());
            onChanged.run();
        });
        Button open = new Button("打开详情");
        open.getStyleClass().add("btn-primary");
        open.setOnAction(e -> {
            Model.Task t = tv.getSelectionModel().getSelectedItem();
            if (t != null) {
                dialog.close();
                onOpen.accept(t);
            }
        });
        javafx.scene.layout.HBox buttons = new javafx.scene.layout.HBox(8, open, unstar);
        javafx.scene.layout.VBox root = new javafx.scene.layout.VBox(10, tv, hint, buttons);
        root.setPadding(new javafx.geometry.Insets(4));
        dialog.getDialogPane().setContent(root);

        String shot = System.getProperty("taskflow.screenshot.starred");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    private static javafx.scene.layout.VBox statColumn(String title,
            java.util.Map<String, Integer> data, java.util.function.Function<String, String> labeler) {
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(7);
        box.setPrefWidth(238);
        box.setPadding(new javafx.geometry.Insets(10, 12, 12, 12));
        box.setStyle("-fx-background-color: #f8fafd; -fx-background-radius: 8; -fx-border-color: #e8ecf3;"
                + " -fx-border-radius: 8; -fx-border-width: 1;");
        Label t = new Label(title);
        t.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: " + Theme.ink("#111827") + ";");
        box.getChildren().add(t);
        int i = 0;
        int max = 1;
        for (int v : data.values()) {
            max = Math.max(max, v);
        }
        for (var e : data.entrySet()) {
            if (i++ >= 7) {
                Label more = new Label("… 其余 " + (data.size() - 7) + " 项（共 " + data.size() + "）");
                more.getStyleClass().add("muted");
                more.setStyle("-fx-font-size: 12px;");
                box.getChildren().add(more);
                break;
            }
            String key = e.getKey();
            String label = labeler == null ? key : labeler.apply(key);
            javafx.scene.layout.HBox line = new javafx.scene.layout.HBox(8);
            Label name = new Label(label);
            name.setPrefWidth(126);
            name.setMinWidth(126);
            name.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#374151") + ";");
            // 长的任务组/项目名会被省略，悬浮看全名
            if (label != null && label.length() > 7) {
                name.setTooltip(new javafx.scene.control.Tooltip(label));
            }
            // 一根按比例伸长的条，比纯数字更快看出谁重谁轻
            Region bar = new Region();
            bar.setPrefHeight(8);
            bar.setMinWidth(3);
            bar.setPrefWidth(3 + 46.0 * e.getValue() / max);
            bar.setStyle("-fx-background-color: #2f6fed; -fx-background-radius: 4;");
            Label n = new Label(String.valueOf(e.getValue()));
            n.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#5b6472") + "; -fx-font-weight: bold;");
            n.setMinWidth(26);
            javafx.scene.layout.HBox.setHgrow(bar, javafx.scene.layout.Priority.NEVER);
            line.getChildren().addAll(name, bar, n);
            line.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            box.getChildren().add(line);
        }
        if (data.isEmpty()) {
            Label none = new Label("（无数据）");
            none.getStyleClass().add("muted");
            box.getChildren().add(none);
        }
        return box;
    }

    /** 批量建任务时的一行：标题输入框 + 删除按钮。 */
    private static void appendTaskRow(javafx.scene.layout.VBox rows) {
        TextField t = new TextField();
        t.setPromptText("任务标题，例如：迁移订单库到新实例");
        // 用减号而不是 ✕：✕ 在按钮的字体下会渲染成空格子
        javafx.scene.control.Button del = new javafx.scene.control.Button("−");
        del.getStyleClass().add("btn-ghost");
        del.setMinWidth(30);
        del.setPrefWidth(30);
        del.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-padding: 0;");
        del.setTooltip(new javafx.scene.control.Tooltip("删除这一行"));
        javafx.scene.layout.HBox line = new javafx.scene.layout.HBox(6, t, del);
        line.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        javafx.scene.layout.HBox.setHgrow(t, Priority.ALWAYS);
        del.setOnAction(e -> rows.getChildren().remove(line));
        rows.getChildren().add(line);
    }

    /**
     * 把库里的日期字符串塞进 DatePicker。
     *
     * <p>库里可能是「2026-13-45」这种非法值（手工改库、导入错数据、旧版本写坏）。
     * 原来的做法是解析失败就当没填——用户打开编辑、一个字都不改、直接保存，
     * 这个日期就被悄悄清掉了，而且没有任何提示。
     *
     * <p>现在：解析不了就把原值写进输入框并标红，同时把原值返回给调用方；
     * 只要用户没动这个日期，保存时原样写回，不替用户做决定。
     *
     * @return 需要原样保留的非法原值；日期正常或为空时返回 null
     */
    private static String fillDatePicker(DatePicker dp, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        try {
            dp.setValue(LocalDate.parse(s.substring(0, Math.min(10, s.length()))));
            return null;
        } catch (Exception e) {
            dp.getEditor().setText(s);
            dp.setStyle("-fx-border-color: " + Theme.ink("#d92d20") + ";");
            javafx.scene.control.Tooltip.install(dp, new javafx.scene.control.Tooltip(
                    "库里的值是「" + s + "」，不是有效日期。\n不改它就原样保留；重新选一个日期才会覆盖。"));
            return s;
        }
    }

    /** 保存时决定写什么日期：选了新值用新值，没动过就保留原值，清空了才写空。 */
    private static String dateOut(DatePicker dp, String badOriginal) {
        if (dp.getValue() != null) {
            return dp.getValue().toString();
        }
        if (badOriginal != null && badOriginal.equals(dp.getEditor().getText().trim())) {
            return badOriginal;
        }
        return "";
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }

    /** 时间戳只留「MM-dd HH:mm」，体检类弹窗里看年月没意义。 */
    private static String shortDay(String ts) {
        String s = nz(ts);
        if (s.length() >= 16) {
            return s.substring(5, 16);
        }
        return s;
    }

    /** 编辑任务组。返回 true 表示已保存。 */
    public static boolean editFolder(TaskService svc, Model.Folder f) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("编辑任务组");
        dialog.setHeaderText(null);
        ButtonType ok = new ButtonType("保存", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField name = new TextField(f.name());
        DatePicker scheduled = new DatePicker();
        if (f.scheduledAt() != null && f.scheduledAt().length() >= 10) {
            try {
                scheduled.setValue(LocalDate.parse(f.scheduledAt().substring(0, 10)));
            } catch (Exception ignored) {
                // 日期异常就当没填
            }
        }
        TextField place = new TextField(f.place());
        place.setPromptText("例如：市局三楼会议室");
                PersonField requester = new PersonField(svc, f.requester(), "谁安排的");
                PersonField owner = new PersonField(svc, f.owner(), "谁负责推进这批任务（可空）");
        ComboBox<Model.DictItem> projectBox = projectBox(svc);
        projectBox.setValue(f.projectId() > 0 ? findInBox(svc, TaskService.DICT_PROJECT, projectBox, f.projectId()) : null);
        ComboBox<Model.DictItem> stageBox = stageBox(svc, f.stage());

        javafx.scene.control.CheckBox sync = new javafx.scene.control.CheckBox(
                "把新的时间/地点/发布人/项目覆盖到下面的所有任务");
        sync.setSelected(true);
        javafx.scene.control.CheckBox syncOwner = new javafx.scene.control.CheckBox(
                "同时把上面的负责人设成组内所有任务的负责人");
        syncOwner.setSelected(false);

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "名称 *", name);
        addRow(grid, row++, "所属项目", projectBox);
        addRow(grid, row++, "状态", stageBox);
        addRow(grid, row++, "安排时间", scheduled);
        addRow(grid, row++, "地点", place);
        addRow(grid, row++, "负责人", owner);
        addRow(grid, row++, "发布人", requester);
        AttachBox attach = new AttachBox(svc, TaskService.OWNER_FOLDER, f.id(), true);
        addRow(grid, row++, "附件", attach.root);
        addRow(grid, row++, "", sync);
        addRow(grid, row++, "", syncOwner);

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(560);
        dialog.setResizable(true);

        Node okButton = dialog.getDialogPane().lookupButton(ok);
        okButton.setDisable(name.getText() == null || name.getText().isBlank());
        name.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return false;
        }
        try {
            Model.DictItem proj = projectBox.getValue();
            Model.DictItem stage = stageBox.getValue();
            svc.updateFolder(f.id(), name.getText().trim(), nz(owner.value()),
                    scheduled.getValue() == null ? "" : scheduled.getValue().toString(),
                    place.getText(), requester.value(),
                    proj == null ? null : proj.id(),
                    stage == null ? f.stage() : stage.code(),
                    sync.isSelected(), syncOwner.isSelected());
            try {
                attach.apply(f.id());
            } catch (DomainException e) {
                error("任务组已保存，但附件有变化没落上：" + e.getMessage());
            }
            return true;
        } catch (DomainException e) {
            error(e.getMessage());
            return false;
        }
    }

    /** 编辑任务属性（状态不在这里改）。返回 true 表示已保存。 */
    public static boolean editTask(TaskService svc, Model.Task t) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("编辑任务");
        dialog.setHeaderText(null);
        ButtonType ok = new ButtonType("保存", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField title = new TextField(t.title());
        TextArea desc = new TextArea(t.description());
        desc.setPrefRowCount(3);
        ComboBox<String> priority = priorityBox(svc, t.priority());
                PersonField requester = new PersonField(svc, t.requester(), "谁安排的");
        DatePicker scheduled = new DatePicker();
        String scheduledBad = fillDatePicker(scheduled, t.scheduledAt());
        TextField place = new TextField(t.place());
        DatePicker due = new DatePicker();
        String dueBad = fillDatePicker(due, t.planEnd());
        ComboBox<String> branch = branchBox(svc, t.branchName());
        ComboBox<Model.DictItem> projectBox = projectBox(svc);
        projectBox.setValue(t.projectId() > 0 ? findInBox(svc, TaskService.DICT_PROJECT, projectBox, t.projectId()) : null);
        ComboBox<Model.DictItem> category = categoryBox(svc, t.category());

        // 计划开始：让时间线画成一段而不是一格；允许留空，所以给个「清空」按钮
        DatePicker start = new DatePicker();
        String startBad = fillDatePicker(start, t.planStart());
        Button startClear = new Button("清空");
        startClear.getStyleClass().add("btn-ghost");
        startClear.setOnAction(e -> start.setValue(null));
        javafx.scene.layout.HBox startLine = new javafx.scene.layout.HBox(6, start, startClear);
        javafx.scene.layout.HBox.setHgrow(start, Priority.ALWAYS);

        // 单条提醒：整体“提前 N 天”盯不住单条重点任务，这里能定到具体时刻
        TextField remindAt = new TextField(svc.remindAt(t.id()));
        remindAt.setPromptText("2026-12-24 09:00（留空则关闭）");
        Button remindHour = new Button("+2 小时");
        remindHour.getStyleClass().add("btn-ghost");
        Button remindTomorrow = new Button("明天 9:00");
        remindTomorrow.getStyleClass().add("btn-ghost");
        Button remindClear = new Button("清除");
        remindClear.getStyleClass().add("btn-ghost");
        remindHour.setOnAction(e -> remindAt.setText(
                java.time.LocalDateTime.now().plusHours(2).format(REMIND_FMT)));
        remindTomorrow.setOnAction(e -> remindAt.setText(
                java.time.LocalDate.now().plusDays(1).toString() + " 09:00"));
        remindClear.setOnAction(e -> remindAt.clear());
        javafx.scene.layout.HBox remindLine = new javafx.scene.layout.HBox(6,
                remindAt, remindHour, remindTomorrow, remindClear);
        javafx.scene.layout.HBox.setHgrow(remindAt, Priority.ALWAYS);

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "标题 *", title);
        addRow(grid, row++, "描述", desc);
        addRow(grid, row++, "任务组", new Label(t.folderName()));
        addRow(grid, row++, "所属项目", dictPicker(svc, projectBox, TaskService.DICT_PROJECT, "项目"));
        addRow(grid, row++, "任务类别", dictPicker(svc, category, TaskService.DICT_CATEGORY, "类别"));
        addRow(grid, row++, "优先级", priority);
        addRow(grid, row++, "发布人", requester);
        addRow(grid, row++, "安排时间", scheduled);
        addRow(grid, row++, "地点", place);
        addRow(grid, row++, "计划开始", startLine);
        addRow(grid, row++, "计划完成", due);
        addRow(grid, row++, "提醒", remindLine);
        addRow(grid, row++, "标签", branch);
        AttachBox attach = new AttachBox(svc, TaskService.OWNER_TASK, t.id(), true);
        addRow(grid, row++, "附件", attach.root);

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(560);

        Node okButton = dialog.getDialogPane().lookupButton(ok);
        okButton.setDisable(title.getText() == null || title.getText().isBlank());
        title.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        // 仅自动化预览用：直接出图，不进真实编辑流程
        String shot = System.getProperty("taskflow.screenshot.edit");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return false;
        }

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return false;
        }
        try {
            Model.DictItem proj = projectBox.getValue();
            Model.DictItem cat = category.getValue();
            svc.updateTask(t.id(), title.getText().trim(), desc.getText(), priority.getValue(),
                    requester.value(),
                    dateOut(scheduled, scheduledBad),
                    place.getText(),
                    dateOut(due, dueBad),
                    branch.getValue() == null ? "" : branch.getValue(),
                    proj == null ? null : proj.id(),
                    cat == null ? "" : cat.code());
            // 计划开始日可能被清空，失败不该把本已保存的字段回滚
            try {
                svc.setPlanStart(t.id(), dateOut(start, startBad));
            } catch (DomainException e) {
                error("任务已保存，但计划开始日没落上：" + e.getMessage());
            }
            // 提醒时间格式不对时不该把已经保存的字段回滚，单独提示
            try {
                svc.setRemind(t.id(), remindAt.getText(), "");
            } catch (DomainException e) {
                error("任务已保存，但提醒时间没设置成功：" + e.getMessage());
            }
            try {
                attach.apply(t.id());
            } catch (DomainException e) {
                error("任务已保存，但附件有变化没落上：" + e.getMessage());
            }
            return true;
        } catch (DomainException e) {
            error(e.getMessage());
            return false;
        }
    }

    // ---------------- 字典下拉框 ----------------

    /** 项目下拉 + “＋” 内联新增项目（写入 设置 ▸ 项目，并自动选中）。 */
    private static Node projectPicker(TaskService svc, ComboBox<Model.DictItem> box) {
        return dictPicker(svc, box, TaskService.DICT_PROJECT, "项目");
    }

    /** 字典下拉 + “＋” 直接新增：写进设置里的同一份列表，建完自动选中。 */
    private static Node dictPicker(TaskService svc, ComboBox<Model.DictItem> box,
            String kind, String label) {
        javafx.scene.control.Button plus = plusButton("新增" + label + "（保存到 设置 ▸ " + label + "）");
        plus.setOnAction(e -> {
            String created = newDictInline(svc, kind, label);
            if (created == null) {
                return;
            }
            box.getItems().clear();
            box.getItems().add(null);
            box.getItems().addAll(svc.dict(kind));
            for (Model.DictItem it : box.getItems()) {
                if (it != null && created.equals(it.name())) {
                    box.setValue(it);
                }
            }
        });
        return line(box, plus);
    }

    /** 任务组下拉 + “＋” 直接新建任务组：建完自动选中，时间/地点/发布人/项目会带进任务。 */
    private static Node folderPicker(TaskService svc, ComboBox<Model.Folder> box) {
        javafx.scene.control.Button plus = plusButton("新建任务组（建完自动选中并带出时间地点）");
        plus.setOnAction(e -> newFolder(svc, false).ifPresent(id -> {
            java.util.List<Model.Folder> all = svc.folders();
            Model.Folder hit = null;
            for (Model.Folder f : all) {
                if (f.id() == id) {
                    hit = f;
                }
            }
            box.getItems().clear();
            box.getItems().add(null);
            box.getItems().addAll(all);
            if (hit != null) {
                box.setValue(hit);
            }
        }));
        return line(box, plus);
    }

    /** “＋” 按钮：统一样式，点击新增。 */
    private static javafx.scene.control.Button plusButton(String tip) {
        javafx.scene.control.Button plus = new javafx.scene.control.Button("+");
        plus.getStyleClass().add("btn-ghost");
        plus.setMinWidth(32);
        plus.setPrefWidth(32);
        plus.setStyle("-fx-font-size: 15px; -fx-padding: 0;");
        javafx.scene.control.Tooltip.install(plus, new javafx.scene.control.Tooltip(tip));
        return plus;
    }

    /** 下拉框 + 右侧按钮排成一行，下拉吃掉剩余宽度。 */
    private static Node line(javafx.scene.layout.Region box, Node... extra) {
        if (box.getPrefWidth() <= 0) {
            box.setPrefWidth(260);
        }
        javafx.scene.layout.HBox bar = new javafx.scene.layout.HBox(6);
        bar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        bar.getChildren().add(box);
        bar.getChildren().addAll(extra);
        javafx.scene.layout.HBox.setHgrow(box, Priority.ALWAYS);
        return bar;
    }

    /** 弹一个小窗新增字典项，成功返回名称，取消/失败返回 null。 */
    private static String newDictInline(TaskService svc, String kind, String label) {
        Dialog<ButtonType> d = attach(new Dialog<>());
        d.setTitle("新增" + label);
        d.setHeaderText(null);
        ButtonType ok = new ButtonType("保存", ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField name = new TextField();
        name.setPromptText("例如：工作流引擎");

        GridPane g = grid();
        addRow(g, 0, "名称 *", name);
        d.getDialogPane().setContent(scrollWrap(g));
        d.getDialogPane().setPrefWidth(380);

        Node okButton = d.getDialogPane().lookupButton(ok);
        okButton.setDisable(true);
        name.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        Optional<ButtonType> r = d.showAndWait();
        if (r.isEmpty() || r.get() != ok) {
            return null;
        }
        String text = name.getText().trim();
        try {
            svc.createDict(kind, text, "#4b6bff");
            return text;
        } catch (DomainException ex) {
            error(ex.getMessage());
            return null;
        }
    }

    /** 所属项目下拉：第一项是"（不指定）"，选中即 null。已停用的项目不出现在列表里。 */
    public static ComboBox<Model.DictItem> projectBox(TaskService svc) {
        ComboBox<Model.DictItem> box = new ComboBox<>();
        box.getItems().add(null);
        box.getItems().addAll(svc.dict(TaskService.DICT_PROJECT));
        box.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Model.DictItem it) {
                if (it == null) {
                    return "（不指定）";
                }
                return it.name() + (it.archived() ? "（已停用）" : "");
            }

            @Override
            public Model.DictItem fromString(String s) {
                return null;
            }
        });
        box.setPrefWidth(300);
        return box;
    }

    /** 任务组状态下拉：必选，默认未开始。 */
    public static ComboBox<Model.DictItem> stageBox(TaskService svc, String current) {
        ComboBox<Model.DictItem> box = new ComboBox<>();
        box.getItems().addAll(svc.dict(TaskService.DICT_STAGE));
        box.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Model.DictItem it) {
                if (it == null) {
                    return "";
                }
                return it.name() + (it.archived() ? "（已停用）" : "");
            }

            @Override
            public Model.DictItem fromString(String s) {
                return null;
            }
        });
        Model.DictItem hit = null;
        for (Model.DictItem it : box.getItems()) {
            if (it.code().equals(current)) {
                hit = it;
            }
        }
        if (hit == null && current != null && !current.isBlank()) {
            for (Model.DictItem it : svc.dictAll(TaskService.DICT_STAGE)) {
                if (it.code().equals(current)) {
                    box.getItems().add(it);
                    hit = it;
                    break;
                }
            }
        }
        box.setValue(hit != null ? hit : (box.getItems().isEmpty() ? null : box.getItems().get(0)));
        return box;
    }

    /**
     * 在下拉里按 id 找项。如果它已经被停用（不在启用列表里），
     * 就从全量字典里补进来并标“已停用”，避免编辑时把已有值悄悄清空。
     */
    private static Model.DictItem findInBox(TaskService svc, String kind,
                                           ComboBox<Model.DictItem> box, long id) {
        for (Model.DictItem it : box.getItems()) {
            if (it != null && it.id() == id) {
                return it;
            }
        }
        for (Model.DictItem it : svc.dictAll(kind)) {
            if (it.id() == id) {
                box.getItems().add(it);
                return it;
            }
        }
        return null;
    }

    /** 优先级下拉：码值来自 设置 ▸ 优先级 字典，下拉里显示字典名称，写库存的是 code。 */
    public static ComboBox<String> priorityBox(TaskService svc, String current) {
        ComboBox<String> box = new ComboBox<>();
        box.setEditable(true);
        for (Model.DictItem it : svc.dict(TaskService.DICT_PRIORITY)) {
            box.getItems().add(it.code());
        }
        // 当前值已被停用时也保留，避免编辑保存时把优先级清掉
        if (current != null && !current.isBlank() && !box.getItems().contains(current)) {
            for (Model.DictItem it : svc.dictAll(TaskService.DICT_PRIORITY)) {
                if (it.code().equals(current)) {
                    box.getItems().add(it.code());
                    break;
                }
            }
        }
        box.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(String code) {
                return code == null ? "" : svc.dictName(TaskService.DICT_PRIORITY, code, code);
            }

            @Override
            public String fromString(String s) {
                return s == null ? "" : s.trim();
            }
        });
        box.setValue(current == null || current.isBlank() ? "P2" : current);
        box.setPrefWidth(300);
        return box;
    }

    /** 任务类别下拉：来自字典，必选，默认功能开发。 */
    public static ComboBox<Model.DictItem> categoryBox(TaskService svc, String current) {
        ComboBox<Model.DictItem> box = new ComboBox<>();
        box.getItems().addAll(svc.dict(TaskService.DICT_CATEGORY));
        box.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Model.DictItem it) {
                if (it == null) {
                    return "";
                }
                return it.name() + (it.archived() ? "（已停用）" : "");
            }

            @Override
            public Model.DictItem fromString(String s) {
                return null;
            }
        });
        Model.DictItem hit = null;
        for (Model.DictItem it : box.getItems()) {
            if (it.code().equals(current)) {
                hit = it;
            }
        }
        if (hit == null && current != null && !current.isBlank()) {
            for (Model.DictItem it : svc.dictAll(TaskService.DICT_CATEGORY)) {
                if (it.code().equals(current)) {
                    box.getItems().add(it);
                    hit = it;
                    break;
                }
            }
        }
        box.setValue(hit != null ? hit : (box.getItems().isEmpty() ? null : box.getItems().get(0)));
        box.setPrefWidth(300);
        return box;
    }

    /** 代码分支下拉：从字典取值，也允许直接手输新分支。 */
    public static ComboBox<String> branchBox(TaskService svc, String current) {
        ComboBox<String> box = new ComboBox<>();
        box.setEditable(true);
        for (Model.DictItem it : svc.dict(TaskService.DICT_BRANCH)) {
            box.getItems().add(it.name());
        }
        box.setValue(current == null ? "" : current);
        box.setPrefWidth(300);
        return box;
    }

    public static void addIssue(TaskService svc, long taskId, long roundId, Runnable after) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("记录问题");
        dialog.setHeaderText(null);
        ButtonType ok = new ButtonType("保存", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField title = new TextField();
        title.setPromptText("问题现象，一句话");
        TextArea detail = new TextArea();
        detail.setPromptText("复现步骤 / 期望结果 / 实际结果");
        detail.setPrefRowCount(4);
        ComboBox<String> severity = new ComboBox<>(FXCollections.observableArrayList(
                "BLOCKER", "CRITICAL", "MAJOR", "MINOR", "SUGGEST"));
        severity.setValue("MAJOR");
        TextField reporter = new TextField();
        reporter.setPromptText("处理人");

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "标题 *", title);
        addRow(grid, row++, "详情", detail);
        addRow(grid, row++, "严重级别", severity);
        addRow(grid, row++, "提出人", reporter);

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(560);
        Node okButton = dialog.getDialogPane().lookupButton(ok);
        okButton.setDisable(true);
        title.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return;
        }
        try {
            svc.addIssue(taskId, roundId, title.getText().trim(), detail.getText(),
                    severity.getValue(), reporter.getText());
            after.run();
        } catch (DomainException e) {
            error(e.getMessage());
        }
    }

    public static void addNote(TaskService svc, Long taskId, Runnable after) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("记录一条经验");
        dialog.setHeaderText(null);
        ButtonType ok = new ButtonType("保存", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        TextField title = new TextField();
        title.setPromptText("这次卡在哪，一句话");
        ComboBox<String> category = new ComboBox<>(FXCollections.observableArrayList(
                "流程", "质量", "物料", "人员", "时间", "设备", "其他"));
        category.setValue("其他");
        TextArea symptom = new TextArea();
        symptom.setPromptText("现象：出了什么错、什么表现");
        symptom.setPrefRowCount(2);
        TextArea rootCause = new TextArea();
        rootCause.setPromptText("根因");
        rootCause.setPrefRowCount(2);
        TextArea solution = new TextArea();
        solution.setPromptText("怎么解决的 / 关键步骤 / 参考链接");
        solution.setPrefRowCount(4);
        TextField minutes = new TextField("0");
        minutes.setPromptText("卡了多久（分钟）");

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "标题 *", title);
        addRow(grid, row++, "分类", category);
        addRow(grid, row++, "现象", symptom);
        addRow(grid, row++, "根因", rootCause);
        addRow(grid, row++, "解决", solution);
        addRow(grid, row++, "耗时(分)", minutes);

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(580);
        Node okButton = dialog.getDialogPane().lookupButton(ok);
        okButton.setDisable(true);
        title.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return;
        }
        int cost = 0;
        try {
            cost = Integer.parseInt(minutes.getText().trim());
        } catch (NumberFormatException ignored) {
            cost = 0;
        }
        try {
            svc.addNote(taskId, title.getText().trim(), category.getValue(),
                    symptom.getText(), rootCause.getText(), solution.getText(), cost);
            after.run();
        } catch (DomainException e) {
            error(e.getMessage());
        }
    }

    /** 需要填写原因的操作返回用户输入，取消返回 null。 */
    public static String askRemark(String title, String header) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle(title);
        dialog.setHeaderText(header);
        ButtonType ok = new ButtonType("确定", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        TextArea area = new TextArea();
        area.setPrefRowCount(3);
        area.setPromptText("例如：第 3 项没通过，导出的表格串行");
        dialog.getDialogPane().setContent(area);
        dialog.getDialogPane().setPrefWidth(460);
        // 自动化（只跟流转面板的验证配合）：预填一句原因、留证据、自动确定
        final String autoBase = System.getProperty("taskflow.preview.palette");
        if (autoBase != null && !autoBase.isBlank()) {
            area.setText("自动验证：流转面板填的原因");
            dialog.setOnShown(e -> {
                java.util.Timer t = new java.util.Timer(true);
                t.schedule(new java.util.TimerTask() {
                    @Override
                    public void run() {
                        javafx.application.Platform.runLater(() -> {
                            Screenshot.saveScene(dialog.getDialogPane().getScene(),
                                    autoBase + "-remark.png");
                            System.out.println("[Palette] remark dialog auto-ok: " + area.getText());
                            dialog.setResult(ok);
                            dialog.close();
                        });
                    }
                }, 700);
            });
        }
        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return null;
        }
        return area.getText();
    }

    /**
     * 执行一次状态流转：缺原因就引导补填，再重试一次。
     *
     * <p>哪些动作必须写原因、「完成时还有开放问题」要不要理由，这些判断只留在 Service；
     * UI 不再自己复制一套。之前详情页和流转面板各写一份，流转面板漏了"完成但还有开放问题"
     * 这条，于是用户点「验收通过→完成」只会撞上一个错误框，框里写着"请填写理由"却无处可填。
     *
     * @return true 表示流转已生效
     */
    public static boolean runTransition(TaskService svc, long taskId, String action, String label) {
        try {
            svc.changeStatus(taskId, action, null);
            return true;
        } catch (com.taskflow.core.NeedRemarkException need) {
            // 提示里已经带动作名（「验收不通过→修复」必须填写原因）就不再叠一遍。
            // 两段之间用换行分开：一长串挤在一行时，JavaFX 会在任意字中间折断（实测把「理由」拆成两行）。
            String hint = need.getMessage();
            String header = hint.contains(label) ? hint : label + "\n" + hint;
            String remark = askRemark("填写原因", header);
            if (remark == null || remark.isBlank()) {
                return false;
            }
            try {
                svc.changeStatus(taskId, action, remark);
                return true;
            } catch (DomainException ex) {
                error(ex.getMessage());
                return false;
            }
        } catch (DomainException ex) {
            error(ex.getMessage());
            return false;
        }
    }

    /** 只读查看任务组（双击行默认走这里）。 */
    /** 用系统默认程序打开文件（附件双击用）。 */
    public static void openFile(Path p) {
        try {
            if (!Files.exists(p)) {
                error("文件不在了：" + p);
                return;
            }
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)) {
                java.awt.Desktop.getDesktop().open(p.toFile());
            } else {
                info("系统不支持自动打开，文件位置：\n" + p);
            }
        } catch (Exception e) {
            error("打开失败：" + e.getMessage());
        }
    }

    /** 图片直接弹预览，其它交给系统默认程序。 */
    public static void previewOrOpen(Path p) {
        String name = p.getFileName().toString().toLowerCase();
        if (name.matches(".*\\.(png|jpg|jpeg|gif|bmp|webp)$")) {
            previewImage(p);
            return;
        }
        openFile(p);
    }

    private static void previewImage(Path p) {
        if (!Files.exists(p)) {
            error("文件不在了：" + p);
            return;
        }
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle(p.getFileName().toString());
        dialog.setHeaderText(null);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        javafx.scene.image.ImageView iv =
                new javafx.scene.image.ImageView(new javafx.scene.image.Image(
                        p.toUri().toString(), 880, 600, true, true));
        iv.setPreserveRatio(true);
        javafx.scene.control.ScrollPane sp = new javafx.scene.control.ScrollPane(iv);
        sp.setPrefViewportWidth(880);
        sp.setPrefViewportHeight(600);
        sp.setStyle("-fx-background-color: #f7f9fc;");
        dialog.getDialogPane().setContent(sp);
        dialog.getDialogPane().setPrefWidth(920);
        dialog.showAndWait();
    }

    private static String fileSize(long bytes) {        if (bytes <= 0) {
            return "";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
    }

    static Label mutedLabel(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("muted");
        return l;
    }

    // ── 从 Excel 导入任务 ──────────────────────────────────────────────

    private static final String IMPORT_AUTO = "按表格里的「任务组」列（没有就自动新建）";
    private static final String IMPORT_NONE = "全部放成「未分组」";

    /**
     * 导出有了，导入一直缺——换个电脑、交接给同事、或者先在 Excel 里排好批量任务，
     * 都只能一条条手敲。这里按表头名对列，不要求列顺序，认不出的列直接忽略。
     *
     * @return 实际导入成功的条数（0 表示取消或没有可导入的行）
     */
    public static int importTasks(TaskService svc) {
        return importTasks(svc, null);
    }

    /** preset 不为 null 时跳文件选择框（自动化预览/测试用）。 */
    public static int importTasks(TaskService svc, java.io.File preset) {
        java.io.File file = preset;
        if (file == null) {
            javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
            fc.setTitle("从 Excel 导入任务");
            fc.getExtensionFilters().add(
                    new javafx.stage.FileChooser.ExtensionFilter("Excel 文件 (*.xlsx)", "*.xlsx"));
            file = fc.showOpenDialog(frontWindow());
        }
        if (file == null) {
            return 0;
        }
        List<List<String>> rows;
        try {
            rows = com.taskflow.service.XlsxImport.read(file.toPath());
        } catch (Exception ex) {
            error("读取失败：" + ex.getMessage());
            return 0;
        }
        int headIdx = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (String.join("", rows.get(i)).contains("任务名称")) {
                headIdx = i;
                break;
            }
        }
        if (headIdx < 0) {
            error("没找到表头。第一行需要包含「任务名称」列，最省事的办法是先用「导出」导一份照着填。");
            return 0;
        }
        List<String> head = rows.get(headIdx);
        int cTitle = idxOf(head, "任务名称");
        int cPri = idxOf(head, "优先级");
        int cFolder = idxOf(head, "任务组");
        int cCat = idxOf(head, "类别");
        int cStatus = idxOf(head, "状态");
        int cReq = idxOf(head, "发布人");
        int cOwner = idxOf(head, "负责人");
        int cSch = idxOf(head, "安排时间");
        int cPlan = idxOf(head, "计划完成");
        int cBranch = idxOfAny(head, "标签", "代码分支", "分支");
        int cDesc = idxOfAny(head, "描述", "说明", "备注");
        int cProject = idxOf(head, "所属项目");

        List<List<String>> data = new ArrayList<>();
        for (int i = headIdx + 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            if (cell(r, cTitle).trim().isEmpty()) {
                continue;
            }
            data.add(r);
        }
        if (data.isEmpty()) {
            info("表头下面是空的，没有可导入的任务。");
            return 0;
        }

        Dialog<ButtonType> d = attach(new Dialog<>());
        d.setTitle("导入任务");
        d.setHeaderText(file.getName() + " · 共 " + data.size() + " 行数据");

        ComboBox<String> target = new ComboBox<>();
        target.getItems().add(IMPORT_AUTO);
        target.getItems().add(IMPORT_NONE);
        for (Model.Folder f : svc.folders()) {
            target.getItems().add(f.name());
        }
        target.getSelectionModel().select(cFolder >= 0 ? 0 : 1);
        target.setPrefWidth(320);

        javafx.scene.control.TableView<List<String>> preview = new javafx.scene.control.TableView<>();
        preview.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        preview.getColumns().addAll(List.of(
                col("任务名称", r -> cell(r, cTitle), 240),
                col("任务组", r -> cell(r, cFolder), 130),
                col("状态", r -> cell(r, cStatus), 90),
                col("负责人", r -> cell(r, cOwner), 90),
                col("计划完成", r -> normDate(cell(r, cPlan)), 100)));
        List<List<String>> first = data.size() > 50 ? data.subList(0, 50) : data;
        preview.setItems(FXCollections.observableArrayList(first));
        preview.setPrefHeight(260);
        preview.setPlaceholder(new Label("没有可预览的行"));

        javafx.scene.control.CheckBox skipDup = new javafx.scene.control.CheckBox("跳过同名任务（同一个任务组里已经有同名任务就不再加）");
        skipDup.setSelected(true);

        Label hint = mutedLabel("认列方式：按表头文字对（优先级/任务名称/任务组/类别/状态/发布人/负责人/"
                + "安排时间/计划完成/标签/描述）。状态认不出就当「待开始」；"
                + "日期写成 2026-12-30 / 2026/12/30 都可以。");
        hint.setWrapText(true);
        hint.setMaxWidth(700);

        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(10,
                new Label("导入到哪个任务组"), target,
                new Label("预览（最多显示前 50 行）"), preview, skipDup, hint);
        box.setPadding(new Insets(4, 0, 0, 0));
        javafx.scene.layout.VBox.setVgrow(preview, Priority.ALWAYS);
        d.getDialogPane().setContent(box);
        d.getDialogPane().setPrefWidth(760);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        String shot = System.getProperty("taskflow.screenshot.import");
        if (shot != null && !shot.isBlank()) {
            d.show();
            Screenshot.capture(d.getDialogPane().getScene(), shot, true);
            return 0;
        }
        Optional<ButtonType> r = d.showAndWait();
        if (r.isEmpty() || r.get() != ButtonType.OK) {
            return 0;
        }

        String pick = target.getValue();
        boolean auto = IMPORT_AUTO.equals(pick);
        Long fixedFolder = null;
        if (!auto && !IMPORT_NONE.equals(pick)) {
            for (Model.Folder f : svc.folders()) {
                if (f.name().equals(pick)) {
                    fixedFolder = f.id();
                    break;
                }
            }
        }
        int[] cols = {cTitle, cPri, cFolder, cCat, cStatus, cReq, cOwner, cSch, cPlan, cBranch,
                cDesc, cProject};
        ImportResult res = applyRows(svc, data, cols, auto, fixedFolder, skipDup.isSelected());
        StringBuilder msg = new StringBuilder("导入完成：" + res.ok() + " 条成功");
        if (res.skipped() > 0) {
            msg.append("，").append(res.skipped()).append(" 条同名跳过");
        }
        if (!res.fails().isEmpty()) {
            msg.append("，").append(res.fails().size()).append(" 条失败");
        }
        msg.append("。");
        if (!res.skippedNames().isEmpty()) {
            msg.append("\n\n跳过的（前 ").append(res.skippedNames().size()).append(" 条）：\n")
                    .append(String.join("\n", res.skippedNames()));
        }
        if (!res.fails().isEmpty()) {
            msg.append("\n\n失败原因：\n").append(String.join("\n", res.fails()));
        }
        if (!res.skippedNames().isEmpty() || !res.fails().isEmpty()) {
            info(msg.toString());
        }
        return res.ok();
    }

    /** 导入结果：成功 / 同名跳过 / 前几条失败原因与被跳过任务名（全列出来会撑爆提示框）。 */
    record ImportResult(int ok, int skipped, List<String> fails, List<String> skippedNames) {

        /** 老调用不变：不带名单。 */
        ImportResult(int ok, int skipped, List<String> fails) {
            this(ok, skipped, fails, List.of());
        }
    }

    static ImportResult applyRows(TaskService svc, List<List<String>> data, int[] cols,
                                  boolean auto, Long fixedFolder) {
        return applyRows(svc, data, cols, auto, fixedFolder, false);
    }

    static ImportResult applyRows(TaskService svc, List<List<String>> data, int[] cols,
                                  boolean auto, Long fixedFolder, boolean skipDup) {
        int cTitle = cols[0];
        int cPri = cols[1];
        int cFolder = cols[2];
        int cCat = cols[3];
        int cStatus = cols[4];
        int cReq = cols[5];
        int cOwner = cols[6];
        int cSch = cols[7];
        int cPlan = cols[8];
        int cBranch = cols[9];
        int cDesc = cols[10];
        int cProject = cols[11];
        java.util.Map<String, Long> cache = new java.util.HashMap<>();
        for (Model.Folder f : svc.folders()) {
            cache.put(f.name(), f.id());
        }
        // 同名判重：键是「任务组 id + 标题」，只比同组，不同组里同名是正常的
        // 未分组在库里是 0，这里统一成 "0|标题"，别让 null 和 0 各算一套
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (skipDup) {
            for (Model.Task t : svc.tasks("")) {
                seen.add(folderKey(t.folderId()) + "|" + t.title().trim());
            }
        }
        int ok = 0;
        int skipped = 0;
        List<String> fails = new ArrayList<>();
        List<String> skippedNames = new ArrayList<>();
        for (List<String> row : data) {
            String title = cell(row, cTitle).trim();
            try {
                Long folderId = fixedFolder;
                if (auto) {
                    String fn = cell(row, cFolder).trim();
                    if (fn.isEmpty()) {
                        folderId = null;
                    } else {
                        Long id = cache.get(fn);
                        if (id == null) {
                            id = svc.createFolder(fn, "", "", "", null, "NEW");
                            cache.put(fn, id);
                        }
                        folderId = id;
                    }
                }
                if (skipDup && seen.contains(folderKey(folderId) + "|" + title)) {
                    skipped++;
                    if (skippedNames.size() < 8) {
                        skippedNames.add(title);
                    }
                    continue;
                }
                Long projectId = null;
                String pn = cell(row, cProject).trim();
                // 项目按名称对现有项目字典；对不上就不挂项目，不硬造字典项
                if (!pn.isEmpty()) {
                    for (Model.DictItem it : svc.dict(TaskService.DICT_PROJECT)) {
                        if (pn.equals(it.name()) || pn.equals(it.code())) {
                            projectId = it.id();
                            break;
                        }
                    }
                }
                svc.createTask(new TaskDao.NewTask(folderId, projectId, title,
                        cell(row, cDesc).trim(), normPri(cell(row, cPri)), cell(row, cReq).trim(),
                        cell(row, cOwner).trim(), normDate(cell(row, cSch)), "",
                        normDate(cell(row, cPlan)), cell(row, cBranch).trim(),
                        cell(row, cCat).trim(), normStatus(cell(row, cStatus))));
                ok++;
                if (skipDup) {
                    seen.add(folderKey(folderId) + "|" + title);
                }
            } catch (Exception ex) {
                if (fails.size() < 5) {
                    fails.add(title + "：" + ex.getMessage());
                }
            }
        }
        return new ImportResult(ok, skipped, fails, skippedNames);
    }

    private static javafx.scene.control.TableColumn<List<String>, String> col(
            String name, java.util.function.Function<List<String>, String> get, double w) {
        javafx.scene.control.TableColumn<List<String>, String> c = new javafx.scene.control.TableColumn<>(name);
        c.setCellValueFactory(cd -> new javafx.beans.property.SimpleStringProperty(get.apply(cd.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    private static int idxOf(List<String> head, String key) {
        for (int i = 0; i < head.size(); i++) {
            String h = head.get(i) == null ? "" : head.get(i).replace(" ", "");
            if (h.equals(key) || h.contains(key)) {
                return i;
            }
        }
        return -1;
    }

    private static int idxOfAny(List<String> head, String... keys) {
        for (String k : keys) {
            int i = idxOf(head, k);
            if (i >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static String cell(List<String> row, int i) {
        return i >= 0 && i < row.size() && row.get(i) != null ? row.get(i) : "";
    }

    private static String folderKey(Long id) {
        return String.valueOf(id == null ? 0L : id);
    }

    /** 2026/12/30、2026.12.30、2026年12月30日 都收成 2026-12-30；认不出原样返回。 */
    static String normDate(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?.*$").matcher(s);
        if (m.matches()) {
            try {
                return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3))).toString();
            } catch (Exception ignored) {
                return s;
            }
        }
        return s;
    }

    private static String normPri(String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(java.util.Locale.ROOT);
        for (String p : List.of("P0", "P1", "P2", "P3")) {
            if (s.equals(p) || s.equals(p.substring(1))) {
                return p;
            }
        }
        return "P2";
    }

    private static String normStatus(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return com.taskflow.core.Statuses.TODO;
        }
        for (String code : com.taskflow.core.Statuses.BOARD) {
            if (code.equalsIgnoreCase(s) || com.taskflow.core.Statuses.label(code).equals(s)) {
                return code;
            }
        }
        return com.taskflow.core.Statuses.TODO;
    }

    /**
     * 附件区：已有附件 + 待上传文件，可多选上传、单个删除、双击打开。
     * 新建记录时 ownerId 传 0（只收集待上传文件），保存成功后调用 apply(目标id) 落库。
     */
    private static final class AttachBox {
        final javafx.scene.layout.VBox root = new javafx.scene.layout.VBox(6);
        private final TaskService svc;
        private final String kind;
        private final long ownerId;
        private final boolean editable;
        private final javafx.scene.layout.VBox rows = new javafx.scene.layout.VBox(4);
        private final List<Path> pending = new ArrayList<>();
        private final Set<Long> removed = new HashSet<>();

        AttachBox(TaskService svc, String kind, long ownerId, boolean editable) {
            this.svc = svc;
            this.kind = kind;
            this.ownerId = ownerId;
            this.editable = editable;
            root.getChildren().add(rows);
            if (editable) {
                javafx.scene.control.Button add = new javafx.scene.control.Button("+ 添加附件（可多选）");
                add.getStyleClass().add("btn-ghost");
                add.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
                add.setOnAction(e -> pick());
                root.getChildren().add(add);

                Label keepHint = mutedLabel("点“−”只是从列表移除，源文件仍保留在数据目录，不会被删除。");
                keepHint.setWrapText(true);
                root.getChildren().add(keepHint);

                // 拖拽入窗：把文件直接拖到附件区就能加
                root.setOnDragOver(e -> {
                    if (e.getDragboard().hasFiles()) {
                        e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
                        root.getStyleClass().add("drop-hot");
                    }
                    e.consume();
                });
                root.setOnDragExited(e -> root.getStyleClass().remove("drop-hot"));
                root.setOnDragDropped(e -> {
                    root.getStyleClass().remove("drop-hot");
                    var db = e.getDragboard();
                    boolean ok = false;
                    if (db.hasFiles()) {
                        for (java.io.File f : db.getFiles()) {
                            if (f.isFile()) {
                                pending.add(f.toPath());
                                ok = true;
                            }
                        }
                        refresh();
                    }
                    e.setDropCompleted(ok);
                    e.consume();
                });
            }
            refresh();
        }

        /** 单个附件上限：再大就不是"附件"而是一个数据文件了，备份也会跟着变大。 */
        static final long MAX_ATTACH_BYTES = 50L * 1024 * 1024;

        private void pick() {
            javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
            fc.setTitle("选择附件（可多选）");
            List<java.io.File> picked = fc.showOpenMultipleDialog(frontWindow());
            if (picked == null) {
                return;
            }
            StringBuilder tooBig = new StringBuilder();
            for (java.io.File f : picked) {
                try {
                    if (Files.size(f.toPath()) > MAX_ATTACH_BYTES) {
                        tooBig.append("\n").append(f.getName());
                        continue;
                    }
                } catch (Exception ignored) {
                    // 拿不到大小就按能加处理
                }
                pending.add(f.toPath());
            }
            if (tooBig.length() > 0) {
                error("以下文件超过 50 MB，已跳过：" + tooBig);
            }
            refresh();
        }

        private void refresh() {
            rows.getChildren().clear();
            int shown = 0;
            if (ownerId > 0) {
                for (Model.Attachment a : svc.attachments(kind, ownerId)) {
                    if (removed.contains(a.id())) {
                        continue;
                    }
                    shown++;
                    rows.getChildren().add(line(a.fileName(), fileSize(a.size()),
                            editable ? () -> {
                                removed.add(a.id());
                                refresh();
                            } : null,
                            () -> previewOrOpen(svc.attachmentFile(a))));
                }
            }
            for (int i = 0; i < pending.size(); i++) {
                Path p = pending.get(i);
                shown++;
                long size = 0;
                try {
                    size = Files.size(p);
                } catch (Exception ignored) {
                    // 拿不到大小就不显示
                }
                long finalSize = size;
                rows.getChildren().add(line(p.getFileName().toString(), fileSize(finalSize),
                        editable ? () -> {
                            pending.remove(p);
                            refresh();
                        } : null,
                        () -> openFile(p)));
            }
            if (shown == 0) {
                rows.getChildren().add(mutedLabel(editable ? "（还没有附件）" : "（无，编辑时可添加）"));
            }
        }

        /** 一行：文件名（双击打开）+ 大小 + ✕。onRemove 为 null 表示只读。 */
        private javafx.scene.layout.HBox line(String name, String size,
                                             Runnable onRemove, Runnable onOpen) {
            Label n = new Label(name);
            n.setStyle("-fx-text-fill: " + Theme.ink("#2f6fed") + ";");
            n.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2) {
                    onOpen.run();
                }
            });
            n.setTooltip(new javafx.scene.control.Tooltip("双击查看：图片直接预览，其它用系统默认程序打开"));
            javafx.scene.layout.HBox h = new javafx.scene.layout.HBox(8, n);
            h.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            if (size != null && !size.isBlank()) {
                h.getChildren().add(mutedLabel(size));
            }
            if (onRemove != null) {
                javafx.scene.control.Button del = new javafx.scene.control.Button("−");
                del.getStyleClass().add("btn-ghost");
                del.setMinWidth(26);
                del.setPrefWidth(26);
                del.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-padding: 0;");
                del.setTooltip(new javafx.scene.control.Tooltip("从列表移除（磁盘文件保留，不会物理删除）"));
                del.setOnAction(e -> onRemove.run());
                h.getChildren().add(del);
            }
            return h;
        }

        /** 保存后落库：被移除的附件只打移除标记，磁盘文件保留；再上传新增的。 */
        void apply(long targetId) {
            for (Long id : removed) {
                svc.removeAttachment(id);
            }
            removed.clear();
            for (Path p : pending) {
                svc.addAttachment(kind, targetId, p);
            }
            pending.clear();
            refresh();
        }
    }

    /** 只读附件列表（任务/任务组详情用），双击用系统默认程序打开。 */
    public static Node attachmentsView(TaskService svc, String kind, long ownerId) {
        return new AttachBox(svc, kind, ownerId, false).root;
    }

    public static void viewFolder(TaskService svc, Model.Folder f) {
        viewFolder(svc, f, null);
    }

    /** 任务组详情：可直接编辑 / 删除，改完通知列表刷新。 */
    public static void viewFolder(TaskService svc, Model.Folder f, Runnable onChange) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle("任务组详情");
        dialog.setHeaderText(f.name());
        ButtonType editType = new ButtonType("编辑", ButtonBar.ButtonData.LEFT);
        ButtonType delType = new ButtonType("删除", ButtonBar.ButtonData.LEFT);
        dialog.getDialogPane().getButtonTypes().addAll(editType, delType, ButtonType.CLOSE);

        javafx.scene.control.Button editBtn =
                (javafx.scene.control.Button) dialog.getDialogPane().lookupButton(editType);
        editBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            if (Dialogs.editFolder(svc, f)) {
                dialog.setResult(ButtonType.CLOSE);
                dialog.close();
                if (onChange != null) {
                    onChange.run();
                }
            }
        });
        javafx.scene.control.Button delBtn =
                (javafx.scene.control.Button) dialog.getDialogPane().lookupButton(delType);
        delBtn.getStyleClass().add("btn-danger");
        delBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            if (!confirm("确定删除任务组「" + f.name() + "」？\n"
                    + "组内 " + f.taskCount() + " 条任务不会跟着删，会变成“未分组”。")) {
                return;
            }
            try {
                svc.deleteFolder(f.id());
                dialog.setResult(ButtonType.CLOSE);
                dialog.close();
                if (onChange != null) {
                    onChange.run();
                }
            } catch (DomainException ex) {
                error(ex.getMessage());
            }
        });

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "名称", text(f.name()));
        addRow(grid, row++, "所属项目", text(blank(f.projectName())));
        Label stage = new Label(svc.stageName(f.stage()));
        stage.setStyle("-fx-text-fill: " + svc.stageColor(f.stage()) + "; -fx-font-weight: bold;");
        addRow(grid, row++, "状态", stage);
        addRow(grid, row++, "安排时间", text(blank(f.scheduledAt())));
        addRow(grid, row++, "地点", text(blank(f.place())));
        addRow(grid, row++, "负责人", text(blank(f.owner())));
        addRow(grid, row++, "发布人", text(blank(f.requester())));
        addRow(grid, row++, "任务", text("共 " + f.taskCount() + " 条，未完成 " + f.openCount() + " 条"));
        AttachBox attach = new AttachBox(svc, TaskService.OWNER_FOLDER, f.id(), false);
        addRow(grid, row++, "附件", attach.root);

        // 组内任务清单：不用退回列表再筛任务组，双击直接看任务详情
        java.util.List<Model.Task> inner = new java.util.ArrayList<>(svc.tasks(new com.taskflow.db.TaskDao.Filter(
                "", "", "", "", "", f.id(), true, "created", false, "", "", false, false, "")));
        javafx.scene.control.ListView<Model.Task> tasks = new javafx.scene.control.ListView<>();
        tasks.getItems().setAll(inner);
        tasks.setPrefHeight(Math.min(210, 30 + 26 * Math.max(1, Math.min(inner.size(), 7))));
        tasks.setFocusTraversable(false);
        tasks.setFixedCellSize(26);
        tasks.setStyle("-fx-background-color: #ffffff; -fx-border-color: #e5e8ef; -fx-border-radius: 6;"
                + " -fx-background-radius: 6;");
        tasks.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(Model.Task t, boolean empty) {
                super.updateItem(t, empty);
                if (empty || t == null) {
                    setText(null);
                    setStyle("");
                    return;
                }
                String owner = t.owner() == null || t.owner().isBlank() ? "未指派" : t.owner();
                setText(t.title() + "    [" + svc.statusName(t.status()) + "]    " + owner);
                setStyle("-fx-text-fill: " + (t.overdue() ? "#b42318" : "#374151") + ";");
            }
        });
        tasks.setOnMouseClicked(ev -> {
            if (ev.getClickCount() == 2 && tasks.getSelectionModel().getSelectedItem() != null) {
                Model.Task sel = tasks.getSelectionModel().getSelectedItem();
                java.util.List<Long> ids = new java.util.ArrayList<>();
                for (Model.Task t : inner) {
                    ids.add(t.id());
                }
                TaskDetailDialog.open(dialog.getDialogPane().getScene().getWindow(), svc, sel.id(),
                        ids, () -> tasks.refresh(), true);
            }
        });
        Label innerTitle = new Label("双击任务可查看详情（左右方向键连续翻）");
        innerTitle.getStyleClass().add("muted");
        innerTitle.setStyle("-fx-font-size: 11px;");
        // 就在组里加任务：不用关掉详情再去列表里筛任务组、再点新增
        javafx.scene.control.Button addHere = new javafx.scene.control.Button("＋ 在组内新增任务");
        addHere.getStyleClass().add("btn-ghost");
        addHere.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        addHere.setOnAction(e -> {
            Optional<Long> id = newTask(svc, f);
            if (id.isPresent()) {
                Model.Folder fresh = svc.folder(f.id());
                inner.clear();
                if (fresh != null) {
                    inner.addAll(svc.tasks(new com.taskflow.db.TaskDao.Filter(
                            "", "", "", "", "", f.id(), true, "created", false, "", "", false, false, "")));
                }
                tasks.getItems().setAll(inner);
                if (onChange != null) {
                    onChange.run();
                }
            }
        });
        javafx.scene.layout.HBox innerHead = new javafx.scene.layout.HBox(8, innerTitle, addHere);
        innerHead.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        javafx.scene.layout.VBox innerBox = new javafx.scene.layout.VBox(4, innerHead, tasks);
        addRow(grid, row++, "任务清单", innerBox);

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(560);
        String shot = System.getProperty("taskflow.screenshot.folder");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    /** 只读查看字典项（设置页双击 / 右键查看走这里）。 */
    public static void viewDict(TaskService svc, Model.DictItem it, String kindLabel) {
        Dialog<ButtonType> dialog = attach(new Dialog<>());
        dialog.setTitle(kindLabel + "详情");
        dialog.setHeaderText(it.name());
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        GridPane grid = grid();
        int row = 0;
        addRow(grid, row++, "所属", text(kindLabel));
        addRow(grid, row++, "名称", text(it.name()));
        javafx.scene.shape.Rectangle swatch = new javafx.scene.shape.Rectangle(14, 15);
        try {
            swatch.setFill(javafx.scene.paint.Color.web(it.color()));
        } catch (Exception ignored) {
            swatch.setFill(javafx.scene.paint.Color.GRAY);
        }
        swatch.setArcWidth(4);
        swatch.setArcHeight(4);
        javafx.scene.layout.HBox colorBox = new javafx.scene.layout.HBox(6, swatch, text(it.color()));
        colorBox.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        addRow(grid, row++, "颜色", colorBox);
        addRow(grid, row++, "标识", text(it.code()));
        addRow(grid, row++, "排序", text(String.valueOf(it.sortNo())));

        dialog.getDialogPane().setContent(scrollWrap(grid));
        dialog.getDialogPane().setPrefWidth(420);
        dialog.showAndWait();
    }

    private static Label text(String s) {
        Label l = new Label(s == null || s.isBlank() ? "—" : s);
        // 必须显式指定文字颜色：无背景的 Label 会按 ladder 推出浅色字，在弹窗里几乎看不见
        l.getStyleClass().add("field-value");
        l.setWrapText(true);
        l.setMaxWidth(320);
        return l;
    }

    private static String blank(String s) {
        return s == null ? "" : s;
    }

    /**
     * 弹窗内容兜底滚动：批量加行/附件多时表单会长高，超过屏幕高度会把底部按钮顶到屏幕外，
     * 这里限制最大高度并允许纵向滚动，保证「创建 / 保存 / 取消」永远可见可点。
     */
    private static javafx.scene.Node scrollWrap(javafx.scene.Node content) {
        javafx.scene.control.ScrollPane sp = new javafx.scene.control.ScrollPane(content);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        sp.setVbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.AS_NEEDED);
        sp.setMaxHeight(600);
        sp.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        return sp;
    }

    private static GridPane grid() {        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(9);
        grid.setPadding(new Insets(6, 4, 4, 4));
        ColumnConstraints c0 = new ColumnConstraints();
        c0.setMinWidth(74);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(c0, c1);
        return grid;
    }

    private static void addRow(GridPane grid, int row, String label, Node field) {
        Label l = new Label(label);
        l.getStyleClass().add("field-label");
        // 内容高（清单/附件）时，标题贴顶读起来更自然
        GridPane.setValignment(l, javafx.geometry.VPos.TOP);
        if (field instanceof javafx.scene.layout.Region r && r.getPrefHeight() > 60) {
            l.setPadding(new Insets(2, 0, 0, 0));
        }
        grid.add(l, 0, row);
        grid.add(field, 1, row);
        if (field instanceof TextArea || field instanceof TextField) {
            GridPane.setHgrow(field, Priority.ALWAYS);
        }
    }

    /**
     * 回收站：列出软删任务，可恢复或彻底删除。
     * 彻底删除会物理清除任务、流转/测试记录与附件文件，不可恢复，因此二次确认。
     */
    /** 回收站里一条记录还剩几天可恢复；已过期返回负数。 */
    private static long leftDays(String deletedAt, int keepDays) {
        String d = deletedAt == null ? "" : deletedAt.trim();
        if (d.length() < 10) {
            return keepDays;
        }
        try {
            java.time.LocalDate dd = java.time.LocalDate.parse(d.substring(0, 10));
            long passed = java.time.temporal.ChronoUnit.DAYS.between(dd, java.time.LocalDate.now());
            return keepDays - passed;
        } catch (RuntimeException e) {
            return keepDays;
        }
    }

    public static void recycleBin(TaskService svc, Runnable onChange) {
        Dialog<Void> dialog = attach(new Dialog<>());
        dialog.setTitle("回收站");
        dialog.setHeaderText("已删除的任务保留在库里，可恢复；彻底删除后不可找回。");
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        TextField kw = new TextField();
        kw.setPromptText("标题 / 负责人 / 发布人");
        kw.setPrefWidth(240);
        Button search = new Button("查询");
        search.getStyleClass().add("btn-primary");
        Label count = new Label();
        count.getStyleClass().add("muted");

        javafx.scene.control.TableView<Model.DeletedTask> table =
                new javafx.scene.control.TableView<>();
        table.setFixedCellSize(34);
        javafx.scene.control.TableColumn<Model.DeletedTask, String> cTitle =
                new javafx.scene.control.TableColumn<>("任务标题");
        cTitle.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().title()));
        cTitle.setPrefWidth(240);
        javafx.scene.control.TableColumn<Model.DeletedTask, String> cOwner =
                new javafx.scene.control.TableColumn<>("负责人");
        cOwner.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(blank(d.getValue().owner())));
        cOwner.setPrefWidth(78);
        javafx.scene.control.TableColumn<Model.DeletedTask, String> cReq =
                new javafx.scene.control.TableColumn<>("发布人");
        cReq.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(blank(d.getValue().requester())));
        cReq.setPrefWidth(78);
        javafx.scene.control.TableColumn<Model.DeletedTask, String> cFolder =
                new javafx.scene.control.TableColumn<>("所属任务组");
        cFolder.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(blank(d.getValue().folderName())));
        cFolder.setPrefWidth(200);
        javafx.scene.control.TableColumn<Model.DeletedTask, String> cTime =
                new javafx.scene.control.TableColumn<>("删除时间");
        // 用完整日期时间：只显示 “12-23 10:30” 时跨年记录会看不出是哪一年
        cTime.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                com.taskflow.core.Times.fullDisplay(d.getValue().deletedAt())));
        cTime.setPrefWidth(150);
        // 快过保留期的要先恢复：只剩几天时给红字，别等清理完才发现恢复不了
        int keepDays = UiPrefs.load(svc.dataDir()).getInt(SettingsPage.KEY_KEEP_DAYS, 30);
        int keep = keepDays <= 0 ? 30 : keepDays;
        javafx.scene.control.TableColumn<Model.DeletedTask, String> cLeft =
                new javafx.scene.control.TableColumn<>("剩余保留");
        cLeft.setCellValueFactory(d -> {
            long left = leftDays(d.getValue().deletedAt(), keep);
            return new javafx.beans.property.SimpleStringProperty(
                    left < 0 ? "已超期" : left + " 天");
        });
        cLeft.setPrefWidth(88);
        cLeft.setCellFactory(c -> new javafx.scene.control.TableCell<>() {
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
        table.setPrefHeight(340);
        table.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);

        Runnable reload = () -> {
            String key = kw.getText() == null ? "" : kw.getText().trim();
            List<Model.DeletedTask> items = svc.deletedTasks(key);
            table.getItems().setAll(items);
            count.setText("共 " + svc.deletedTaskCount() + " 条已删除任务"
                    + (key.isEmpty() ? "" : "（当前筛选 " + items.size() + " 条）"));
        };
        search.setOnAction(e -> reload.run());
        kw.setOnAction(e -> reload.run());

        Button restore = new Button("恢复选中");
        restore.getStyleClass().add("btn-ghost");
        restore.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        restore.setOnAction(e -> {
            List<Model.DeletedTask> picked = new ArrayList<>(table.getSelectionModel().getSelectedItems());
            if (picked.isEmpty()) {
                info("请先选择要恢复的任务（Ctrl / Shift 可多选）");
                return;
            }
            long over = 0;
            for (Model.DeletedTask t : picked) {
                if (leftDays(t.deletedAt(), keep) < 0) {
                    over++;
                }
            }
            if (over > 0 && !confirm("选中的 " + picked.size() + " 条里有 " + over
                    + " 条已超过保留期（" + keep + " 天）。\n\n"
                    + "超期不会自动删数据，仍然可以恢复；如果确认不要了，"
                    + "建议直接「彻底删除」腾出位置。\n\n继续恢复？")) {
                return;
            }
            int ok = 0;
            for (Model.DeletedTask t : picked) {
                try {
                    // 期间可能已被另一个窗口彻底删掉，只有真的改了行才算恢复
                    if (svc.restoreTask(t.id())) {
                        ok++;
                    }
                } catch (Exception ex) {
                    error("「" + t.title() + "」恢复失败：" + ex.getMessage());
                }
            }
            reload.run();
            if (onChange != null) {
                onChange.run();
            }
            if (ok > 1) {
                info(ok == picked.size() ? "已恢复 " + ok + " 条任务"
                        : "已恢复 " + ok + " 条，另有 " + (picked.size() - ok)
                                + " 条已经不在回收站里了");
            }
        });

        Button purge = new Button("彻底删除");
        purge.getStyleClass().add("btn-danger");
        purge.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        purge.setOnAction(e -> {
            List<Model.DeletedTask> picked = new ArrayList<>(table.getSelectionModel().getSelectedItems());
            if (picked.isEmpty()) {
                info("请先选择要彻底删除的任务（Ctrl / Shift 可多选）");
                return;
            }
            String head = picked.size() == 1
                    ? "确定彻底删除任务「" + picked.get(0).title() + "」？\n\n"
                    : "确定彻底删除选中的 " + picked.size() + " 条任务？\n\n";
            boolean ok = confirm(head
                    + "将永久删除这些任务及其状态流转、提交轮次与问题记录，并删除附件文件，"
                    + "此操作不可恢复。\n经验备忘会保留，但解除与任务的关联。");
            if (!ok) {
                return;
            }
            int done = 0;
            for (Model.DeletedTask t : picked) {
                try {
                    svc.permanentDeleteTask(t.id());
                    done++;
                } catch (Exception ex) {
                    error("「" + t.title() + "」彻底删除失败：" + ex.getMessage());
                }
            }
            reload.run();
            if (onChange != null) {
                onChange.run();
            }
            if (done > 1) {
                info("已彻底删除 " + done + " 条任务");
            }
        });

        // 双击直接恢复
        table.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.DeletedTask> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    restore.fire();
                }
            });
            return row;
        });

        javafx.scene.layout.HBox top = new javafx.scene.layout.HBox(8, kw, search, count);
        top.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        javafx.scene.layout.HBox actions = new javafx.scene.layout.HBox(8, restore, purge);
        actions.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        javafx.scene.layout.VBox taskBox = new javafx.scene.layout.VBox(10, top, table, actions);
        javafx.scene.control.Label keepHint = new javafx.scene.control.Label(
                "保留期只做提醒，不会自动删数据：超期的条目仍可恢复；确认不要的用「彻底删除」，"
                        + "也可以在「数据体检」里一键清理。");
        keepHint.getStyleClass().add("muted");
        keepHint.setWrapText(true);
        taskBox.getChildren().add(keepHint);
        taskBox.setPadding(new Insets(6));

        // ---- 已归档任务组页签 ----
        javafx.scene.control.TableView<Model.Folder> folderTable =
                new javafx.scene.control.TableView<>();
        folderTable.setFixedCellSize(34);
        javafx.scene.control.TableColumn<Model.Folder, String> fcName =
                new javafx.scene.control.TableColumn<>("任务组名称");
        fcName.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().name()));
        fcName.setPrefWidth(260);
        javafx.scene.control.TableColumn<Model.Folder, String> fcReq =
                new javafx.scene.control.TableColumn<>("发布人");
        fcReq.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(blank(d.getValue().requester())));
        fcReq.setPrefWidth(90);
        javafx.scene.control.TableColumn<Model.Folder, String> fcTime =
                new javafx.scene.control.TableColumn<>("计划时间");
        fcTime.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(blank(d.getValue().scheduledAt())));
        fcTime.setPrefWidth(120);
        javafx.scene.control.TableColumn<Model.Folder, Number> fcCount =
                new javafx.scene.control.TableColumn<>("未完成任务");
        fcCount.setCellValueFactory(d -> new javafx.beans.property.SimpleIntegerProperty(d.getValue().openCount()));
        fcCount.setPrefWidth(90);
        folderTable.getColumns().addAll(List.of(fcName, fcReq, fcTime, fcCount));
        folderTable.setPrefHeight(340);
        folderTable.setColumnResizePolicy(
                javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        Runnable reloadFolders = () ->
                folderTable.getItems().setAll(svc.archivedFolders());
        Button restoreFolder = new Button("恢复选中任务组");
        restoreFolder.getStyleClass().add("btn-ghost");
        restoreFolder.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        restoreFolder.setOnAction(e -> {
            Model.Folder f = folderTable.getSelectionModel().getSelectedItem();
            if (f == null) {
                info("请先选择要恢复的任务组");
                return;
            }
            try {
                svc.restoreFolder(f.id());
                reloadFolders.run();
                if (onChange != null) {
                    onChange.run();
                }
            } catch (Exception ex) {
                error("恢复失败：" + ex.getMessage());
            }
        });
        folderTable.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.Folder> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    restoreFolder.fire();
                }
            });
            return row;
        });
        Button purgeFolder = new Button("彻底删除");
        purgeFolder.getStyleClass().add("btn-danger");
        purgeFolder.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        purgeFolder.setOnAction(e -> {
            Model.Folder f = folderTable.getSelectionModel().getSelectedItem();
            if (f == null) {
                info("请先选择要彻底删除的任务组");
                return;
            }
            boolean ok = confirm("确定彻底删除任务组「" + f.name() + "」？\n\n"
                    + "该组的附件文件会被删除，任务组记录不可恢复。\n"
                    + "仅允许删除没有未完成任务的空组；已在回收站的任务和经验备忘不会被删除，"
                    + "但会解除与该任务组的关联（变为未分组）。");
            if (!ok) {
                return;
            }
            try {
                svc.permanentDeleteFolder(f.id());
                reloadFolders.run();
                if (onChange != null) {
                    onChange.run();
                }
            } catch (Exception ex) {
                error("彻底删除失败：" + ex.getMessage());
            }
        });
        Label folderHint = mutedLabel("任务组删除为归档，任务仍保留；这里可恢复。彻底删除前需先移走或删除组内未删除任务。");
        folderHint.setWrapText(true);
        javafx.scene.layout.HBox folderActions =
                new javafx.scene.layout.HBox(8, restoreFolder, purgeFolder);
        javafx.scene.layout.VBox folderBox = new javafx.scene.layout.VBox(
                10, folderTable, folderActions, folderHint);
        folderBox.setPadding(new Insets(6));

        javafx.scene.control.TabPane tabs = new javafx.scene.control.TabPane(
                new javafx.scene.control.Tab("已删除任务", taskBox),
                new javafx.scene.control.Tab("已删除任务组", folderBox));
        tabs.getStyleClass().add("flat-tabs");
        tabs.setTabClosingPolicy(javafx.scene.control.TabPane.TabClosingPolicy.UNAVAILABLE);

        dialog.getDialogPane().setContent(tabs);
        dialog.getDialogPane().setPrefWidth(780);
        reload.run();
        reloadFolders.run();
        // 自动化预览：可选切到“已删除任务组”页签后截图
        if ("folders".equals(System.getProperty("taskflow.preview.recycle.tab"))) {
            tabs.getSelectionModel().select(1);
        }
        String shot = System.getProperty("taskflow.screenshot.recycle");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    /**
     * 全局搜索：一条关键字同时搜任务和任务组，双击结果直接打开对应记录。
     * 和列表上的「任务名称」筛选不同，这里不受当前筛选状态影响，用来“记得有这件事但找不到在哪”。
     */
    public static void globalSearch(TaskService svc, String keyword,
                                    java.util.function.Consumer<Model.Task> onTask,
                                    java.util.function.Consumer<Model.Folder> onFolder) {
        Dialog<Void> dialog = attach(new Dialog<>());
        dialog.setTitle("搜索");
        dialog.setHeaderText("一个关键字同时搜任务和任务组；双击结果直接打开。");
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        TextField kw = new TextField(keyword == null ? "" : keyword);
        kw.setPromptText("标题 / 描述 / 负责人 / 发布人 / 地点 / 任务组 / 附件名");
        kw.setPrefWidth(340);
        Button go = new Button("搜索");
        go.getStyleClass().add("btn-primary");
        go.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        Label count = new Label();
        count.getStyleClass().add("muted");

        // ---- 任务结果 ----
        javafx.scene.control.TableView<Model.Task> tasks = new javafx.scene.control.TableView<>();
        tasks.setFixedCellSize(32);
        tasks.setColumnResizePolicy(
                javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        javafx.scene.control.TableColumn<Model.Task, String> tTitle =
                new javafx.scene.control.TableColumn<>("任务名称");
        tTitle.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().title()));
        tTitle.setPrefWidth(230);
        javafx.scene.control.TableColumn<Model.Task, String> tFolder =
                new javafx.scene.control.TableColumn<>("任务组");
        tFolder.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                blank(d.getValue().folderName())));
        tFolder.setPrefWidth(140);
        javafx.scene.control.TableColumn<Model.Task, String> tStatus =
                new javafx.scene.control.TableColumn<>("状态");
        tStatus.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                svc.statusName(d.getValue().status())));
        tStatus.setPrefWidth(80);
        javafx.scene.control.TableColumn<Model.Task, String> tOwner =
                new javafx.scene.control.TableColumn<>("负责人");
        tOwner.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                blank(d.getValue().owner())));
        tOwner.setPrefWidth(80);
        javafx.scene.control.TableColumn<Model.Task, String> tPlan =
                new javafx.scene.control.TableColumn<>("计划完成");
        tPlan.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                blank(d.getValue().planEnd())));
        tPlan.setPrefWidth(100);
        tasks.getColumns().addAll(List.of(tTitle, tFolder, tStatus, tOwner, tPlan));
        tasks.setPrefHeight(240);

        // ---- 任务组结果 ----
        javafx.scene.control.TableView<Model.Folder> folders = new javafx.scene.control.TableView<>();
        folders.setFixedCellSize(32);
        folders.setColumnResizePolicy(
                javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        javafx.scene.control.TableColumn<Model.Folder, String> fName =
                new javafx.scene.control.TableColumn<>("任务组名称");
        fName.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().name()));
        fName.setPrefWidth(230);
        javafx.scene.control.TableColumn<Model.Folder, String> fStage =
                new javafx.scene.control.TableColumn<>("状态");
        fStage.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                svc.stageName(d.getValue().stage())));
        fStage.setPrefWidth(80);
        javafx.scene.control.TableColumn<Model.Folder, String> fOwner =
                new javafx.scene.control.TableColumn<>("负责人");
        fOwner.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                blank(d.getValue().owner())));
        fOwner.setPrefWidth(80);
        javafx.scene.control.TableColumn<Model.Folder, String> fCount =
                new javafx.scene.control.TableColumn<>("任务");
        fCount.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                d.getValue().taskCount() + " / 未完成 " + d.getValue().openCount()));
        fCount.setPrefWidth(140);
        folders.getColumns().addAll(List.of(fName, fStage, fOwner, fCount));
        folders.setPrefHeight(160);

        tasks.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.Task> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    dialog.close();
                    if (onTask != null) {
                        onTask.accept(row.getItem());
                    }
                }
            });
            return row;
        });
        folders.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.Folder> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    dialog.close();
                    if (onFolder != null) {
                        onFolder.accept(row.getItem());
                    }
                }
            });
            return row;
        });

        Runnable run = () -> {
            String key = kw.getText() == null ? "" : kw.getText().trim();
            if (key.isEmpty()) {
                tasks.getItems().clear();
                folders.getItems().clear();
                count.setText("输入关键字开始搜索");
                return;
            }
            TaskService.Hits hits = svc.search(key);
            tasks.getItems().setAll(hits.tasks());
            folders.getItems().setAll(hits.folders());
            count.setText(hits.empty()
                    ? "没有匹配「" + key + "」的记录"
                    : "任务 " + hits.tasks().size() + " 条 · 任务组 " + hits.folders().size() + " 条");
        };
        go.setOnAction(e -> run.run());
        kw.setOnAction(e -> run.run());

        Label tHead = new Label("任务");
        tHead.getStyleClass().add("card-title");
        Label fHead = new Label("任务组");
        fHead.getStyleClass().add("card-title");
        javafx.scene.layout.HBox top =
                new javafx.scene.layout.HBox(8, kw, go, count);
        top.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(
                8, top, tHead, tasks, fHead, folders);
        box.setPadding(new Insets(6));
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().setPrefWidth(760);

        run.run();
        String shot = System.getProperty("taskflow.screenshot.search");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    /**
     * 今日待办：逾期 + 今天到期 + 明天到期，按“先逾期、再今天、最后明天”的顺序排。
     * 台账每天开工前看这一张就够，不用自己去挑日期再拼条件。
     */
    public static void todayFocus(TaskService svc,
                                  java.util.function.Consumer<Model.Task> onOpen) {
        Dialog<Void> dialog = attach(new Dialog<>());
        dialog.setTitle("今日待办");
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate tomorrow = today.plusDays(1);
        // 本周日：今日待办顺带把“这周还要交的”一起列出来，省得再开一个页面
        java.time.LocalDate weekEnd = today.plusDays(7 - today.getDayOfWeek().getValue());

        java.util.List<Model.Task> all = svc.tasks(TaskDao.Filter.all());
        java.util.List<Model.Task> late = new java.util.ArrayList<>();
        java.util.List<Model.Task> dueToday = new java.util.ArrayList<>();
        java.util.List<Model.Task> dueWeek = new java.util.ArrayList<>();
        for (Model.Task t : all) {
            if ("DONE".equals(t.status()) || "CANCELED".equals(t.status())) {
                continue;
            }
            String d = t.planEnd() == null ? "" : t.planEnd().trim();
            if (d.length() < 10) {
                continue;
            }
            java.time.LocalDate pd;
            try {
                pd = java.time.LocalDate.parse(d.substring(0, 10));
            } catch (RuntimeException e) {
                continue;
            }
            if (pd.isBefore(today)) {
                late.add(t);
            } else if (pd.isEqual(today)) {
                dueToday.add(t);
            } else if (!pd.isAfter(weekEnd)) {
                dueWeek.add(t);
            }
        }
        // 逾期久的排前面：欠得越久越该先补
        late.sort(java.util.Comparator.comparing(
                (Model.Task t) -> t.planEnd() == null ? "" : t.planEnd()));
        java.util.List<Model.Task> rows = new java.util.ArrayList<>(late);
        rows.addAll(dueToday);
        rows.addAll(dueWeek);

        // 只报事实不预测：本周要交的这批里，有多少条还停在待开始
        int notStarted = 0;
        for (Model.Task t : dueWeek) {
            if ("TODO".equals(t.status())) {
                notStarted++;
            }
        }
        dialog.setHeaderText("逾期 " + late.size() + " 条 · 今天到期 " + dueToday.size()
                + " 条 · 本周还要交 " + dueWeek.size() + " 条（到 " + weekEnd + "）"
                + (notStarted > 0 ? "，其中 " + notStarted + " 条还没开始" : "")
                + "。双击任意一行打开详情。");

        javafx.scene.control.TableView<Model.Task> table = new javafx.scene.control.TableView<>();
        table.setFixedCellSize(32);
        table.setColumnResizePolicy(
                javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        javafx.scene.control.TableColumn<Model.Task, String> cFlag =
                new javafx.scene.control.TableColumn<>("提醒");
        cFlag.setCellValueFactory(d -> {
            Model.Task t = d.getValue();
            String d2 = t.planEnd() == null ? "" : t.planEnd().trim();
            String tag = "本周到期";
            try {
                java.time.LocalDate pd = java.time.LocalDate.parse(d2.substring(0, 10));
                if (pd.isBefore(today)) {
                    tag = "逾期 " + java.time.temporal.ChronoUnit.DAYS.between(pd, today) + " 天";
                } else if (pd.isEqual(today)) {
                    tag = "今天到期";
                } else if (pd.isEqual(tomorrow)) {
                    tag = "明天到期";
                } else if (pd.isAfter(tomorrow)) {
                    tag = "本周 " + java.time.temporal.ChronoUnit.DAYS.between(today, pd) + " 天";
                }
            } catch (RuntimeException ignore) {
                tag = "-";
            }
            return new javafx.beans.property.SimpleStringProperty(tag);
        });
        cFlag.setPrefWidth(96);
        cFlag.setCellFactory(c -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                if (empty || v == null) {
                    setStyle("");
                } else if (v.startsWith("逾期")) {
                    setStyle("-fx-text-fill: " + Theme.ink("#d92d20") + "; -fx-font-weight: bold; -fx-font-size: 11.5px;");
                } else if (v.startsWith("今天")) {
                    setStyle("-fx-text-fill: " + Theme.ink("#a45c00") + "; -fx-font-weight: bold; -fx-font-size: 11.5px;");
                } else if (v.startsWith("本周")) {
                    setStyle("-fx-text-fill: " + Theme.ink("#2F6FED") + "; -fx-font-size: 11.5px;");
                } else {
                    setStyle("-fx-text-fill: " + Theme.ink("#5b6472") + "; -fx-font-size: 11.5px;");
                }
            }
        });
        javafx.scene.control.TableColumn<Model.Task, String> cTitle =
                new javafx.scene.control.TableColumn<>("任务名称");
        cTitle.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(d.getValue().title()));
        cTitle.setPrefWidth(250);
        javafx.scene.control.TableColumn<Model.Task, String> cFolder =
                new javafx.scene.control.TableColumn<>("任务组");
        cFolder.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                blank(d.getValue().folderName())));
        cFolder.setPrefWidth(150);
        javafx.scene.control.TableColumn<Model.Task, String> cOwner =
                new javafx.scene.control.TableColumn<>("负责人");
        cOwner.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                blank(d.getValue().owner())));
        cOwner.setPrefWidth(80);
        javafx.scene.control.TableColumn<Model.Task, String> cPri =
                new javafx.scene.control.TableColumn<>("优先级");
        cPri.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                svc.dictName(TaskService.DICT_PRIORITY, d.getValue().priority(),
                        d.getValue().priority())));
        cPri.setPrefWidth(70);
        javafx.scene.control.TableColumn<Model.Task, String> cStatus =
                new javafx.scene.control.TableColumn<>("状态");
        cStatus.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                svc.statusName(d.getValue().status())));
        cStatus.setPrefWidth(80);
        table.getColumns().addAll(List.of(cFlag, cTitle, cFolder, cOwner, cPri, cStatus));
        table.setPrefHeight(340);
        table.setPlaceholder(new Label("今天没有到期任务，踏实干活或者提前做点明天的 😀"));
        table.getItems().setAll(rows);
        table.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.Task> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    dialog.close();
                    if (onOpen != null) {
                        onOpen.accept(row.getItem());
                    }
                }
            });
            return row;
        });

        // 25 行以上时，“本周还不急的那几条”会挤占视线，给个只看紧急的开关
        javafx.scene.control.CheckBox urgentOnly =
                new javafx.scene.control.CheckBox("只看逾期和今天到期");
        java.util.List<Model.Task> urgent = new java.util.ArrayList<>(late);
        urgent.addAll(dueToday);
        javafx.collections.ObservableList<Model.Task> allRows =
                javafx.collections.FXCollections.observableArrayList(rows);
        javafx.collections.ObservableList<Model.Task> urgentRows =
                javafx.collections.FXCollections.observableArrayList(urgent);
        table.setItems(allRows);
        urgentOnly.selectedProperty().addListener((o, a, b) ->
                table.setItems(b ? urgentRows : allRows));
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8, urgentOnly, table);
        javafx.scene.layout.VBox.setVgrow(table, javafx.scene.layout.Priority.ALWAYS);
        // 多了一行开关，表格必须自己占住高度，否则表头会被挤成半行
        table.setPrefHeight(460);
        table.setMinHeight(320);

        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(720);

        String shot = System.getProperty("taskflow.screenshot.today");
        if (shot != null && !shot.isBlank()) {
            dialog.show();
            // 拍照模式滚到本周那一段，否则截到的永远只有逾期
            if (!rows.isEmpty()) {
                table.scrollTo(rows.size() - 1);
            }
            Screenshot.capture(dialog.getDialogPane().getScene(), shot, true);
            return;
        }
        dialog.showAndWait();
    }

    // ================= 周报 =================

    /**
     * 本周周报：写周报时最难凑的就是“这周干了啥、下周要干啥”，
     * 直接从流转记录里取本周 DONE 的时间点，比看 updatedAt 准。
     */
    public static void weeklyReport(com.taskflow.service.TaskService svc) {
        report(svc, ReportKind.WEEKLY);
    }

    /** 报表口径：日报 / 周报 / 月报 / 季报 / 半年报 / 年报。 */
    public enum ReportKind {
        DAILY("日报", "今日", "明日"),
        WEEKLY("周报", "本周", "下周"),
        MONTHLY("月报", "本月", "下月"),
        QUARTERLY("季报", "本季度", "下季度"),
        HALF_YEAR("半年报", "本半年", "下个半年"),
        YEARLY("年报", "本年", "明年");

        public final String title;
        public final String thisName;
        public final String nextName;

        ReportKind(String title, String thisName, String nextName) {
            this.title = title;
            this.thisName = thisName;
            this.nextName = nextName;
        }
    }

    /** 生成本期报表：完成、状态推进、新增、进行中、风险、下期计划、整体。 */
    public static void report(com.taskflow.service.TaskService svc, ReportKind kind) {
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate monday;
        java.time.LocalDate sunday;
        java.time.LocalDate nextMon;
        java.time.LocalDate nextSun;
        switch (kind) {
            case DAILY -> {
                monday = today;
                sunday = today;
                nextMon = today.plusDays(1);
                nextSun = nextMon;
            }
            case WEEKLY -> {
                monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(
                        java.time.DayOfWeek.MONDAY));
                sunday = monday.plusDays(6);
                nextMon = sunday.plusDays(1);
                nextSun = nextMon.plusDays(6);
            }
            case MONTHLY -> {
                monday = today.withDayOfMonth(1);
                sunday = today.withDayOfMonth(today.lengthOfMonth());
                nextMon = sunday.plusDays(1);
                nextSun = nextMon.withDayOfMonth(nextMon.lengthOfMonth());
            }
            case QUARTERLY -> {
                int qStart = (today.getMonthValue() - 1) / 3 * 3 + 1;
                monday = java.time.LocalDate.of(today.getYear(), qStart, 1);
                sunday = monday.plusMonths(3).minusDays(1);
                nextMon = sunday.plusDays(1);
                nextSun = nextMon.plusMonths(3).minusDays(1);
            }
            case HALF_YEAR -> {
                boolean firstHalf = today.getMonthValue() <= 6;
                monday = java.time.LocalDate.of(today.getYear(), firstHalf ? 1 : 7, 1);
                sunday = monday.plusMonths(6).minusDays(1);
                nextMon = sunday.plusDays(1);
                nextSun = nextMon.plusMonths(6).minusDays(1);
            }
            default -> {
                monday = java.time.LocalDate.of(today.getYear(), 1, 1);
                sunday = java.time.LocalDate.of(today.getYear(), 12, 31);
                nextMon = sunday.plusDays(1);
                nextSun = java.time.LocalDate.of(today.getYear() + 1, 12, 31);
            }
        }

        java.util.List<com.taskflow.core.Model.Task> all = svc.tasks("");
        java.util.List<String> doneLines = new java.util.ArrayList<>();
        java.util.List<com.taskflow.core.Model.Task> doing = new java.util.ArrayList<>();
        java.util.List<com.taskflow.core.Model.Task> late = new java.util.ArrayList<>();
        java.util.List<com.taskflow.core.Model.Task> nextWeek = new java.util.ArrayList<>();
        int doneTotal = 0;
        int openTotal = 0;
        // 本期“往前动过”的：除完成外的每一次状态变化都算一次变化，但要按主流程顺序分方向 ——
        // 待验收 → 修复中 是回退，不该和 开发中 → 提测 一起记成“推进”。
        java.util.Map<Long, Integer> moves = new java.util.LinkedHashMap<>();
        java.util.Map<Long, Integer> backs = new java.util.LinkedHashMap<>();
        java.util.Map<Long, String> moveState = new java.util.HashMap<>();
        java.util.Map<Long, String> moveTitle = new java.util.HashMap<>();
        java.util.List<String> newLines = new java.util.ArrayList<>();

        for (com.taskflow.core.Model.Task t : all) {
            boolean done = com.taskflow.core.Statuses.DONE.equals(t.status());
            boolean canceled = com.taskflow.core.Statuses.CANCELED.equals(t.status());
            if (canceled) {
                continue;
            }
            java.time.LocalDate created = parseDate(t.createdAt());
            if (created != null && !created.isBefore(monday) && !created.isAfter(sunday)) {
                newLines.add("· " + groupOf(t) + t.title());
            }
            int mv = 0;
            int bk = 0;
            String lastTo = null;
            for (com.taskflow.core.Model.StatusLog lg : svc.history(t.id())) {
                if (lg.occurredAt() == null || lg.occurredAt().length() < 10) {
                    continue;
                }
                java.time.LocalDate d = parseDate(lg.occurredAt().substring(0, 10));
                if (d == null || d.isBefore(monday) || d.isAfter(sunday)) {
                    continue;
                }
                if (com.taskflow.core.Statuses.DONE.equals(lg.toStatus())) {
                    continue; // 完成单独在第一节列
                }
                if (lg.toStatus() != null && lg.toStatus().equals(lg.fromStatus())) {
                    continue;
                }
                if (com.taskflow.core.Statuses.rank(lg.fromStatus()) < 0
                        || com.taskflow.core.Statuses.rank(lg.toStatus()) < 0) {
                    continue; // 阻塞、取消这类旁支状态不计入推进/回退
                }
                if (com.taskflow.core.Statuses.isBackward(lg.fromStatus(), lg.toStatus())) {
                    bk++;
                } else {
                    mv++;
                    lastTo = lg.toStatus();
                }
            }
            if (mv > 0) {
                moves.put(t.id(), mv);
                moveState.put(t.id(), lastTo);
                moveTitle.put(t.id(), groupOf(t) + t.title());
            }
            if (bk > 0) {
                backs.put(t.id(), bk);
                moveTitle.putIfAbsent(t.id(), groupOf(t) + t.title());
            }
            if (done) {
                doneTotal++;
                // 本周完成的判定：状态日志里有一条 to=DONE 且时间落在本周
                String at = doneAt(svc, t.id());
                if (at != null && at.length() >= 10) {
                    java.time.LocalDate d = parseDate(at.substring(0, 10));
                    if (d != null && !d.isBefore(monday) && !d.isAfter(sunday)) {
                        doneLines.add("· " + groupOf(t) + t.title()
                                + (isBlankText(t.owner()) ? "" : "（" + t.owner() + "）"));
                    }
                }
                continue;
            }
            openTotal++;
            java.time.LocalDate pe = parseDate(t.planEnd());
            if (pe != null && pe.isBefore(java.time.LocalDate.now())) {
                late.add(t);
            } else if (pe != null && !pe.isBefore(nextMon) && !pe.isAfter(nextSun)) {
                nextWeek.add(t);
            } else {
                doing.add(t);
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append(kind.title).append("（").append(monday).append(" ~ ").append(sunday).append("）\n\n");
        sb.append("一、").append(kind.thisName).append("完成 ").append(doneLines.size()).append(" 条\n");
        if (doneLines.isEmpty()) {
            sb.append("· ").append(kind.thisName).append("没有标记完成的任务\n");
        } else {
            for (String s : doneLines) {
                sb.append(s).append('\n');
            }
        }
        // 推进按次数排序，次数多的排前面；同次数按标题稳定排序
        java.util.List<Long> moveIds = new java.util.ArrayList<>(moves.keySet());
        moveIds.sort((a, b) -> {
            int c = Integer.compare(moves.get(b), moves.get(a));
            return c != 0 ? c : moveTitle.get(a).compareTo(moveTitle.get(b));
        });
        int moveEvents = 0;
        for (int n : moves.values()) {
            moveEvents += n;
        }
        int backEvents = 0;
        for (int n : backs.values()) {
            backEvents += n;
        }
        java.util.Set<Long> touched = new java.util.TreeSet<>(moves.keySet());
        touched.addAll(backs.keySet());
        sb.append('\n').append("二、").append(kind.thisName).append("状态推进 ").append(moveEvents)
                .append(" 次");
        if (backEvents > 0) {
            sb.append("，回退 ").append(backEvents).append(" 次");
        }
        sb.append("，涉及 ").append(touched.size()).append(" 条任务\n");
        if (touched.isEmpty()) {
            sb.append("· ").append(kind.thisName).append("没有状态变化（提交、返工、待确认等都算推进）\n");
        } else {
            int shown = 0;
            for (Long id : moveIds) {
                if (shown++ >= 12) {
                    sb.append("· …… 另有 ").append(moveIds.size() - 12).append(" 条\n");
                    break;
                }
                sb.append("· ").append(moveTitle.get(id)).append("（").append(moves.get(id)).append(" 次");
                Integer back = backs.get(id);
                if (back != null && back > 0) {
                    sb.append("，回退 ").append(back).append(" 次");
                }
                String st = moveState.get(id);
                if (st != null && !st.isBlank()) {
                    sb.append("，现为 ").append(svc.statusName(st));
                }
                sb.append("）\n");
            }
            // 只有回退、没有推进的（比如一直在返工），上面循环不会列出来，单独补一段
            java.util.List<Long> onlyBack = new java.util.ArrayList<>();
            for (Long id : backs.keySet()) {
                if (!moves.containsKey(id)) {
                    onlyBack.add(id);
                }
            }
            onlyBack.sort((a, b) -> Integer.compare(backs.get(b), backs.get(a)));
            for (Long id : onlyBack) {
                sb.append("· ").append(moveTitle.get(id)).append("（只回退 ").append(backs.get(id))
                        .append(" 次，没有向前推进）\n");
            }
        }
        sb.append('\n').append("三、").append(kind.thisName).append("新增任务 ").append(newLines.size()).append(" 条\n");
        if (newLines.isEmpty()) {
            sb.append("· ").append(kind.thisName).append("没有新任务\n");
        } else {
            for (int i = 0; i < newLines.size() && i < 12; i++) {
                sb.append(newLines.get(i)).append('\n');
            }
            if (newLines.size() > 12) {
                sb.append("· …… 另有 ").append(newLines.size() - 12).append(" 条\n");
            }
        }
        sb.append('\n').append("四、进行中 ").append(doing.size()).append(" 条\n");
        appendBrief(sb, doing, 12);
        sb.append('\n').append("五、风险 / 逾期 ").append(late.size()).append(" 条\n");
        if (late.isEmpty()) {
            sb.append("· 没有逾期任务\n");
        } else {
            late.sort(java.util.Comparator.comparing(t -> t.planEnd() == null ? "" : t.planEnd()));
            appendBrief(sb, late, 12);
        }
        sb.append('\n').append("六、").append(kind.nextName).append("计划（").append(nextMon)
                .append(" ~ ").append(nextSun).append("）")
                .append(nextWeek.size()).append(" 条\n");
        appendBrief(sb, nextWeek, 12);
        sb.append('\n').append("七、整体\n");
        int denom = doneTotal + openTotal;
        int pct = denom == 0 ? 0 : (int) Math.round(doneTotal * 100.0 / denom);
        sb.append("· 任务合计 ").append(denom).append(" 条，已完成 ").append(doneTotal)
                .append(" 条（").append(pct).append("%），未完成 ").append(openTotal).append(" 条\n");
        sb.append("· 逾期 ").append(late.size()).append(" 条，今日到期 ").append(svc.dueTodayCount()).append(" 条\n");
        if (doneLines.size() > 3 && !nextWeek.isEmpty()) {
            sb.append("· 节奏正常：").append(kind.thisName).append("收口 ").append(doneLines.size())
                    .append(" 条，").append(kind.nextName).append("手上 ").append(nextWeek.size()).append(" 条\n");
        }

        javafx.scene.control.TextArea area = new javafx.scene.control.TextArea(sb.toString());
        area.setPrefRowCount(20);
        area.setPrefColumnCount(64);
        area.setWrapText(true);
        area.setStyle("-fx-font-family: 'Microsoft YaHei'; -fx-font-size: 12px;");

        Dialog<ButtonType> d = new Dialog<>();
        d.initOwner(frontWindow());
        d.setTitle(kind.title + " · " + monday + " ~ " + sunday);
        d.setHeaderText("可直接复制到日报 / 周会 / 月会里");
        d.getDialogPane().setContent(area);
        ButtonType copyType = new ButtonType("复制到剪贴板", ButtonBar.ButtonData.LEFT);
        d.getDialogPane().getButtonTypes().addAll(copyType, ButtonType.CLOSE);
        Button copy = (Button) d.getDialogPane().lookupButton(copyType);
        copy.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            javafx.scene.input.ClipboardContent c = new javafx.scene.input.ClipboardContent();
            c.putString(area.getText());
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(c);
            copy.setText("已复制 ✓");
        });
        String shot = System.getProperty("taskflow.screenshot.weekly");
        if (shot != null && !shot.isBlank()) {
            d.show();
            Screenshot.capture(d.getDialogPane().getScene(), shot, true);
            return;
        }
        d.showAndWait();
    }

    private static void appendBrief(StringBuilder sb, java.util.List<com.taskflow.core.Model.Task> list, int max) {
        if (list.isEmpty()) {
            sb.append("· 无\n");
            return;
        }
        int n = Math.min(max, list.size());
        for (int i = 0; i < n; i++) {
            com.taskflow.core.Model.Task t = list.get(i);
            sb.append("· ").append(groupOf(t)).append(t.title())
                    .append(t.planEnd() == null || t.planEnd().isBlank() ? "" : "（计划 " + t.planEnd() + "）")
                    .append('\n');
        }
        if (list.size() > n) {
            sb.append("· 还有 ").append(list.size() - n).append(" 条\n");
        }
    }

    private static String groupOf(com.taskflow.core.Model.Task t) {
        return isBlankText(t.folderName()) ? "" : "[" + t.folderName() + "] ";
    }

    /** 取这条任务最近一次“变成已完成”的时间（日志按 id 倒序，取第一条即可）。 */
    private static String doneAt(com.taskflow.service.TaskService svc, long taskId) {
        for (com.taskflow.core.Model.StatusLog log : svc.history(taskId)) {
            if (com.taskflow.core.Statuses.DONE.equals(log.toStatus())) {
                return log.occurredAt();
            }
        }
        return null;
    }

    private static boolean isBlankText(String s) {
        return s == null || s.isBlank();
    }

    private static java.time.LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        try {
            return java.time.LocalDate.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    // ================= 数据体检 =================

    /**
     * 数据体检：单机台账放久了必然攒下“空任务组、无负责人、回收站僵尸、附件膨胀”，
     * 这些不影响用，但会让统计失真、备份变大。集中列出来，能一键处理的就给按钮。
     */
    public static void healthCheck(com.taskflow.service.TaskService svc, Runnable onChanged) {
        healthCheck(svc, 30, onChanged);
    }

    /** keepDays：回收站保留天数，来自设置→行为（默认 30）。 */
    public static void healthCheck(com.taskflow.service.TaskService svc, int keepDays, Runnable onChanged) {
        int keep = keepDays <= 0 ? 30 : keepDays;
        java.util.List<com.taskflow.core.Model.Folder> empty = new java.util.ArrayList<>();
        for (com.taskflow.core.Model.Folder f : svc.folders()) {
            if (f.taskCount() == 0) {
                empty.add(f);
            }
        }
        java.util.List<com.taskflow.core.Model.Task> noOwner = new java.util.ArrayList<>();
        java.util.List<com.taskflow.core.Model.Task> noPlan = new java.util.ArrayList<>();
        for (com.taskflow.core.Model.Task t : svc.tasks("")) {
            if (isBlankText(t.owner())) {
                noOwner.add(t);
            }
            if (isBlankText(t.planEnd()) && !com.taskflow.core.Statuses.DONE.equals(t.status())) {
                noPlan.add(t);
            }
        }
        java.time.LocalDate limit = java.time.LocalDate.now().minusDays(keep);
        java.util.List<com.taskflow.core.Model.DeletedTask> old = new java.util.ArrayList<>();
        for (com.taskflow.core.Model.DeletedTask dt : svc.deletedTasks("")) {
            java.time.LocalDate d = parseDate(dt.deletedAt());
            if (d != null && d.isBefore(limit)) {
                old.add(dt);
            }
        }
        long attachBytes = dirSize(svc.attachmentsDir());
        long backupBytes = dirSize(svc.backupDir());

        javafx.scene.control.TableView<String[]> tv = new javafx.scene.control.TableView<>();
        tv.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        tv.setFixedCellSize(30);
        tv.setPrefHeight(220);
        String[] heads = {"检查项", "数量 / 占用", "说明"};
        for (int i = 0; i < heads.length; i++) {
            final int idx = i;
            javafx.scene.control.TableColumn<String[], String> col = new javafx.scene.control.TableColumn<>(heads[i]);
            col.setCellValueFactory(cd -> new javafx.beans.property.SimpleStringProperty(cd.getValue()[idx]));
            tv.getColumns().add(col);
        }
        tv.getItems().add(new String[]{"空任务组", String.valueOf(empty.size()),
                "建了组没挂任务，会拉低任务组页的整洁度，可一键归档"});
        tv.getItems().add(new String[]{"未指定负责人的任务", String.valueOf(noOwner.size()),
                "责任人不清的任务最难收口，建议逐个补上"});
        tv.getItems().add(new String[]{"未排计划完成日", String.valueOf(noPlan.size()),
                "没有日期就不会进提醒和统计，等于隐形任务"});
        tv.getItems().add(new String[]{"回收站超过 " + keep + " 天", String.valueOf(old.size()),
                "长期占着附件文件，确认不要了可彻底删除"});
        tv.getItems().add(new String[]{"附件占用", human(attachBytes), "备份会把它一起打包，注意增长"});
        tv.getItems().add(new String[]{"备份占用", human(backupBytes), "已有按容量清理策略，超了会自动删最旧的"});

        javafx.scene.control.Label tip = new javafx.scene.control.Label(
                "说明：这里是只读体检。一键归档 / 彻底删除都是不可逆操作，会先弹确认。");
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);

        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(8, tv, tip);
        box.setPadding(new javafx.geometry.Insets(4, 0, 12, 0));
        tip.setMaxWidth(700);

        Dialog<ButtonType> d = new Dialog<>();
        d.initOwner(frontWindow());
        d.setTitle("数据体检");
        d.setHeaderText("数据健康度：把“不影响用但拖后腿”的数据挑出来");
        d.getDialogPane().setContent(box);
        d.getDialogPane().setPrefWidth(760);
        d.getDialogPane().setPrefHeight(400);

        ButtonType archiveType = new ButtonType("归档空任务组", ButtonBar.ButtonData.LEFT);
        ButtonType purgeType = new ButtonType("彻底删除 30 天前回收站", ButtonBar.ButtonData.LEFT);
        d.getDialogPane().getButtonTypes().addAll(archiveType, purgeType, ButtonType.CLOSE);

        Button archiveBtn = (Button) d.getDialogPane().lookupButton(archiveType);
        archiveBtn.setDisable(empty.isEmpty());
        archiveBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            if (empty.isEmpty()) {
                return;
            }
            if (!confirm("把 " + empty.size() + " 个空任务组归档？归档后可在回收站的任务组页签里恢复。")) {
                return;
            }
            java.util.List<Long> ids = new java.util.ArrayList<>();
            for (com.taskflow.core.Model.Folder f : empty) {
                ids.add(f.id());
            }
            svc.bulkDeleteFolders(ids);
            if (onChanged != null) {
                onChanged.run();
            }
            d.close();
            info("已归档 " + ids.size() + " 个空任务组。");
        });

        Button purgeBtn = (Button) d.getDialogPane().lookupButton(purgeType);
        purgeBtn.setDisable(old.isEmpty());
        purgeBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            if (old.isEmpty()) {
                return;
            }
            if (!confirm("彻底删除 " + old.size() + " 条 30 天前删除的任务？附件文件会一起清掉，无法恢复。")) {
                return;
            }
            for (com.taskflow.core.Model.DeletedTask dt : old) {
                svc.permanentDeleteTask(dt.id());
            }
            if (onChanged != null) {
                onChanged.run();
            }
            d.close();
            info("已彻底删除 " + old.size() + " 条。");
        });

        String shot = System.getProperty("taskflow.screenshot.health");
        if (shot != null && !shot.isBlank()) {
            d.show();
            Screenshot.capture(d.getDialogPane().getScene(), shot, true);
            return;
        }
        d.showAndWait();
    }

    /**
     * 久未更新任务：把「N 天没动过、又没完成」的任务一次列出来。
     *
     * <p>场景很具体：台账用久了，总有一批任务既不推进也不结束，
     * 既不逾期（没填计划日）也不进提醒，只在列表里躺着。
     * 这里给两条出口——要么打开看看当前情况，要么把计划完成日整体顺延。
     */
    public static void staleTasks(com.taskflow.service.TaskService svc, int days,
                                  java.util.function.Consumer<com.taskflow.core.Model.Task> onOpen,
                                  Runnable onChanged) {
        int d = days <= 0 ? 30 : days;
        java.util.List<com.taskflow.core.Model.Task> list = svc.staleTasks(d);

        javafx.scene.control.TableView<com.taskflow.core.Model.Task> tv = new javafx.scene.control.TableView<>();
        tv.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        tv.setFixedCellSize(30);
        tv.setPrefHeight(300);
        String[] heads = {"任务名称", "状态", "负责人", "计划完成", "最后更新"};
        java.util.function.Function<com.taskflow.core.Model.Task, String>[] getters =
                new java.util.function.Function[]{
                        (java.util.function.Function<com.taskflow.core.Model.Task, String>) t -> nz(t.title()),
                        (java.util.function.Function<com.taskflow.core.Model.Task, String>) t -> svc.statusName(t.status()),
                        (java.util.function.Function<com.taskflow.core.Model.Task, String>) t -> nz(t.owner()),
                        (java.util.function.Function<com.taskflow.core.Model.Task, String>) t -> nz(t.planEnd()),
                        (java.util.function.Function<com.taskflow.core.Model.Task, String>) t -> shortDay(t.updatedAt())
                };
        for (int i = 0; i < heads.length; i++) {
            final int idx = i;
            javafx.scene.control.TableColumn<com.taskflow.core.Model.Task, String> col =
                    new javafx.scene.control.TableColumn<>(heads[i]);
            col.setCellValueFactory(cd -> new javafx.beans.property.SimpleStringProperty(
                    getters[idx].apply(cd.getValue())));
            tv.getColumns().add(col);
        }
        tv.getItems().setAll(list);
        tv.setRowFactory(v -> {
            javafx.scene.control.TableRow<com.taskflow.core.Model.Task> row =
                    new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty() && onOpen != null) {
                    onOpen.accept(row.getItem());
                }
            });
            return row;
        });

        javafx.scene.control.Label tip = new javafx.scene.control.Label(list.isEmpty()
                ? ("近 " + d + " 天内所有未完成任务都有更新，没有需要清理的。")
                : ("这 " + list.size() + " 条超过 " + d + " 天没有状态变化。双击可打开详情；"
                + "选中后「顺延 7 天」会把计划完成日整体往后挪。"));
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);
        tip.setMaxWidth(720);

        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(8, tip, tv);
        box.setPadding(new javafx.geometry.Insets(4, 0, 12, 0));

        Dialog<ButtonType> dg = new Dialog<>();
        dg.initOwner(frontWindow());
        dg.setTitle("久未更新的任务");
        dg.setHeaderText("超过 " + d + " 天没人动、又还没结束的任务");
        dg.getDialogPane().setContent(box);
        dg.getDialogPane().setPrefWidth(760);

        ButtonType openType = new ButtonType("打开详情", ButtonBar.ButtonData.LEFT);
        ButtonType shiftType = new ButtonType("顺延 7 天", ButtonBar.ButtonData.LEFT);
        dg.getDialogPane().getButtonTypes().addAll(openType, shiftType, ButtonType.CLOSE);

        Button openBtn = (Button) dg.getDialogPane().lookupButton(openType);
        openBtn.setDisable(list.isEmpty());
        openBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            com.taskflow.core.Model.Task sel = tv.getSelectionModel().getSelectedItem();
            if (sel == null || onOpen == null) {
                return;
            }
            onOpen.accept(sel);
        });

        Button shiftBtn = (Button) dg.getDialogPane().lookupButton(shiftType);
        shiftBtn.setDisable(list.isEmpty());
        shiftBtn.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            java.util.List<com.taskflow.core.Model.Task> targets =
                    new java.util.ArrayList<>(tv.getSelectionModel().getSelectedItems());
            if (targets.isEmpty()) {
                targets.addAll(list);
            }
            java.util.List<Long> ids = new java.util.ArrayList<>();
            int noPlan = 0;
            for (com.taskflow.core.Model.Task t : targets) {
                if (isBlankText(t.planEnd())) {
                    noPlan++;
                } else {
                    ids.add(t.id());
                }
            }
            if (ids.isEmpty()) {
                info("选中的任务都没有计划完成日，先在详情里补个日期才能顺延。");
                return;
            }
            if (!confirm("把 " + ids.size() + " 条任务的计划完成日顺延 7 天？"
                    + (noPlan > 0 ? ("（另有 " + noPlan + " 条没填计划日，会跳过）") : ""))) {
                return;
            }
            int n = svc.postponePlanEnd(ids, 7);
            if (onChanged != null) {
                onChanged.run();
            }
            dg.close();
            info("已顺延 " + n + " 条任务的计划完成日。");
        });

        String shot = System.getProperty("taskflow.screenshot.stale");
        if (shot != null && !shot.isBlank()) {
            dg.show();
            Screenshot.capture(dg.getDialogPane().getScene(), shot, true);
            return;
        }
        dg.showAndWait();
    }

    private static long dirSize(java.nio.file.Path dir) {
        if (dir == null || !java.nio.file.Files.isDirectory(dir)) {
            return 0L;
        }
        try (java.util.stream.Stream<java.nio.file.Path> s = java.nio.file.Files.walk(dir, 3)) {
            return s.filter(java.nio.file.Files::isRegularFile).mapToLong(p -> {
                try {
                    return java.nio.file.Files.size(p);
                } catch (java.io.IOException e) {
                    return 0L;
                }
            }).sum();
        } catch (java.io.IOException e) {
            return 0L;
        }
    }

    private static String human(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
    }
}




