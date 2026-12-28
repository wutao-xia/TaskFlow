package com.taskflow.ui;

import com.taskflow.core.DomainException;
import com.taskflow.core.Model;
import com.taskflow.service.TaskService;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;

/**
 * 设置页：左侧五类字典（项目 / 任务组状态 / 任务状态 / 优先级 / 代码分支），右侧维护表格。
 * 任务状态与优先级受 task 表的 CHECK 约束和状态机限制，只能改名/改色/改排序，不能新增码值。
 */
public final class SettingsPage extends BorderPane {

    private final TaskService svc;
    private final Runnable onChange;

    /** 当前字典索引（0 项目 / 1 任务组状态 / 2 任务状态 / 3 优先级 / 4 类别 / 5 代码分支）。 */
    private int kindIndex = 0;

    private final TableView<Model.DictItem> table = new TableView<>();
    private final Label title = new Label();
    private final Label hint = new Label();
    private final Button addBtn = new Button("+ 新增");

    // 查询条件（名称 / 创建时间区间）：点“查询”或回车才生效
    private final TextField qName = new TextField();
    private final TextField qFrom = new TextField();
    private final TextField qTo = new TextField();

    // 分页
    private final javafx.scene.control.ComboBox<Integer> pageSize = new javafx.scene.control.ComboBox<>();
    private final Label pageInfo = new Label();
    private final Label totalInfo = new Label();
    private final Button prevBtn = new Button("‹ 上一页");
    private final Button nextBtn = new Button("下一页 ›");
    private final java.util.List<Model.DictItem> filtered = new java.util.ArrayList<>();
    private int pageIndex = 0;

    private static final String[] KINDS = {
            TaskService.DICT_PROJECT,
            TaskService.DICT_STAGE,
            TaskService.DICT_TASK_STATUS,
            TaskService.DICT_PRIORITY,
            TaskService.DICT_CATEGORY,
            TaskService.DICT_BRANCH
    };

    private static final String[] LABELS = {"项目", "任务组状态", "任务状态", "优先级", "类别", "标签"};

    /** 流转规则不是字典，单独占设置菜单第 7 项（索引 6）。 */
    public static final int RULE_INDEX = 6;

    /** 备份配置第 8 项（索引 7）。 */
    public static final int BACKUP_INDEX = 7;

    /** 启动与提醒第 9 项（索引 8）：开机自启、到期提醒、桌面组件。 */
    public static final int START_INDEX = 8;

    /** 界面术语第 10 项（索引 9）：把“任务/任务组/类别…”换成各行业自己的说法。 */
    public static final int TERMS_INDEX = 9;

    /** 行为第 11 项（索引 10）：阶段自动同步、我的名字、回收站保留天数。 */
    public static final int BEHAVE_INDEX = 10;

    public static final String KEY_AUTO_STAGE = "behave.autoStage";
    public static final String KEY_ME = "me.name";
    public static final String KEY_KEEP_DAYS = "recycle.keepDays";
    /** 关窗缩到托盘，而不是退出。 */
    public static final String KEY_TRAY = "behave.tray";
    /** 看板每列最多画多少张卡（默认 24）。 */
    public static final String KEY_BOARD_CAP = "board.cap";
    public static final int BOARD_CAP_DEFAULT = 24;
    /** 任务页默认视图：true=看板，false=表格列表。 */
    public static final String KEY_BOARD = "view.board";
    /** 第一次缩托盘的气泡提示，提示过就置 false。 */
    public static final String KEY_TRAY_TIP = "behave.tray.tip";

    /** 术语保存后通知主窗刷新导航和页签文字，由 MainWindow 注入。 */
    public static Runnable afterTermsChanged;
    /** 界面里的「退出 TaskFlow」，由 MainWindow 注入（不依赖托盘右键）。 */
    public static Runnable quitAction;

    private Node termsPane;
    private final java.util.Map<String, TextField> termFields = new java.util.LinkedHashMap<>();

    private Node startPane;
    private UiPrefs prefs;
    private Runnable widgetShow;
    private Runnable widgetHide;

    private Node behavePane;
    private javafx.scene.control.CheckBox bhAutoStage;
    private javafx.scene.control.CheckBox bhTray;
    private TextField bhMe;
    private javafx.scene.control.Spinner<Integer> bhKeep;
    private javafx.scene.control.Spinner<Integer> bhCap;
    /** 看板每列条数改了：主窗要重画看板。 */
    private java.util.function.IntConsumer onBoardCapChange;

    public void setOnBoardCapChange(java.util.function.IntConsumer r) {
        this.onBoardCapChange = r;
    }
    private javafx.scene.control.ComboBox<String> bhTheme;
    private javafx.scene.control.ComboBox<String> bhFont;
    /** 外观变化（主题/字号）后通知主窗：换样式表、重算行高。 */
    private Runnable onAppearanceChange;


    public void setOnAppearanceChange(Runnable r) {
        this.onAppearanceChange = r;
    }

    /** 主窗把自己的偏好对象挂进来，避免两份 Properties 互相覆盖。 */
    public void setPrefs(UiPrefs p) {
        this.prefs = p;
        if (startPane != null) {
            refreshStartPane();
        }
    }

    public void setWidgetActions(Runnable show, Runnable hide) {
        this.widgetShow = show;
        this.widgetHide = hide;
    }

    /** 主窗把登录用的同一份账号对象挂进来：人员名单与个人中心共用它。 */
    public void setAccount(com.taskflow.service.AccountService a) {
        if (a != null) {
            this.accountRef = a;
        }
    }

    private com.taskflow.service.AccountService accountRef;

    /** 个人中心与人员名单都走这个（拿不到就退回 svc 里的那份）。 */
    private com.taskflow.service.AccountService account() {
        if (accountRef != null) {
            return accountRef;
        }
        return svc.account();
    }

    private Node backupPane;
    private TextField bkDirField;
    private javafx.scene.control.CheckBox bkSchedule;
    private TextField bkTimeField;
    private Label bkStat;
    /** 备份记录列表：文件名 / 大小 / 时间，可直接恢复或删除。 */
    private TableView<java.nio.file.Path> bkTable;

    private Node dictPane;
    private final HBox tabs = new HBox();
    private final java.util.List<Button> tabButtons = new java.util.ArrayList<>();

    /** 页内子菜单高亮：只给当前页签加 tab-active。 */
    private void syncTabs() {
        for (int i = 0; i < tabButtons.size(); i++) {
            Button b = tabButtons.get(i);
            boolean on = i == kindIndex;
            if (on && !b.getStyleClass().contains("pill-tab-active")) {
                b.getStyleClass().add("pill-tab-active");
            } else if (!on) {
                b.getStyleClass().remove("pill-tab-active");
            }
        }
        syncTabLabels();
    }

    /** 页签文字跟着术语走：改了“任务组”→“批次”，这里立刻变。 */
    public void syncTabLabels() {
        String[] names = {term("project"), term("stage"), term("task") + term("status"),
                term("priority"), term("category"), term("branch")};
        for (int i = 0; i < names.length && i < tabButtons.size(); i++) {
            tabButtons.get(i).setText(names[i]);
        }
    }

    private String term(String key) {
        return Terms.of(prefs).get(key);
    }
    private Node rulePane;
    private TableView<Model.TransitionRule> ruleTable;
    private final java.util.List<Model.TransitionRule> ruleFiltered = new java.util.ArrayList<>();
    private int rulePageIndex = 0;
    private javafx.scene.control.ComboBox<Integer> rulePageSize;
    private Label rulePageInfo;
    private Label ruleTotalInfo;
    private Button rulePrev;
    private Button ruleNext;
    private TextField rqKeyword;
    private javafx.scene.control.ComboBox<String> rqFrom;
    private javafx.scene.control.ComboBox<String> rqTo;

    public SettingsPage(TaskService svc, Runnable onChange) {
        this.svc = svc;
        this.onChange = onChange;

        title.getStyleClass().add("page-title");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        hint.setMaxWidth(Double.MAX_VALUE);
        hint.setMinWidth(0);

        addBtn.getStyleClass().add("btn-primary");
        addBtn.setOnAction(e -> onAdd());

        HBox head = new HBox(8, title);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(12, 14, 0, 14));

        Label tip = new Label("双击查看详情；右键可查看 / 编辑 / 删除");
        tip.getStyleClass().add("muted");

        // 查询条件一行：名称 / 创建时间区间 + 查询 + 新增
        qName.setPrefWidth(150);
        qName.setMinWidth(110);
        qName.setOnAction(e -> applyDictQuery());
        qFrom.setPromptText("yyyy-MM-dd");
        qFrom.setPrefWidth(104);
        qFrom.setOnAction(e -> applyDictQuery());
        qTo.setPromptText("yyyy-MM-dd");
        qTo.setPrefWidth(104);
        qTo.setOnAction(e -> applyDictQuery());

        Label tilde = new Label("至");
        tilde.getStyleClass().add("field-label");

        Button query = new Button("查询");
        query.getStyleClass().add("btn-primary");
        query.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        query.setOnAction(e -> applyDictQuery());

        Region barSpacer = new Region();
        HBox.setHgrow(barSpacer, Priority.ALWAYS);

        HBox bar = new HBox(6, filterLabel("名称"), qName, filterLabel("创建时间"),
                qFrom, tilde, qTo, barSpacer, query, addBtn);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("filter-bar");

        // 分页条
        pageSize.getItems().addAll(10, 20, 50);
        pageSize.setValue(10);
        pageSize.setPrefWidth(72);
        pageSize.setMinWidth(72);
        pageSize.valueProperty().addListener((o, a, b) -> applyPage(0));

        prevBtn.getStyleClass().add("btn-ghost");
        prevBtn.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        prevBtn.setOnAction(e -> applyPage(pageIndex - 1));
        nextBtn.getStyleClass().add("btn-ghost");
        nextBtn.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        nextBtn.setOnAction(e -> applyPage(pageIndex + 1));

        pageInfo.getStyleClass().add("muted");
        totalInfo.getStyleClass().add("muted");

        Region pagerSpacer = new Region();
        HBox.setHgrow(pagerSpacer, Priority.ALWAYS);

        HBox pager = new HBox(6, new Label("每页"), pageSize, new Label("条"),
                pagerSpacer, prevBtn, pageInfo, nextBtn, totalInfo);
        pager.setAlignment(Pos.CENTER_LEFT);
        pager.getStyleClass().add("foot-bar");

        VBox right = new VBox(6, head, tip, hint, bar, table, pager);
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox.setMargin(tip, new Insets(0, 14, 0, 14));
        VBox.setMargin(hint, new Insets(0, 14, 4, 14));
        VBox.setMargin(bar, new Insets(0, 14, 6, 14));
        VBox.setMargin(table, new Insets(0, 14, 6, 14));
        // 提示行跟随表格宽度换行，否则长文案会把整个页面撑出窗口被裁掉
        hint.prefWidthProperty().bind(table.widthProperty().subtract(4));

        dictPane = right;

        // 页内子菜单：设置下的 10 个页签，进设置页就能直接切，不用每次去顶栏下拉
        String[] tabNames = {term("project"), term("stage"), term("task") + term("status"),
                term("priority"), term("category"), term("branch"),
                "流程规则", "备份", "启动 / 提醒 / 组件", "界面术语", "行为", "人员名单", "个人中心",
                "数据维护"};
        for (int i = 0; i < tabNames.length; i++) {
            final int idx = i;
            Button b = new Button(tabNames[i]);
            b.getStyleClass().add("pill-tab");
            b.setMinWidth(Region.USE_PREF_SIZE);
            b.setOnAction(e -> selectKind(idx));
            tabs.getChildren().add(b);
            tabButtons.add(b);
        }
        tabs.setSpacing(4);
        tabs.setAlignment(Pos.CENTER_LEFT);
        tabs.setPadding(new Insets(10, 14, 6, 14));
        setTop(tabs);

        setCenter(right);
        setPadding(new Insets(0));

        applyPreviewQuery();

        buildTable();
        reloadTable();
        syncTabs();
    }

    /** 恢复备份后通知主窗口整体刷新，由 MainWindow 注入。 */
    public static Runnable afterRestore;

    /**
     * 手动备份：先确认再跑。
     *
     * <p>备份不是危险操作，但它是"一要就要马上要"的动作里唯一会往磁盘写几十兆文件的，
     * 点错地方就悄悄多一个包、还占着备份配额（手动留 30 份）。确认框里把内容、位置、
     * 现有的份数和占用一次说清，用户点「开始备份」才是真的开始。
     */
    private void doBackup() {
        if (!confirmBackup()) {
            return;
        }
        try {
            java.nio.file.Path p = svc.backupNow(30);
            Dialogs.info("已备份到：\n" + p);
        } catch (Exception e) {
            Dialogs.error("备份失败：" + e.getMessage());
        }
    }

    /** 备份确认框：内容 / 位置 / 已有份数与占用 / 保留策略，四件事一次说清。 */
    private boolean confirmBackup() {
        java.nio.file.Path dir;
        java.util.List<java.nio.file.Path> list;
        try {
            dir = svc.backupDir();
            list = svc.backups();
        } catch (Exception e) {
            // 连备份目录都取不到，直接让真正的备份动作去报错，别在这里吞掉
            return Dialogs.confirm("现在备份一份？\n\n内容：数据库 taskflow.db + 全部附件文件，打成压缩包\n"
                    + "保留：手动备份留最近 30 份，更早的自动清理");
        }
        long bytes = 0;
        for (java.nio.file.Path p : list) {
            try {
                bytes += java.nio.file.Files.size(p);
            } catch (Exception ignored) {
                // 个别文件读不到就不算进去，别为了统计失败挡住备份
            }
        }
        return Dialogs.confirm("现在备份一份？\n\n"
                + "内容：数据库 taskflow.db + 全部附件文件，打成一个压缩包\n"
                + "位置：" + dir + "\n"
                + "现有备份：" + (list.isEmpty() ? "还没有备份" : list.size() + " 份，共 " + mb(bytes))
                + "\n"
                + "保留：" + "手动备份留最近 30 份，更早的自动清理\n\n"
                + "备份是本地文件，不联网、不上传。", "开始备份");
    }

    private static String mb(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return (bytes / 1024) + " KB";
        }
        return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
    }

    /** 顶部菜单「备份还原 → 备份」。 */
    public void backupNowDialog() {
        doBackup();
        refresh();
    }

    /** 顶部菜单「备份还原 → 还原」。 */
    public void restoreDialog() {
        doRestore();
    }

    private void doRestore() {
        java.util.List<java.nio.file.Path> list = svc.backups();
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                new javafx.scene.control.Dialog<>();
        dialog.setTitle("备份与恢复");
        dialog.setHeaderText("备份为压缩包，包含数据库和全部附件；选中一份后点「恢复」（恢复前会自动另存当前数据）");
        javafx.scene.control.ButtonType ok =
                new javafx.scene.control.ButtonType("恢复", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, javafx.scene.control.ButtonType.CANCEL);

        javafx.scene.control.ListView<java.nio.file.Path> lv = new javafx.scene.control.ListView<>();
        lv.getItems().setAll(list);
        lv.setPrefHeight(260);
        lv.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(java.nio.file.Path p, boolean empty) {
                super.updateItem(p, empty);
                if (empty || p == null) {
                    setText(null);
                    return;
                }
                String name = p.getFileName().toString();
                String size = "";
                try {
                    long bytes = java.nio.file.Files.size(p);
                    size = bytes >= 1024 * 1024
                            ? String.format("%.1f MB", bytes / 1024.0 / 1024.0)
                            : String.format("%.1f KB", bytes / 1024.0);
                } catch (Exception ignored) {
                    // 拿不到大小就只显示文件名
                }
                setText(name + "    " + size);
            }
        });
        if (!list.isEmpty()) {
            lv.getSelectionModel().selectFirst();
        }
        javafx.scene.control.Label usage = new javafx.scene.control.Label();
        long bytes = svc.backupUsageBytes();
        String sizeText = bytes >= 1024L * 1024 * 1024
                ? String.format("%.2f GB", bytes / 1024.0 / 1024 / 1024)
                : String.format("%.1f MB", bytes / 1024.0 / 1024);
        usage.setText("当前备份共 " + list.size() + " 份，占用 " + sizeText
                + "。自动保留最近 10 份、手动备份保留 30 份，且总量超过 2 GB 时从最旧开始清理（至少留最新一份）。");
        usage.setWrapText(true);
        usage.getStyleClass().add("muted");
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(8, usage, lv);
        box.setPadding(new Insets(4));
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().setPrefWidth(520);

        var result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != ok) {
            return;
        }
        java.nio.file.Path chosen = lv.getSelectionModel().getSelectedItem();
        if (chosen == null) {
            Dialogs.info("请先选中一份备份");
            return;
        }
        if (!Dialogs.confirm("确定用这份备份覆盖当前数据？\n" + chosen.getFileName()
                + "\n（当前数据库会先另存为 before-restore-*.db；压缩包内附件会还原，不会删除现有其它附件）")) {
            return;
        }
        try {
            java.nio.file.Path safety = svc.restoreFrom(chosen);
            Dialogs.info("已恢复。覆盖前的数据已另存为：\n" + safety.getFileName());
            if (afterRestore != null) {
                afterRestore.run();
            }
            refresh();
        } catch (Exception e) {
            Dialogs.error("恢复失败：" + e.getMessage());
        }
    }

    private void buildTable() {        TableColumn<Model.DictItem, String> cName = new TableColumn<>("名称");
        cName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().name()));
        cName.setPrefWidth(220);

        TableColumn<Model.DictItem, String> cColor = new TableColumn<>("颜色");
        cColor.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().color()));
        cColor.setPrefWidth(130);
        cColor.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null || v.isBlank()) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                Rectangle r = new Rectangle(14, 14);
                try {
                    r.setFill(Color.web(v));
                } catch (Exception ex) {
                    r.setFill(Color.GRAY);
                }
                r.setArcWidth(4);
                r.setArcHeight(4);
                Label l = new Label(v);
                HBox box = new HBox(6, r, l);
                box.setAlignment(Pos.CENTER_LEFT);
                setGraphic(box);
                setText(null);
            }
        });

        TableColumn<Model.DictItem, String> cCode = new TableColumn<>("标识");
        cCode.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().code()));
        cCode.setPrefWidth(160);

        TableColumn<Model.DictItem, String> cSort = new TableColumn<>("排序");
        cSort.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().sortNo())));
        cSort.setPrefWidth(60);

        TableColumn<Model.DictItem, String> cState = new TableColumn<>("状态");
        cState.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().archived() ? "停用" : "启用"));
        cState.setPrefWidth(72);
        cState.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(v);
                    setStyle("-fx-text-fill: " + ("停用".equals(v) ? "#9aa3af" : "#16a34a")
                            + "; -fx-font-weight: bold;");
                }
            }
        });

        TableColumn<Model.DictItem, String> cTime = new TableColumn<>("创建时间");
        cTime.setCellValueFactory(c -> new SimpleStringProperty(fmtTime(c.getValue().createdAt())));
        cTime.setPrefWidth(140);

        table.getColumns().addAll(cName, cColor, cState, cCode, cSort, cTime);
        table.getStyleClass().add("task-table");
        table.setFixedCellSize(34);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        table.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.DictItem> row = new javafx.scene.control.TableRow<>() {
                @Override
                protected void updateItem(Model.DictItem it, boolean empty) {
                    super.updateItem(it, empty);
                    // 停用的整行压灰，一眼能分出来
                    setStyle(!empty && it != null && it.archived() ? "-fx-opacity: 0.55;" : "");
                }
            };
            // 双击 = 查看；编辑/删除在右键菜单里
            row.setOnMouseClicked(ev -> {
                if (ev.getClickCount() == 2 && !row.isEmpty()) {
                    onView(row.getItem());
                }
            });
            row.itemProperty().addListener((o, a, it) ->
                    row.setContextMenu(it == null ? null : rowMenu(row)));
            return row;
        });
    }

    /** 行右键菜单：查看 / 编辑 / 启用或停用（互斥，只显示当前可执行的那个）/ 删除。 */
    private ContextMenu rowMenu(javafx.scene.control.TableRow<Model.DictItem> row) {
        Model.DictItem it = row.getItem();
        ContextMenu menu = new ContextMenu();

        MenuItem view = new MenuItem("查看");
        view.setOnAction(e -> onView(it));

        MenuItem edit = new MenuItem("编辑");
        edit.setOnAction(e -> askEdit(it, currentKind()));

        MenuItem toggle = new MenuItem(it.archived() ? "启用" : "停用");
        toggle.setOnAction(e -> toggleEnabled(it));

        MenuItem del = new MenuItem("删除");
        del.setOnAction(e -> deleteItem(it));

        menu.getItems().addAll(view, edit,
                new javafx.scene.control.SeparatorMenuItem(), toggle,
                new javafx.scene.control.SeparatorMenuItem(), del);
        return menu;
    }

    /** 启用 / 停用互斥：点“停用”就变停用，点“启用”就恢复。 */
    private void toggleEnabled(Model.DictItem it) {
        try {
            svc.setDictEnabled(it.id(), it.archived());
            reloadTable();
            if (onChange != null) {
                onChange.run();
            }
        } catch (DomainException e) {
            Dialogs.error(e.getMessage());
        }
    }

    /** 自动化预览用：返回表格第一行（或 preview.dictRow 指定行）的右键菜单（不弹出）。 */
    public ContextMenu demoRowMenu() {
        int want = Integer.parseInt(System.getProperty("taskflow.preview.dictRow", "0"));
        int idx = 0;
        for (Node n : table.lookupAll(".table-row-cell")) {
            if (n instanceof javafx.scene.control.TableRow<?> r && !r.isEmpty()) {
                if (idx++ < want) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                javafx.scene.control.TableRow<Model.DictItem> dr =
                        (javafx.scene.control.TableRow<Model.DictItem>) r;
                return rowMenu(dr);
            }
        }
        return null;
    }

    private void onView(Model.DictItem it) {
        Dialogs.viewDict(svc, it, currentLabel());
    }

    private void deleteItem(Model.DictItem it) {
        if (!Dialogs.confirm("确定删除「" + it.name() + "」？\n正在被使用的项会被拒绝删除。")) {
            return;
        }
        try {
            svc.deleteDict(it.id());
            reloadTable();
            onChange.run();
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    private String currentKind() {
        int i = kindIndex;
        return i < 0 || i >= KINDS.length ? KINDS[0] : KINDS[i];
    }

    private String currentLabel() {
        int i = kindIndex;
        // 后面那些不是字典页签（流转规则/备份/启动/术语/人员/账号/行为/数据维护），别拿字典标题去算
        return i < 0 || i >= LABELS.length ? "数据" : LABELS[i];
    }

    public void reloadTable() {
        String kind = currentKind();
        title.setText(currentLabel());

        // 按名称 + 创建时间过滤，再分页
        String kw = qName.getText() == null ? "" : qName.getText().trim().toLowerCase();
        String from = dateOrEmpty(qFrom);
        String to = dateOrEmpty(qTo);
        filtered.clear();
        for (Model.DictItem it : svc.dictAll(kind)) {
            if (!kw.isEmpty() && (it.name() == null || !it.name().toLowerCase().contains(kw))) {
                continue;
            }
            String d = datePart(it.createdAt());
            if (!from.isEmpty() && (d.isEmpty() || d.compareTo(from) < 0)) {
                continue;
            }
            if (!to.isEmpty() && (d.isEmpty() || d.compareTo(to) > 0)) {
                continue;
            }
            filtered.add(it);
        }
        applyPage(pageIndex);

        boolean canAdd = svc.dictCanAdd(kind);
        addBtn.setDisable(!canAdd);
        if (TaskService.DICT_TASK_STATUS.equals(kind)) {
            hint.setText("可自由增删：任务状态只存这里的码值，改名/改色立刻生效；新加的状态用右键「标记」设置，不参与自动流程规则。");
        } else if (TaskService.DICT_PRIORITY.equals(kind)) {
            hint.setText("可自由增删：任务优先级只存这里的码值，改名/改色立刻生效。");
        } else if (TaskService.DICT_STAGE.equals(kind)) {
            hint.setText("完全手工维护：新建/编辑任务组时自己选，不再按任务推算。");
        } else if (TaskService.DICT_PROJECT.equals(kind)) {
            hint.setText("任务组和任务都可选项目，任务没选就继承所在任务组的项目。");
        } else if (TaskService.DICT_CATEGORY.equals(kind)) {
            hint.setText("可自由增删：新建/编辑任务时下拉选，任务列表能按类别筛选。");
        } else {
            hint.setText("下拉可选，也可在新建/编辑任务时当场手输新标签。");
        }
    }

    private Model.DictItem selected() {
        return table.getSelectionModel().getSelectedItem();
    }

    /** 查询按钮 / 回车：去掉首尾空格并回写，回到第一页重新查。 */
    private void applyDictQuery() {
        for (TextField f : new TextField[]{qName, qFrom, qTo}) {
            String t = f.getText();
            if (t != null && !t.equals(t.trim())) {
                f.setText(t.trim());
            }
        }
        pageIndex = 0;
        reloadTable();
    }

    /** 只切换页，不重新过滤。 */
    private void applyPage(int idx) {
        int size = pageSize.getValue() == null ? 10 : pageSize.getValue();
        int pages = Math.max(1, (filtered.size() + size - 1) / size);
        pageIndex = Math.min(Math.max(idx, 0), pages - 1);
        int from = pageIndex * size;
        int to = Math.min(from + size, filtered.size());
        table.setItems(FXCollections.observableArrayList(filtered.subList(from, to)));
        pageInfo.setText("第 " + (pageIndex + 1) + " / " + pages + " 页");
        totalInfo.setText("共 " + filtered.size() + " 条");
        prevBtn.setDisable(pageIndex <= 0);
        nextBtn.setDisable(pageIndex >= pages - 1);
    }

    /** 新增成功后跳到最后页，保证刚加的项能看见。 */
    private void gotoLastPage() {
        int size = pageSize.getValue() == null ? 10 : pageSize.getValue();
        int pages = Math.max(1, (filtered.size() + size - 1) / size);
        applyPage(pages - 1);
    }

    private static String dateOrEmpty(TextField f) {
        String s = f == null || f.getText() == null ? "" : f.getText().trim();
        return s.matches("\\d{4}-\\d{2}-\\d{2}") ? s : "";
    }

    /** 取 ISO 时间的前 10 位（yyyy-MM-dd），空值返回空串。 */
    private static String datePart(String raw) {
        if (raw == null || raw.length() < 10) {
            return "";
        }
        return raw.substring(0, 10);
    }

    private static Label filterLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("field-label");
        l.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        return l;
    }

    /** 预览/自检用：从系统属性带上查询条件（正常运行时属性为空，什么都不做）。 */
    private void applyPreviewQuery() {
        String pName = System.getProperty("taskflow.preview.dictName");
        String pFrom = System.getProperty("taskflow.preview.dictFrom");
        String pTo = System.getProperty("taskflow.preview.dictTo");
        if (pName != null) {
            qName.setText(pName);
        }
        if (pFrom != null) {
            qFrom.setText(pFrom);
        }
        if (pTo != null) {
            qTo.setText(pTo);
        }
    }

    /** "2026-12-18T11:20:33" → "2026-12-18 11:20"。 */
    private static String fmtTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return "-";
        }
        String s = raw.replace(' ', 'T');
        if (s.length() >= 16) {
            return s.substring(0, 10) + " " + s.substring(11, 16);
        }
        return raw;
    }

    private void onAdd() {
        String kind = currentKind();
        if (!svc.dictCanAdd(kind)) {
            Dialogs.error("这一类不支持新增，只能改名或改颜色");
            return;
        }
        askEdit(null, kind);
    }

    private void onEdit() {
        Model.DictItem it = selected();
        if (it == null) {
            Dialogs.error("先选中一行");
            return;
        }
        askEdit(it, currentKind());
    }

    private void onDelete() {
        Model.DictItem it = selected();
        if (it == null) {
            Dialogs.error("先选中一行");
            return;
        }
        if (!Dialogs.confirm("确定删除「" + it.name() + "」？\n正在被使用的项会被拒绝删除。")) {
            return;
        }
        try {
            svc.deleteDict(it.id());
            reloadTable();
            if (onChange != null) {
                onChange.run();
            }
        } catch (DomainException e) {
            Dialogs.error(e.getMessage());
        }
    }

    /** 新增（it == null）或编辑一项。 */
    private void askEdit(Model.DictItem it, String kind) {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                Dialogs.attach(new javafx.scene.control.Dialog<>());
        dialog.setTitle(it == null ? "新增" + currentLabel() : "编辑" + currentLabel());
        dialog.setHeaderText(null);
        javafx.scene.control.ButtonType ok = new javafx.scene.control.ButtonType(
                "保存", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, javafx.scene.control.ButtonType.CANCEL);

        TextField name = new TextField(it == null ? "" : it.name());
        name.setPromptText("显示名，例如：工作流引擎");
        ColorPicker color = new ColorPicker();
        try {
            color.setValue(it == null || it.color() == null || it.color().isBlank()
                    ? Theme.inkColor("#4b6bff") : Color.web(it.color()));
        } catch (Exception ex) {
            color.setValue(Theme.inkColor("#4b6bff"));
        }
        TextField sort = new TextField(it == null ? "0" : String.valueOf(it.sortNo()));

        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(10);
        grid.setVgap(9);
        grid.setPadding(new Insets(8, 4, 4, 4));
        grid.add(new Label("名称 *"), 0, 0);
        grid.add(name, 1, 0);
        grid.add(new Label("颜色"), 0, 1);
        grid.add(color, 1, 1);
        grid.add(new Label("排序"), 0, 2);
        grid.add(sort, 1, 2);
        javafx.scene.layout.GridPane.setHgrow(name, Priority.ALWAYS);
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().setPrefWidth(420);

        Node okButton = dialog.getDialogPane().lookupButton(ok);
        okButton.setDisable(name.getText().isBlank());
        name.textProperty().addListener((o, a, b) -> okButton.setDisable(b == null || b.isBlank()));

        java.util.Optional<javafx.scene.control.ButtonType> r = dialog.showAndWait();
        if (r.isEmpty() || r.get() != ok) {
            return;
        }
        String hex = toHex(color.getValue());
        int sortNo = 0;
        try {
            sortNo = Integer.parseInt(sort.getText().trim());
        } catch (NumberFormatException ignored) {
            sortNo = 0;
        }
        try {
            if (it == null) {
                svc.createDict(kind, name.getText().trim(), hex);
                reloadTable();
                gotoLastPage();
            } else {
                svc.updateDict(it.id(), name.getText().trim(), hex, sortNo);
                reloadTable();
            }
            if (onChange != null) {
                onChange.run();
            }
        } catch (DomainException e) {
            Dialogs.error(e.getMessage());
        }
    }

    private static String toHex(Color c) {
        if (c == null) {
            return "";
        }
        return String.format("#%02X%02X%02X",
                (int) Math.round(c.getRed() * 255),
                (int) Math.round(c.getGreen() * 255),
                (int) Math.round(c.getBlue() * 255));
    }

    /** 供外部（切页/刷新）调用。 */
    public void refresh() {
        syncTabs();
        if (kindIndex == RULE_INDEX) {
            reloadRules();
        } else if (kindIndex == BACKUP_INDEX) {
            refreshBackupPane();
        } else if (kindIndex == START_INDEX) {
            refreshStartPane();
        } else if (kindIndex == TERMS_INDEX) {
            refreshTermsPane();
        } else if (kindIndex == PEOPLE_INDEX) {
            reloadPeople();
        } else if (kindIndex == ACCOUNT_INDEX) {
            refreshAccountPane();
        } else if (kindIndex == BEHAVE_INDEX) {
            refreshBehavePane();
        } else if (kindIndex == DATA_INDEX) {
            refreshDataPane();
        } else {
            reloadTable();
        }
    }

    /** 预览/自动化验证用：直接切到第 idx 类字典（6 = 流转规则，7 = 备份，8 = 启动与提醒）。 */
    public void selectKind(int idx) {
        if (idx == DATA_INDEX) {
            kindIndex = DATA_INDEX;
            showDataPage();
            syncTabs();
            return;
        }
        if (idx == ACCOUNT_INDEX) {
            kindIndex = ACCOUNT_INDEX;
            showAccountPage();
            syncTabs();
            return;
        }
        if (idx == PEOPLE_INDEX) {
            kindIndex = PEOPLE_INDEX;
            showPeoplePage();
            syncTabs();
            return;
        }
        if (idx == BEHAVE_INDEX) {
            kindIndex = BEHAVE_INDEX;
            showBehavePage();
            syncTabs();
            return;
        }
        if (idx == TERMS_INDEX) {
            kindIndex = TERMS_INDEX;
            showTermsPage();
            syncTabs();
            return;
        }
        if (idx == RULE_INDEX) {
            kindIndex = RULE_INDEX;
            showRulePage();
            syncTabs();
            return;
        }
        if (idx == START_INDEX) {
            kindIndex = START_INDEX;
            showStartPage();
            syncTabs();
            return;
        }
        if (idx == BACKUP_INDEX) {
            kindIndex = BACKUP_INDEX;
            showBackupPage();
            syncTabs();
            return;
        }
        if (idx >= 0 && idx < LABELS.length) {
            kindIndex = idx;
            setCenter(dictPane);
            // 换类别时清掉上一类的查询条件，避免“切过去一片空白”的错觉
            qName.clear();
            qFrom.clear();
            qTo.clear();
            pageIndex = 0;
            applyPreviewQuery();
            reloadTable();
            syncTabs();
        }
    }

    /** 当前字典索引。 */
    public int currentIndex() {
        return kindIndex;
    }

    // ================= 启动与提醒 =================

    private javafx.scene.control.CheckBox stAutoStart;
    private javafx.scene.control.CheckBox stRemind;
    private javafx.scene.control.Spinner<Integer> stDays;
    private Label stAutoInfo;
    private javafx.scene.control.CheckBox stWidget;
    private javafx.scene.control.CheckBox stWidgetPin;
    private javafx.scene.control.CheckBox stEmptyGuide;
    /** 空列表引导卡开关变了以后，让主窗立刻重算表格里的空表提示。 */
    private Runnable onEmptyGuideChange;

    /** 空列表引导卡是否被用户关掉（true = 不再显示）。 */
    public static final String KEY_EMPTY_GUIDE = "empty.guide.hidden";

    public void setOnEmptyGuideChange(Runnable r) {
        this.onEmptyGuideChange = r;
    }

    private void showStartPage() {
        if (startPane == null) {
            startPane = buildStartPane();
        }
        setCenter(startPane);
        refreshStartPane();
    }

    private Node buildStartPane() {
        Label t = new Label("启动 / 提醒 / 组件");
        t.getStyleClass().add("page-title");

        Label hint = new Label("开机自启只写当前用户的启动项（HKCU\\...\\Run），不需要管理员权限；"
                + "到期提醒一天最多弹一次；桌面组件是独立小窗，可钉在其它窗口上层。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        hint.setMaxWidth(Double.MAX_VALUE);

        // —— 开机自启 ——
        stAutoStart = new javafx.scene.control.CheckBox("开机自动启动 TaskFlow");
        stAutoStart.setOnAction(e -> {
            boolean want = stAutoStart.isSelected();
            boolean ok = com.taskflow.core.AutoStart.set(want);
            if (!ok) {
                Dialogs.error("写启动项失败（可能被安全软件拦了），可以手动把这条命令加到「启动」里：\n"
                        + com.taskflow.core.AutoStart.command());
            }
            refreshStartPane();
        });
        stAutoInfo = new Label();
        stAutoInfo.getStyleClass().add("muted");
        stAutoInfo.setWrapText(true);
        Label cmd = new Label(com.taskflow.core.AutoStart.command());
        cmd.getStyleClass().add("muted");
        cmd.setWrapText(true);
        // 长命令行必须给宽度上限，否则单行撑出卡片被裁掉
        cmd.setMaxWidth(780);
        cmd.setStyle("-fx-font-family: monospace; -fx-font-size: 11px;"
                + " -fx-background-color: #f7f8fa; -fx-padding: 6 8 6 8; -fx-background-radius: 6;");

        VBox autoBox = new VBox(6, sectionTitle("开机自启"), stAutoStart, stAutoInfo, cmd);
        autoBox.getStyleClass().add("settings-card");

        // —— 到期提醒 ——
        stRemind = new javafx.scene.control.CheckBox("启动时提醒快到期的任务");
        stRemind.setOnAction(e -> {
            if (prefs != null) {
                prefs.putBool(Reminder.KEY_ENABLED, stRemind.isSelected());
            }
            refreshStartPane();
        });
        stDays = new javafx.scene.control.Spinner<>(0, 30, 3);
        stDays.setEditable(true);
        stDays.setPrefWidth(80);
        stDays.valueProperty().addListener((o, a, b) -> {
            if (prefs != null && b != null) {
                prefs.putInt(Reminder.KEY_DAYS, b);
            }
            refreshStartPane();
        });
        Label daysLbl = new Label("提前");
        Label daysLbl2 = new Label("天（含今天；0 = 只提醒逾期和今天）");
        daysLbl2.getStyleClass().add("muted");
        HBox daysRow = new HBox(6, daysLbl, stDays, daysLbl2);
        daysRow.setAlignment(Pos.CENTER_LEFT);
        Button testBtn = new Button("立即看一次");
        testBtn.getStyleClass().add("btn-ghost");
        testBtn.setOnAction(e -> Reminder.showNow(svc, prefs, null, null));
        Button unMuteBtn = new Button("恢复今天的提醒");
        unMuteBtn.getStyleClass().add("btn-ghost");
        unMuteBtn.setOnAction(e -> {
            if (prefs != null) {
                prefs.put(Reminder.KEY_DISMISS, null);
                prefs.put(Reminder.KEY_SHOWN, null);
            }
            Dialogs.info("已恢复：下次启动（或 30 分钟后的后台检查）会重新提醒。");
        });
        HBox remindBtns = new HBox(8, testBtn, unMuteBtn);
        remindBtns.setAlignment(Pos.CENTER_LEFT);
        // 通知历史跟着提醒走：一天最多弹一次，错过的那次就在这个列表里翻
        Button historyBtn = new Button("通知历史…");
        historyBtn.getStyleClass().add("btn-ghost");
        historyBtn.setOnAction(e -> Dialogs.notifyHistory(svc, task -> { }));
        remindBtns.getChildren().add(historyBtn);
        VBox remindBox = new VBox(6, sectionTitle("到期提醒"), stRemind, daysRow, remindBtns);
        remindBox.getStyleClass().add("settings-card");

        // —— 桌面组件 ——
        stWidget = new javafx.scene.control.CheckBox("在桌面显示未完成任务组件（默认开启）");
        stWidget.setOnAction(e -> {
            boolean on = stWidget.isSelected();
            if (prefs != null) {
                prefs.putBool(Widget.KEY_SHOW, on);
            }
            stWidgetPin.setDisable(!on);
            if (on) {
                if (widgetShow != null) {
                    widgetShow.run();
                }
            } else if (widgetHide != null) {
                widgetHide.run();
            }
        });
        stWidgetPin = new javafx.scene.control.CheckBox("钉在其它窗口上层（始终置顶）");
        stWidgetPin.setOnAction(e -> {
            if (prefs != null) {
                prefs.putBool(Widget.KEY_PIN, stWidgetPin.isSelected());
            }
        });
        Label widTip = new Label("组件只读展示，双击一条任务直接跳主窗打开详情；关掉主窗不影响组件。"
                + "默认开启，随程序启动；在这里或点组件右上角「×」关掉后，下次启动就不再自动出现。");
        widTip.getStyleClass().add("muted");
        widTip.setWrapText(true);
        VBox widBox = new VBox(6, sectionTitle("桌面组件"), stWidget, stWidgetPin, widTip);
        widBox.getStyleClass().add("settings-card");

        // —— 空列表引导卡 ——
        stEmptyGuide = new javafx.scene.control.CheckBox("列表空着时显示「新建任务 / 新建任务组」引导卡");
        stEmptyGuide.setOnAction(e -> {
            if (prefs != null) {
                prefs.putBool(KEY_EMPTY_GUIDE, !stEmptyGuide.isSelected());
            }
            if (onEmptyGuideChange != null) {
                onEmptyGuideChange.run();
            }
        });
        Label guideTip = new Label("库里真的一条任务都没有时才会出现；卡片右上角的「×」关掉后在这里重新打开。");
        guideTip.getStyleClass().add("muted");
        guideTip.setWrapText(true);
        VBox guideBox = new VBox(6, sectionTitle("空列表引导"), stEmptyGuide, guideTip);
        guideBox.getStyleClass().add("settings-card");

        VBox box = new VBox(12, t, hint, autoBox, remindBox, widBox, guideBox);
        box.setPadding(new Insets(12, 14, 14, 14));

        javafx.scene.control.ScrollPane sp = new javafx.scene.control.ScrollPane(box);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("edge-to-edge");
        sp.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        box.maxWidthProperty().bind(sp.widthProperty().subtract(24));
        return sp;
    }

    private Label sectionTitle(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: " + Theme.ink("#111827") + ";");
        return l;
    }

    private void refreshStartPane() {
        if (stAutoStart == null) {
            return;
        }
        boolean sup = com.taskflow.core.AutoStart.supported();
        stAutoStart.setDisable(!sup);
        stAutoStart.setSelected(sup && com.taskflow.core.AutoStart.enabled());
        stAutoInfo.setText(sup
                ? (stAutoStart.isSelected() ? "已加入开机启动项。" : "未加入开机启动项。")
                : "当前系统不支持（只做了 Windows）。");
        boolean on = prefs == null || prefs.getBool(Reminder.KEY_ENABLED, true);
        stRemind.setSelected(on);
        stDays.getValueFactory().setValue(prefs == null ? 3 : Math.max(0, prefs.getInt(Reminder.KEY_DAYS, 3)));
        stDays.setDisable(!on);
        boolean w = prefs == null || prefs.getBool(Widget.KEY_SHOW, true);
        stWidget.setSelected(w);
        stWidgetPin.setSelected(prefs == null || prefs.getBool(Widget.KEY_PIN, true));
        // 组件都没显示，置顶开关点了也没有对象，灰掉更不容易误以为「设置没生效」
        stWidgetPin.setDisable(!w);
        if (stEmptyGuide != null) {
            stEmptyGuide.setSelected(prefs == null || !prefs.getBool(KEY_EMPTY_GUIDE, false));
        }
    }

    // ================= 行为 =================

    private void showBehavePage() {
        if (behavePane == null) {
            behavePane = buildBehavePane();
        }
        setCenter(behavePane);
        refreshBehavePane();
    }

    private Node buildBehavePane() {
        Label t = new Label("行为");
        t.getStyleClass().add("page-title");

        Label hint = new Label("这些开关影响系统怎么“自己动”，改完立即生效。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        hint.setMaxWidth(760);

        bhAutoStage = new javafx.scene.control.CheckBox("任务组阶段跟着组内任务状态自动走");
        bhAutoStage.selectedProperty().addListener((o, a, b) -> {
            if (behaveFilling) {
                return;
            }
            if (prefs != null) {
                prefs.putBool(KEY_AUTO_STAGE, b);
            }
            svc.setAutoStage(b);
            if (b) {
                int n = svc.syncAllFolderStages();
                if (onChange != null) {
                    onChange.run();
                }
                Dialogs.info(n == 0 ? "已开启，当前各任务组阶段都一致。" : ("已开启，同步了 " + n + " 个任务组阶段。"));
            }
        });
        Label stageTip = new Label("规则：组内没有未完成任务 → 已完成；全部没开始 → 未开始；"
                + "有检查中/待确认 → 检查中；其余 → 进行中。关掉后就完全按手工选的状态走。");
        stageTip.getStyleClass().add("muted");
        stageTip.setWrapText(true);
        VBox stageBox = new VBox(6, sectionTitle("阶段自动同步"), bhAutoStage, stageTip);
        stageBox.getStyleClass().add("settings-card");

        bhMe = new TextField();
        bhMe.setPrefWidth(220);
        bhMe.setPromptText("例如：张三");
        bhMe.textProperty().addListener((o, a, b) -> {
            if (behaveFilling) {
                return;
            }
            if (prefs != null) {
                String v = b == null ? "" : b.trim();
                prefs.put(KEY_ME, v.isEmpty() ? null : v);
                // 名字变了，人员名单里 id=0 的「我自己」跟着改名，负责人列才不会出现两个自己
                if (!v.isEmpty()) {
                    try {
                        svc.ensureSelf(v);
                    } catch (RuntimeException ignored) {
                        // 名单更新失败不影响偏好保存
                    }
                }
            }
        });
        Label meTip = new Label("填了之后，任务列表筛选行会出现「我的」「我发布的」两个快捷按钮，"
                + "一键筛出负责人 / 发布人是自己的任务。\n"
                + "你不需要把「自己」填进人员名单：系统已经把你放在名单 0 号位，"
                + "新增任务时负责人留空就是你，名单页也不会把自己列出来给你删。");
        meTip.getStyleClass().add("muted");
        meTip.setWrapText(true);
        VBox meBox = new VBox(6, sectionTitle("我的名字"), bhMe, meTip);
        meBox.getStyleClass().add("settings-card");

        bhTray = new javafx.scene.control.CheckBox("关闭窗口时缩到系统托盘（不退出）");
        bhTray.selectedProperty().addListener((o, a, b) -> {
            if (behaveFilling) {
                return;
            }
            if (prefs != null) {
                prefs.putBool(KEY_TRAY, b);
            }
        });
        Label trayTip = new Label("开着（默认）：点 × 只是收进托盘，进程继续跑，图标点一下回来。\n"
                + "Windows 会把托盘图标折叠进右下角「^」里，找不到就点开 ^ 看一眼。\n"
                + "收进托盘后，再双击桌面图标不会憋一句「已经在运行」，而是直接把窗口叫到前台。\n"
                + "关掉：点 × 直接退出程序。");
        trayTip.getStyleClass().add("muted");
        trayTip.setWrapText(true);
        // 兜底的退出入口：不依赖托盘右键菜单，界面上随时能关掉程序
        javafx.scene.control.Button quitBtn = new javafx.scene.control.Button("立即退出 TaskFlow");
        quitBtn.getStyleClass().add("btn-ghost");
        quitBtn.setOnAction(e -> {
            if (quitAction != null) {
                quitAction.run();
            }
        });
        Label quitTip = new Label("退出就是真的关掉，托盘图标也会消失；下次要用再打开。");
        quitTip.getStyleClass().add("muted");
        quitTip.setWrapText(true);
        javafx.scene.layout.VBox quitBox = new javafx.scene.layout.VBox(6, quitBtn, quitTip);
        VBox trayBox = new VBox(6, sectionTitle("系统托盘"), bhTray, trayTip, quitBox);
        trayBox.getStyleClass().add("settings-card");

        bhKeep = new javafx.scene.control.Spinner<>(1, 365, 30);
        bhKeep.setPrefWidth(110);
        bhKeep.setEditable(true);
        bhKeep.valueProperty().addListener((o, a, b) -> {
            if (behaveFilling) {
                return;
            }
            if (prefs != null && b != null) {
                prefs.putInt(KEY_KEEP_DAYS, b);
            }
        });
        Label keepTip = new Label("回收站里超过这个天数的任务，会在「统计 ▾ → 数据体检」里列为待清理。");
        keepTip.getStyleClass().add("muted");
        keepTip.setWrapText(true);
        HBox keepRow = new HBox(8, bhKeep, new Label("天"));
        keepRow.setAlignment(Pos.CENTER_LEFT);
        VBox keepBox = new VBox(6, sectionTitle("回收站保留天数"), keepRow, keepTip);
        keepBox.getStyleClass().add("settings-card");

        // 看板每列画多少张：原来写死 60，后来我按性能改成 24，但这该由用户定
        bhCap = new javafx.scene.control.Spinner<>(6, 200, BOARD_CAP_DEFAULT);
        bhCap.setPrefWidth(110);
        bhCap.setEditable(true);
        bhCap.valueProperty().addListener((o, a, b) -> {
            if (behaveFilling || b == null) {
                return;
            }
            if (prefs != null) {
                prefs.putInt(KEY_BOARD_CAP, b);
            }
            if (onBoardCapChange != null) {
                onBoardCapChange.accept(b);
            }
        });
        Label capTip = new Label("看板每列最多画这么多张卡，超出的在列尾给「看全部」链接。"
                + "画得越多，列撑开越慢：24 张一列基本瞬开，60 张要等一秒多。"
                + "列表页不受这个数限制。");
        capTip.getStyleClass().add("muted");
        capTip.setWrapText(true);
        HBox capRow = new HBox(8, bhCap, new Label("条 / 列"));
        capRow.setAlignment(Pos.CENTER_LEFT);
        VBox capBox = new VBox(6, sectionTitle("看板每列条数"), capRow, capTip);
        capBox.getStyleClass().add("settings-card");

        // ---- 外观：主题 + 字号 ----
        bhTheme = new javafx.scene.control.ComboBox<String>();
        bhTheme.getItems().addAll("浅色（默认）", "深色");
        bhTheme.setPrefWidth(150);
        bhTheme.valueProperty().addListener((o, a, b) -> {
            if (behaveFilling || b == null) {
                return;
            }
            Theme.setTheme(b.startsWith("深") ? Theme.DARK : Theme.LIGHT);
            if (onAppearanceChange != null) {
                onAppearanceChange.run();
            }
        });

        bhFont = new javafx.scene.control.ComboBox<String>();
        bhFont.getItems().addAll("标准", "大（+15%）", "特大（+30%）");
        bhFont.setPrefWidth(150);
        bhFont.valueProperty().addListener((o, a, b) -> {
            if (behaveFilling || b == null) {
                return;
            }
            double s = b.startsWith("特") ? 1.3 : (b.startsWith("大") ? 1.15 : 1.0);
            Theme.setScale(s);
            if (onAppearanceChange != null) {
                onAppearanceChange.run();
            }
        });
        HBox lookRow = new HBox(8, new Label("主题"), bhTheme, new Label("字号"), bhFont);
        lookRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(lookRow, Priority.NEVER);
        Label lookTip = new Label("深色适合晚上用、投屏时也不刺眼；字号会连表格行高一起放大，"
                + "不会把字裁掉。弹窗里的字号同样生效。");
        lookTip.getStyleClass().add("muted");
        lookTip.setWrapText(true);
        VBox lookBox = new VBox(6, sectionTitle("外观：主题与字号"), lookRow, lookTip);
        lookBox.getStyleClass().add("settings-card");

        // ---- 数据文件（工作区） ----
        javafx.scene.control.Label wsPath = new javafx.scene.control.Label(
                prefs == null ? "" : "");
        wsPath.getStyleClass().add("muted");
        wsPath.setWrapText(true);
        wsPath.setMaxWidth(700);
        wsPath.setText("当前：" + (svc == null ? "" : svc.dataDir().toString()));
        Button wsBtn = new Button("切换数据文件…");
        wsBtn.getStyleClass().add("btn-ghost");
        wsBtn.setOnAction(e -> {
            javafx.stage.DirectoryChooser dc = new javafx.stage.DirectoryChooser();
            dc.setTitle("选择 TaskFlow 的数据目录（里面会有 taskflow.db）");
            java.io.File cur = svc == null ? null : svc.dataDir().toFile();
            if (cur != null && cur.isDirectory()) {
                dc.setInitialDirectory(cur);
            }
            java.io.File picked = dc.showDialog(getScene() == null ? null : getScene().getWindow());
            if (picked == null) {
                return;
            }
            String path = picked.getAbsolutePath();
            if (svc != null && java.nio.file.Path.of(path).equals(svc.dataDir())) {
                Dialogs.info("这就是当前数据目录，不用切。");
                return;
            }
            if (!Dialogs.confirm("把数据目录切到：\n" + path
                    + "\n\n原目录的数据不会动，切回去还能继续用。切换后需要重启 TaskFlow 才生效。")) {
                return;
            }
            if (com.taskflow.db.AppPaths.saveWorkspace(path)) {
                wsPath.setText("当前：" + (svc == null ? "" : svc.dataDir()) + "\n下次启动：" + path);
                Dialogs.info("已记录。重启 TaskFlow 后就会打开新的数据文件。");
            } else {
                Dialogs.info("写不进配置目录，切换失败（可以把 TaskFlow 换个位置再试）。");
            }
        });
        Button wsOpen = new Button("打开所在目录");
        wsOpen.getStyleClass().add("btn-ghost");
        wsOpen.setOnAction(e -> {
            try {
                java.awt.Desktop.getDesktop().open(svc.dataDir().toFile());
            } catch (Exception ex) {
                Dialogs.info("打开目录失败：" + ex.getMessage());
            }
        });
        HBox wsRow = new HBox(8, wsBtn, wsOpen);
        wsRow.setAlignment(Pos.CENTER_LEFT);
        javafx.scene.control.Label wsTip = new javafx.scene.control.Label(
                "工作和私人的任务可以分开放：切到另一个空目录就是一个全新的工作区，"
                + "以后想回来再切回去。需要带数据走，用「备份还原」导出再在新的工作区还原。");
        wsTip.getStyleClass().add("muted");
        wsTip.setWrapText(true);
        VBox wsBox = new VBox(6, sectionTitle("数据文件（工作区）"), wsPath, wsRow, wsTip);
        wsBox.getStyleClass().add("settings-card");

        VBox box = new VBox(12, t, hint, lookBox, stageBox, trayBox, meBox, keepBox, capBox, wsBox);
        box.setPadding(new Insets(12, 14, 14, 14));

        javafx.scene.control.ScrollPane sp = new javafx.scene.control.ScrollPane(box);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("edge-to-edge");
        box.maxWidthProperty().bind(sp.widthProperty().subtract(24));
        return sp;
    }

    private void refreshBehavePane() {
        if (bhAutoStage == null) {
            return;
        }
        // 回填时不能再触发监听：否则一进「行为」页就当作“用户刚打开自动同步”，
        // 立刻同步一遍并弹提示框，页面上还盖着一个弹窗（实测过，很难受）。
        behaveFilling = true;
        try {
            bhAutoStage.setSelected(prefs == null || prefs.getBool(KEY_AUTO_STAGE, true));
            bhTray.setSelected(prefs == null || prefs.getBool(KEY_TRAY, true));
            bhMe.setText(prefs == null ? "" : prefs.get(KEY_ME, ""));
            bhKeep.getValueFactory().setValue(prefs == null ? 30 : Math.max(1, prefs.getInt(KEY_KEEP_DAYS, 30)));
            if (bhCap != null) {
                int cap = prefs == null ? BOARD_CAP_DEFAULT : prefs.getInt(KEY_BOARD_CAP, BOARD_CAP_DEFAULT);
                bhCap.getValueFactory().setValue(Math.max(6, Math.min(200, cap)));
            }
            bhTheme.getSelectionModel().select(Theme.dark() ? 1 : 0);
            double s = Theme.scale();
            bhFont.getSelectionModel().select(s >= 1.25 ? 2 : (s >= 1.05 ? 1 : 0));
        } finally {
            behaveFilling = false;
        }
    }

    /** 回填开关时不响应监听，避免“一打开页面就执行一遍动作”。 */
    private boolean behaveFilling;

    // ================= 界面术语 =================

    private void showTermsPage() {
        if (termsPane == null) {
            termsPane = buildTermsPane();
        }
        setCenter(termsPane);
        refreshTermsPane();
    }

    private Node buildTermsPane() {
        Label t = new Label("界面术语");
        t.getStyleClass().add("page-title");

        Label hint = new Label("这些词只改显示，不改数据和状态码，随时能改回来。"
                + "例如生产管理可以把「任务」改成「工单」、「任务组」改成「产线」、「类别」改成「工序」。"
                + "导航、设置页签会立即更新；筛选标签、表头、按钮文字在下次启动时统一生效。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        hint.setMaxWidth(760);

        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        int row = 0;
        for (java.util.Map.Entry<String, String> e : Terms.DEFAULTS.entrySet()) {
            Label lbl = new Label(e.getValue());
            lbl.setMinWidth(96);
            TextField tf = new TextField();
            tf.setPrefWidth(220);
            tf.setPromptText(e.getValue());
            termFields.put(e.getKey(), tf);
            grid.add(lbl, 0, row);
            grid.add(tf, 1, row);
            row++;
        }

        Button save = new Button("保存");
        save.getStyleClass().add("btn-primary");
        save.setOnAction(e -> {
            if (prefs == null) {
                Dialogs.error("偏好还没加载好，稍后再试。");
                return;
            }
            // 逐项写入：留空表示“用默认值”，直接删键，避免出现空标题这种诡异界面
            for (java.util.Map.Entry<String, TextField> tfEntry : termFields.entrySet()) {
                String v = tfEntry.getValue().getText() == null ? "" : tfEntry.getValue().getText().trim();
                prefs.put("term." + tfEntry.getKey(), v.isEmpty() ? null : v);
            }
            refreshTermsPane();
            syncTabLabels();
            if (afterTermsChanged != null) {
                afterTermsChanged.run();
            }
            Dialogs.info("术语已保存。导航和设置页签已更新，筛选标签、表头、按钮文字下次启动生效。");
        });

        Button reset = new Button("全部恢复默认");
        reset.getStyleClass().add("btn-ghost");
        reset.setOnAction(e -> {
            if (!Dialogs.confirm("把所有术语恢复成默认（任务 / 任务组 / 项目 …）？")) {
                return;
            }
            Terms.reset(prefs);
            refreshTermsPane();
            syncTabLabels();
            if (afterTermsChanged != null) {
                afterTermsChanged.run();
            }
        });

        HBox btns = new HBox(8, save, reset);
        btns.setAlignment(Pos.CENTER_LEFT);

        VBox box = new VBox(12, t, hint, grid, btns);
        box.setPadding(new Insets(12, 14, 14, 14));

        javafx.scene.control.ScrollPane sp = new javafx.scene.control.ScrollPane(box);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("edge-to-edge");
        return sp;
    }

    private void refreshTermsPane() {
        if (termFields.isEmpty()) {
            return;
        }
        Terms tm = Terms.of(prefs);
        for (java.util.Map.Entry<String, TextField> e : termFields.entrySet()) {
            e.getValue().setText(tm.get(e.getKey()));
        }
    }

    // ================= 备份 =================

    private void showBackupPage() {
        if (backupPane == null) {
            backupPane = buildBackupPane();
        }
        setCenter(backupPane);
        refreshBackupPane();
    }

    private Node buildBackupPane() {
        Label t = new Label("备份");
        t.getStyleClass().add("page-title");
        HBox head = new HBox(8, t);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(12, 14, 0, 14));

        Label hint = new Label("备份是整库 + 全部附件的压缩包。备份和还原的入口在顶部菜单「备份还原」里；"
                + "这里配置备份存放位置和定时备份。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        hint.setMaxWidth(Double.MAX_VALUE);

        bkDirField = new TextField();
        bkDirField.setEditable(false);
        bkDirField.setFocusTraversable(false);
        bkDirField.setPrefWidth(420);
        bkDirField.setMaxWidth(560);
        bkDirField.setMinWidth(180);
        javafx.scene.layout.HBox.setHgrow(bkDirField, Priority.ALWAYS);

        Button chooseBtn = new Button("选择目录…");
        chooseBtn.getStyleClass().add("btn-ghost");
        chooseBtn.setMinWidth(Region.USE_PREF_SIZE);
        chooseBtn.setOnAction(e -> chooseBackupDir());

        Button defaultBtn = new Button("恢复默认");
        defaultBtn.getStyleClass().add("btn-ghost");
        defaultBtn.setMinWidth(Region.USE_PREF_SIZE);
        defaultBtn.setOnAction(e -> {
            com.taskflow.core.BackupOpts.setCustomDir("");
            refreshBackupPane();
        });

        Button openBtn = new Button("打开目录");
        openBtn.getStyleClass().add("btn-ghost");
        openBtn.setMinWidth(Region.USE_PREF_SIZE);
        openBtn.setOnAction(e -> openBackupDir());
        HBox dirRow = new HBox(6, bkDirField, chooseBtn, defaultBtn, openBtn);
        dirRow.setAlignment(Pos.CENTER_LEFT);

        bkSchedule = new javafx.scene.control.CheckBox("每天定时备份");
        bkTimeField = new TextField();
        bkTimeField.setPrefWidth(80);
        bkTimeField.setPromptText("HH:mm");
        Label timeLabel = new Label("备份时刻");
        timeLabel.getStyleClass().add("field-label");
        HBox timeRow = new HBox(6, bkSchedule, timeLabel, bkTimeField);
        timeRow.setAlignment(Pos.CENTER_LEFT);

        Button saveBtn = new Button("保存设置");
        saveBtn.getStyleClass().add("btn-primary");
        saveBtn.setMinWidth(Region.USE_PREF_SIZE);
        saveBtn.setOnAction(e -> saveBackupPrefs());

        bkStat = new Label();
        bkStat.getStyleClass().add("muted");
        bkStat.setWrapText(true);
        bkStat.setMaxWidth(Double.MAX_VALUE);

        Label policy = new Label("保留策略：自动/定时备份保留最近 10 份，手动备份保留 30 份；总量超过 2 GB 时从最旧开始清理，"
                + "但至少留最新一份。备份目录换到别的盘后，旧目录里的历史备份不会自动搬过去。");
        policy.getStyleClass().add("muted");
        policy.setWrapText(true);
        policy.setMaxWidth(Double.MAX_VALUE);

        javafx.scene.layout.GridPane form = new javafx.scene.layout.GridPane();
        form.setHgap(10);
        form.setVgap(10);
        form.setPadding(new Insets(4, 0, 0, 0));
        form.add(filterLabel("备份路径"), 0, 0);
        form.add(dirRow, 1, 0);
        form.add(filterLabel("定时备份"), 0, 1);
        form.add(timeRow, 1, 1);
        javafx.scene.layout.GridPane.setHgrow(dirRow, Priority.ALWAYS);
        javafx.scene.layout.GridPane.setHgrow(timeRow, Priority.ALWAYS);

        HBox actions = new HBox(8, saveBtn);
        actions.setAlignment(Pos.CENTER_LEFT);

        // ---- 备份记录 ----
        bkTable = new TableView<>();
        bkTable.setFixedCellSize(32);
        bkTable.setColumnResizePolicy(
                javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        javafx.scene.control.TableColumn<java.nio.file.Path, String> colName =
                new javafx.scene.control.TableColumn<>("备份文件");
        colName.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                d.getValue().getFileName().toString()));
        colName.setPrefWidth(330);
        javafx.scene.control.TableColumn<java.nio.file.Path, Number> colSize =
                new javafx.scene.control.TableColumn<>("大小");
        colSize.setCellValueFactory(d -> new javafx.beans.property.SimpleLongProperty(sizeOf(d.getValue())));
        colSize.setCellFactory(c -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(Number v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty || v == null ? "" : humanSize(v.longValue()));
            }
        });
        colSize.setPrefWidth(90);
        javafx.scene.control.TableColumn<java.nio.file.Path, String> colTime =
                new javafx.scene.control.TableColumn<>("生成时间");
        colTime.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(mtime(d.getValue())));
        colTime.setPrefWidth(150);
        bkTable.getColumns().addAll(java.util.List.of(colName, colSize, colTime));
        bkTable.setPlaceholder(new Label("备份目录里还没有备份文件"));
        VBox.setVgrow(bkTable, Priority.ALWAYS);
        bkTable.setMinHeight(150);

        Button backupNow = new Button("立即备份");
        backupNow.getStyleClass().add("btn-primary");
        backupNow.setMinWidth(Region.USE_PREF_SIZE);
        backupNow.setOnAction(e -> {
            if (!confirmBackup()) {
                return;
            }
            try {
                java.nio.file.Path p = svc.backupNow(30);
                refreshBackupPane();
                Dialogs.info("已备份到：" + p.getFileName());
            } catch (Exception ex) {
                Dialogs.error("备份失败：" + ex.getMessage());
            }
        });
        Button restoreSel = new Button("恢复选中");
        restoreSel.getStyleClass().add("btn-ghost");
        restoreSel.setMinWidth(Region.USE_PREF_SIZE);
        restoreSel.setOnAction(e -> restoreSelectedBackup());
        Button deleteSel = new Button("删除选中");
        deleteSel.getStyleClass().add("btn-danger");
        deleteSel.setMinWidth(Region.USE_PREF_SIZE);
        deleteSel.setOnAction(e -> deleteSelectedBackup());
        Button refreshList = new Button("刷新");
        refreshList.getStyleClass().add("btn-ghost");
        refreshList.setMinWidth(Region.USE_PREF_SIZE);
        refreshList.setOnAction(e -> refreshBackupPane());
        Label listHint = new Label("双击某条备份可直接恢复（恢复前会自动把当前库另存一份）");
        listHint.getStyleClass().add("muted");
        listHint.setStyle("-fx-font-size: 11px;");
        javafx.scene.layout.HBox listActions =
                new javafx.scene.layout.HBox(8, backupNow, restoreSel, deleteSel, refreshList);
        listActions.setAlignment(Pos.CENTER_LEFT);
        bkTable.setRowFactory(tv -> {
            javafx.scene.control.TableRow<java.nio.file.Path> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(ev -> {
                if (ev.getClickCount() == 2 && !row.isEmpty()) {
                    restoreSelectedBackup();
                }
            });
            return row;
        });
        Label listTitle = new Label("备份记录");
        listTitle.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: " + Theme.ink("#111827") + ";");

        VBox box = new VBox(10, hint, form, actions, bkStat, policy,
                listTitle, bkTable, listActions, listHint);
        box.setPadding(new Insets(0, 14, 10, 14));

        VBox right = new VBox(8, head, box);
        VBox.setVgrow(box, Priority.ALWAYS);
        return right;
    }

    private static long sizeOf(java.nio.file.Path p) {
        try {
            return java.nio.file.Files.size(p);
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String humanSize(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format("%.2f GB", bytes / 1024.0 / 1024 / 1024);
        }
        if (bytes >= 1024L * 1024) {
            return String.format("%.1f MB", bytes / 1024.0 / 1024);
        }
        return Math.max(1, bytes / 1024) + " KB";
    }

    private static String mtime(java.nio.file.Path p) {
        try {
            return java.nio.file.Files.getLastModifiedTime(p).toInstant()
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        } catch (Exception e) {
            return "-";
        }
    }

    private void restoreSelectedBackup() {
        if (bkTable == null) {
            return;
        }
        java.nio.file.Path p = bkTable.getSelectionModel().getSelectedItem();
        if (p == null) {
            Dialogs.info("请先选择要恢复的备份");
            return;
        }
        boolean ok = Dialogs.confirm("用备份「" + p.getFileName() + "」覆盖当前数据？\n\n"
                + "恢复前会先把当前库另存一份到备份目录（before-restore-*.db），"
                + "万一恢复错了还能拿回来。恢复后窗口里的数据会立即刷新。");
        if (!ok) {
            return;
        }
        try {
            java.nio.file.Path safety = svc.restoreFrom(p);
            refreshBackupPane();
            if (onChange != null) {
                onChange.run();
            }
            Dialogs.info("已恢复到 " + p.getFileName() + "\n当前数据已另存为：" + safety.getFileName());
        } catch (Exception ex) {
            Dialogs.error("恢复失败：" + ex.getMessage());
        }
    }

    private void deleteSelectedBackup() {
        if (bkTable == null) {
            return;
        }
        java.nio.file.Path p = bkTable.getSelectionModel().getSelectedItem();
        if (p == null) {
            Dialogs.info("请先选择要删除的备份");
            return;
        }
        if (!Dialogs.confirm("删除备份文件「" + p.getFileName() + "」？\n\n只删这个文件，当前数据不受影响。")) {
            return;
        }
        try {
            java.nio.file.Files.deleteIfExists(p);
            refreshBackupPane();
        } catch (Exception ex) {
            Dialogs.error("删除失败：" + ex.getMessage());
        }
    }

    private void refreshBackupPane() {
        if (bkDirField == null) {
            return;
        }
        bkDirField.setText(svc.backupDir().toAbsolutePath().toString());
        bkSchedule.setSelected(com.taskflow.core.BackupOpts.scheduleEnabled());
        bkTimeField.setText(String.format("%02d:%02d",
                com.taskflow.core.BackupOpts.hour(), com.taskflow.core.BackupOpts.minute()));
        int count = 0;
        long bytes = 0;
        try {
            count = svc.backups().size();
            bytes = svc.backupUsageBytes();
            if (bkTable != null) {
                bkTable.getItems().setAll(svc.backups());
            }
        } catch (Exception ignored) {
            // 目录不可读时只显示路径
        }
        String size = bytes >= 1024L * 1024 * 1024
                ? String.format("%.2f GB", bytes / 1024.0 / 1024 / 1024)
                : String.format("%.1f MB", bytes / 1024.0 / 1024);
        String last = com.taskflow.core.BackupOpts.lastAutoDate();
        bkStat.setText("当前目录共 " + count + " 份备份，占用 " + size
                + (last.isBlank() ? "" : "；定时备份最近一次执行：" + last));
    }

    private void chooseBackupDir() {
        javafx.stage.DirectoryChooser chooser = new javafx.stage.DirectoryChooser();
        chooser.setTitle("选择备份目录");
        java.nio.file.Path cur = svc.backupDir();
        if (java.nio.file.Files.isDirectory(cur)) {
            chooser.setInitialDirectory(cur.toFile());
        }
        java.io.File picked = chooser.showDialog(getScene() == null ? null : getScene().getWindow());
        if (picked == null) {
            return;
        }
        com.taskflow.core.BackupOpts.setCustomDir(picked.getAbsolutePath());
        refreshBackupPane();
    }

    private void openBackupDir() {
        try {
            java.nio.file.Path dir = svc.backupDir();
            java.awt.Desktop.getDesktop().open(dir.toFile());
        } catch (Exception e) {
            Dialogs.error("打不开备份目录：" + e.getMessage());
        }
    }

    /** 顶栏「备份还原」菜单用：不用先进设置页也能把备份目录打开。 */
    public void openBackupDirForUser() {
        openBackupDir();
    }

    private void saveBackupPrefs() {
        String raw = bkTimeField.getText() == null ? "" : bkTimeField.getText().trim();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^([01]?\\d|2[0-3])[:：]([0-5]?\\d)$").matcher(raw);
        if (!m.matches()) {
            Dialogs.error("备份时刻请按 HH:mm 填写，例如 20:00");
            return;
        }
        int h = Integer.parseInt(m.group(1));
        int min = Integer.parseInt(m.group(2));
        com.taskflow.core.BackupOpts.setSchedule(bkSchedule.isSelected(), h, min);
        refreshBackupPane();
        Dialogs.info("备份设置已保存：" + (bkSchedule.isSelected()
                ? "每天 " + String.format("%02d:%02d", h, min) + " 自动备份" : "已关闭定时备份"));
    }

    // ================= 流转规则 =================

    /** 查询下拉里“全部”用空串表示。 */
    private static final String RULE_ALL = "";

    /** 动作编码的常用建议（来自内置流程；用户也可手输新编码）。 */
    private static final String[] STANDARD_ACTIONS = {
            "START", "DEV_DONE", "SELF_PASS", "SELF_FAIL", "SUBMIT_TEST", "BACK_DEV",
            "TEST_PASS", "TEST_FAIL", "FIXED", "ACCEPT", "ACCEPT_FAIL", "REOPEN"
    };

    private void showRulePage() {
        if (rulePane == null) {
            rulePane = buildRulePane();
        }
        setCenter(rulePane);
        reloadRules();
    }

    private Node buildRulePane() {
        Label rTitle = new Label("流程规则");
        rTitle.getStyleClass().add("page-title");

        HBox head = new HBox(8, rTitle);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(12, 14, 0, 14));

        Label hint = new Label("规则决定任务详情页的操作按钮，停用即隐藏；源状态选「任意状态」可对所有状态生效。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(false);
        hint.setMinWidth(0);
        hint.setMaxWidth(Double.MAX_VALUE);

        rqKeyword = new TextField();
        rqKeyword.setPromptText("按钮名称 / 动作编码");
        rqKeyword.setPrefWidth(170);
        rqKeyword.setOnAction(e -> applyRuleQuery());
        rqFrom = statusFilterBox(true);
        rqTo = statusFilterBox(false);

        Button query = new Button("查询");
        query.getStyleClass().add("btn-primary");
        query.setMinWidth(Region.USE_PREF_SIZE);
        query.setOnAction(e -> applyRuleQuery());
        Button addBtn = new Button("+ 新增");
        addBtn.getStyleClass().add("btn-primary");
        addBtn.setMinWidth(Region.USE_PREF_SIZE);
        addBtn.setOnAction(e -> editRule(null));

        Region barSpacer = new Region();
        HBox.setHgrow(barSpacer, Priority.ALWAYS);
        HBox bar = new HBox(6, filterLabel("关键字"), rqKeyword,
                filterLabel("源状态"), rqFrom, filterLabel("目标状态"), rqTo,
                barSpacer, query, addBtn);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("filter-bar");

        ruleTable = buildRuleTable();

        rulePageSize = new javafx.scene.control.ComboBox<>();
        rulePageSize.getItems().addAll(8, 10, 20, 50);
        rulePageSize.setValue(8);
        rulePageSize.setPrefWidth(72);
        rulePageSize.valueProperty().addListener((o, a, b) -> applyRulePage(0));
        rulePrev = new Button("‹ 上一页");
        rulePrev.getStyleClass().add("btn-ghost");
        rulePrev.setOnAction(e -> applyRulePage(rulePageIndex - 1));
        ruleNext = new Button("下一页 ›");
        ruleNext.getStyleClass().add("btn-ghost");
        ruleNext.setOnAction(e -> applyRulePage(rulePageIndex + 1));
        rulePageInfo = new Label();
        rulePageInfo.getStyleClass().add("muted");
        ruleTotalInfo = new Label();
        ruleTotalInfo.getStyleClass().add("muted");
        Region pagerSpacer = new Region();
        HBox.setHgrow(pagerSpacer, Priority.ALWAYS);
        HBox pager = new HBox(6, new Label("每页"), rulePageSize, new Label("条"),
                pagerSpacer, rulePrev, rulePageInfo, ruleNext, ruleTotalInfo);
        pager.setAlignment(Pos.CENTER_LEFT);
        pager.getStyleClass().add("foot-bar");

        VBox box = new VBox(6, head, hint, bar, ruleTable, pager);
        VBox.setVgrow(ruleTable, Priority.ALWAYS);
        VBox.setMargin(hint, new Insets(0, 14, 4, 14));
        VBox.setMargin(bar, new Insets(0, 14, 6, 14));
        VBox.setMargin(ruleTable, new Insets(0, 14, 6, 14));
        hint.prefWidthProperty().bind(ruleTable.widthProperty().subtract(4));
        return box;
    }

    private TableView<Model.TransitionRule> buildRuleTable() {
        TableView<Model.TransitionRule> t = new TableView<>();
        t.getStyleClass().add("task-table");
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        t.setFixedCellSize(34);

        // 显示的是“当前顺序”而不是原始 sort_no（老数据全是 0，直接显示会一片 0）
        TableColumn<Model.TransitionRule, String> cSort = new TableColumn<>("顺序");
        cSort.setCellValueFactory(c -> new SimpleStringProperty(""));
        cSort.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : String.valueOf(getIndex() + 1));
            }
        });
        cSort.setPrefWidth(48);
        cSort.setStyle("-fx-alignment: CENTER;");

        TableColumn<Model.TransitionRule, String> cLabel = new TableColumn<>("按钮名称");
        cLabel.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().label()));
        cLabel.setPrefWidth(132);

        TableColumn<Model.TransitionRule, String> cAction = new TableColumn<>("动作编码");
        cAction.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().action()));
        cAction.setPrefWidth(132);

        TableColumn<Model.TransitionRule, String> cFrom = new TableColumn<>("源状态");
        cFrom.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().fromStatus()));
        cFrom.setPrefWidth(104);
        cFrom.setCellFactory(col -> statusCell(false));

        TableColumn<Model.TransitionRule, String> cArrow = new TableColumn<>("");
        cArrow.setCellValueFactory(c -> new SimpleStringProperty("→"));
        cArrow.setPrefWidth(24);

        TableColumn<Model.TransitionRule, String> cTo = new TableColumn<>("目标状态");
        cTo.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().toStatus()));
        cTo.setPrefWidth(104);
        cTo.setCellFactory(col -> statusCell(true));

        TableColumn<Model.TransitionRule, String> cRemark = new TableColumn<>("需原因");
        cRemark.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().needRemark() ? "是" : "否"));
        cRemark.setPrefWidth(56);
        cRemark.setStyle("-fx-alignment: CENTER;");

        TableColumn<Model.TransitionRule, String> cState = new TableColumn<>("状态");
        cState.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().enabled() ? "启用" : "停用"));
        cState.setPrefWidth(58);
        cState.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(v);
                    setStyle("-fx-text-fill: " + ("停用".equals(v) ? "#9aa3af" : "#16a34a")
                            + "; -fx-font-weight: bold;");
                }
            }
        });

        TableColumn<Model.TransitionRule, String> cTime = new TableColumn<>("创建日期");
        cTime.setCellValueFactory(c -> new SimpleStringProperty(datePart(c.getValue().createdAt())));
        cTime.setPrefWidth(92);

        t.getColumns().addAll(cSort, cLabel, cAction, cFrom, cArrow, cTo, cRemark, cState, cTime);

        t.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.TransitionRule> row =
                    new javafx.scene.control.TableRow<>() {
                        @Override
                        protected void updateItem(Model.TransitionRule r, boolean empty) {
                            super.updateItem(r, empty);
                            setStyle(!empty && r != null && !r.enabled() ? "-fx-opacity: 0.55;" : "");
                        }
                    };
            row.setOnMouseClicked(ev -> {
                if (ev.getClickCount() == 2 && !row.isEmpty()) {
                    editRule(row.getItem());
                }
            });
            row.itemProperty().addListener((o, a, r) ->
                    row.setContextMenu(r == null ? null : ruleMenu(row)));
            return row;
        });
        return t;
    }

    /** 源/目标状态单元格：只显示中文名并按状态色着色，完整 code 放悬浮提示；目标列加粗。 */
    private TableCell<Model.TransitionRule, String> statusCell(boolean bold) {
        return new TableCell<>() {
            @Override
            protected void updateItem(String code, boolean empty) {
                super.updateItem(code, empty);
                if (empty || code == null) {
                    setText(null);
                    setGraphic(null);
                    setTooltip(null);
                    setStyle("");
                    return;
                }
                setText(statusLabel(code));
                setTooltip(new javafx.scene.control.Tooltip(statusText(code)));
                String color = "*".equals(code) ? "#6b7280" : svc.statusColor(code);
                setStyle("-fx-text-fill: " + color + ";" + (bold ? " -fx-font-weight: bold;" : ""));
            }
        };
    }

    private ContextMenu ruleMenu(javafx.scene.control.TableRow<Model.TransitionRule> row) {
        Model.TransitionRule r = row.getItem();
        ContextMenu menu = new ContextMenu();
        MenuItem edit = new MenuItem("编辑");
        edit.setOnAction(e -> editRule(r));
        MenuItem toggle = new MenuItem(r.enabled() ? "停用" : "启用");
        toggle.setOnAction(e -> {
            try {
                svc.setTransitionEnabled(r.fromStatus(), r.action(), !r.enabled());
                reloadRules();
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        MenuItem del = new MenuItem("删除");
        del.setOnAction(e -> {
            if (!Dialogs.confirm("确定删除规则「" + r.label() + "」？\n删除后任务详情页对应按钮会消失，历史记录不受影响。")) {
                return;
            }
            try {
                svc.deleteTransition(r.fromStatus(), r.action());
                reloadRules();
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        MenuItem up = new MenuItem("上移");
        up.setOnAction(e -> {
            if (svc.moveTransition(r.fromStatus(), r.action(), -1)) {
                reloadRules();
                selectRule(r.fromStatus(), r.action());
            }
        });
        MenuItem down = new MenuItem("下移");
        down.setOnAction(e -> {
            if (svc.moveTransition(r.fromStatus(), r.action(), 1)) {
                reloadRules();
                selectRule(r.fromStatus(), r.action());
            }
        });
        up.setDisable(ruleTable.getItems().indexOf(r) <= 0);
        down.setDisable(ruleTable.getItems().indexOf(r) >= ruleTable.getItems().size() - 1);
        menu.getItems().addAll(edit, new javafx.scene.control.SeparatorMenuItem(), up, down,
                new javafx.scene.control.SeparatorMenuItem(), toggle,
                new javafx.scene.control.SeparatorMenuItem(), del);
        return menu;
    }

    /** 上移/下移后把选中行还定位回同一条规则，避免视线丢失。 */
    private void selectRule(String fromStatus, String action) {
        for (Model.TransitionRule r : ruleTable.getItems()) {
            if (r.fromStatus().equals(fromStatus) && r.action().equals(action)) {
                ruleTable.getSelectionModel().select(r);
                ruleTable.scrollTo(r);
                return;
            }
        }
    }

    /** 查询区的状态下拉：第一项“全部”，源状态额外提供“任意状态 *”。 */
    private javafx.scene.control.ComboBox<String> statusFilterBox(boolean withWildcard) {
        javafx.scene.control.ComboBox<String> cb = new javafx.scene.control.ComboBox<>();
        cb.getItems().add(RULE_ALL);
        if (withWildcard) {
            cb.getItems().add("*");
        }
        cb.getItems().addAll(svc.statusCodesForTransition());
        cb.setConverter(statusConverter());
        cb.setValue(RULE_ALL);
        cb.setPrefWidth(158);
        return cb;
    }

    /** 弹窗里的状态选择器：没有“全部”，源状态可含通配。 */
    private javafx.scene.control.ComboBox<String> statusPicker(boolean withWildcard) {
        javafx.scene.control.ComboBox<String> cb = new javafx.scene.control.ComboBox<>();
        if (withWildcard) {
            cb.getItems().add("*");
        }
        cb.getItems().addAll(svc.statusCodesForTransition());
        cb.setConverter(statusConverter());
        cb.setMaxWidth(Double.MAX_VALUE);
        return cb;
    }

    private javafx.util.StringConverter<String> statusConverter() {
        return new javafx.util.StringConverter<>() {
            @Override
            public String toString(String code) {
                if (code == null || code.isEmpty()) {
                    return "全部";
                }
                return statusText(code);
            }

            @Override
            public String fromString(String s) {
                return null;
            }
        };
    }

    private String statusText(String code) {
        if ("*".equals(code)) {
            return "任意状态（*）";
        }
        String dict = svc.dictName(TaskService.DICT_TASK_STATUS, code, "");
        String label = (dict == null || dict.isBlank())
                ? com.taskflow.core.Statuses.label(code) : dict;
        if (label == null || label.equals(code)) {
            return code;
        }
        return label + "（" + code + "）";
    }

    /** 表格里用的短名：只显示中文，不带 code。 */
    private String statusLabel(String code) {
        if ("*".equals(code)) {
            return "任意状态";
        }
        String dict = svc.dictName(TaskService.DICT_TASK_STATUS, code, "");
        if (dict != null && !dict.isBlank() && !dict.equals(code)) {
            return dict;
        }
        String builtin = com.taskflow.core.Statuses.label(code);
        return builtin == null || builtin.equals(code) ? code : builtin;
    }

    private void applyRuleQuery() {
        if (rqKeyword != null) {
            String t = rqKeyword.getText();
            if (t != null && !t.equals(t.trim())) {
                rqKeyword.setText(t.trim());
            }
        }
        rulePageIndex = 0;
        reloadRules();
    }

    private void reloadRules() {
        if (ruleTable == null) {
            return;
        }
        String kw = rqKeyword.getText() == null ? "" : rqKeyword.getText().trim().toLowerCase();
        String from = rqFrom.getValue() == null ? RULE_ALL : rqFrom.getValue();
        String to = rqTo.getValue() == null ? RULE_ALL : rqTo.getValue();
        ruleFiltered.clear();
        for (Model.TransitionRule r : svc.transitionRules()) {
            if (!kw.isEmpty()
                    && !(r.label() + " " + r.action()).toLowerCase().contains(kw)) {
                continue;
            }
            if (!RULE_ALL.equals(from) && !from.equals(r.fromStatus())) {
                continue;
            }
            if (!RULE_ALL.equals(to) && !to.equals(r.toStatus())) {
                continue;
            }
            ruleFiltered.add(r);
        }
        applyRulePage(rulePageIndex);
    }

    private void applyRulePage(int idx) {
        int size = rulePageSize.getValue() == null ? 8 : rulePageSize.getValue();
        int pages = Math.max(1, (ruleFiltered.size() + size - 1) / size);
        rulePageIndex = Math.min(Math.max(idx, 0), pages - 1);
        int from = rulePageIndex * size;
        int to = Math.min(from + size, ruleFiltered.size());
        ruleTable.setItems(FXCollections.observableArrayList(
                from >= to ? java.util.List.of() : ruleFiltered.subList(from, to)));
        rulePageInfo.setText("第 " + (rulePageIndex + 1) + " / " + pages + " 页");
        ruleTotalInfo.setText("共 " + ruleFiltered.size() + " 条");
        rulePrev.setDisable(rulePageIndex <= 0);
        ruleNext.setDisable(rulePageIndex >= pages - 1);
    }

    private int nextRuleSort() {
        int max = 0;
        for (Model.TransitionRule r : svc.transitionRules()) {
            max = Math.max(max, r.sortNo());
        }
        return max + 10;
    }

    /** 新增（r == null）或编辑一条流转规则。 */
    private void editRule(Model.TransitionRule r) {
        boolean isNew = r == null;
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                Dialogs.attach(new javafx.scene.control.Dialog<>());
        dialog.setTitle(isNew ? "新增流程规则" : "编辑流程规则");
        dialog.setHeaderText(null);
        javafx.scene.control.ButtonType ok = new javafx.scene.control.ButtonType(
                "保存", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, javafx.scene.control.ButtonType.CANCEL);

        TextField name = new TextField(isNew ? "" : r.label());
        name.setPromptText("详情页按钮上显示的文字，例如：提交检查");

        javafx.scene.control.ComboBox<String> action = new javafx.scene.control.ComboBox<>();
        action.setEditable(true);
        java.util.LinkedHashSet<String> codes = new java.util.LinkedHashSet<>();
        for (String a : STANDARD_ACTIONS) {
            codes.add(a);
        }
        for (Model.TransitionRule x : svc.transitionRules()) {
            codes.add(x.action());
        }
        action.getItems().addAll(codes);
        if (!isNew) {
            action.getEditor().setText(r.action());
        }
        action.setMaxWidth(Double.MAX_VALUE);

        javafx.scene.control.ComboBox<String> from = statusPicker(true);
        javafx.scene.control.ComboBox<String> to = statusPicker(false);
        if (isNew) {
            from.setValue("*");
            to.setValue(com.taskflow.core.Statuses.TODO);
        } else {
            from.setValue(r.fromStatus());
            to.setValue(r.toStatus());
        }

        TextField sort = new TextField(isNew ? String.valueOf(nextRuleSort()) : String.valueOf(r.sortNo()));

        javafx.scene.control.CheckBox needRemark = new javafx.scene.control.CheckBox("执行时必须填写原因");
        needRemark.setSelected(!isNew && r.needRemark());
        javafx.scene.control.CheckBox enabled = new javafx.scene.control.CheckBox("启用该规则（停用后按钮隐藏）");
        enabled.setSelected(isNew || r.enabled());
        VBox checks = new VBox(8, needRemark, enabled);

        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(10);
        grid.setVgap(9);
        grid.setPadding(new Insets(8, 4, 4, 4));
        grid.add(new Label("按钮名称 *"), 0, 0);
        grid.add(name, 1, 0);
        grid.add(new Label("动作编码 *"), 0, 1);
        grid.add(action, 1, 1);
        grid.add(new Label("源状态 *"), 0, 2);
        grid.add(from, 1, 2);
        grid.add(new Label("目标状态 *"), 0, 3);
        grid.add(to, 1, 3);
        grid.add(new Label("排序"), 0, 4);
        grid.add(sort, 1, 4);
        grid.add(new Label("选项"), 0, 5);
        grid.add(checks, 1, 5);
        javafx.scene.layout.GridPane.setHgrow(name, Priority.ALWAYS);
        javafx.scene.layout.GridPane.setHgrow(action, Priority.ALWAYS);
        javafx.scene.layout.GridPane.setHgrow(from, Priority.ALWAYS);
        javafx.scene.layout.GridPane.setHgrow(to, Priority.ALWAYS);
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().setPrefWidth(460);

        // 点「保存」先在弹窗内校验，不通过就保持弹窗打开，避免把用户刚填的内容整体丢掉
        javafx.scene.Node okBtn = dialog.getDialogPane().lookupButton(ok);
        okBtn.addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            String label = name.getText() == null ? "" : name.getText().trim();
            String code = action.getEditor() == null || action.getEditor().getText() == null
                    ? "" : action.getEditor().getText().trim();
            String err = null;
            if (label.isEmpty()) {
                err = "请填写按钮名称";
            } else if (code.isEmpty()) {
                err = "请填写动作编码";
            } else if (!code.matches("[A-Za-z][A-Za-z0-9_]*")) {
                err = "动作编码只能用字母、数字、下划线，且以字母开头，例如：SUBMIT_TEST";
            } else if (from.getValue() == null || from.getValue().isBlank()) {
                err = "请选择源状态";
            } else if (to.getValue() == null || to.getValue().isBlank()) {
                err = "请选择目标状态";
            }
            if (err == null) {
                for (Model.TransitionRule x : svc.transitionRules()) {
                    boolean sameKey = x.fromStatus().equals(from.getValue()) && x.action().equals(code);
                    boolean self = !isNew && x.fromStatus().equals(r.fromStatus())
                            && x.action().equals(r.action());
                    if (sameKey && !self) {
                        err = "源状态「" + com.taskflow.core.Statuses.label(from.getValue())
                                + "」下已经有动作编码 " + code + " 的规则了";
                        break;
                    }
                }
            }
            if (err != null) {
                ev.consume();
                Dialogs.error(err);
            }
        });

        java.util.Optional<javafx.scene.control.ButtonType> ans = dialog.showAndWait();
        if (ans.isEmpty() || ans.get() != ok) {
            return;
        }
        int sortNo = 0;
        try {
            sortNo = Integer.parseInt(sort.getText().trim());
        } catch (NumberFormatException ignored) {
            sortNo = 0;
        }
        String actionCode = action.getEditor() == null ? "" : action.getEditor().getText();
        try {
            svc.saveTransition(
                    isNew ? null : r.fromStatus(),
                    isNew ? null : r.action(),
                    from.getValue(), actionCode, to.getValue(), name.getText(),
                    needRemark.isSelected(), enabled.isSelected(), sortNo);
            rulePageIndex = isNew ? Integer.MAX_VALUE : rulePageIndex;
            reloadRules();
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    // ================= 人员名单 =================

    /** 人员名单页签（设置第 12 项，索引 11）。 */
    public static final int PEOPLE_INDEX = 11;

    /** 个人中心页签（设置第 13 项，索引 12）。 */
    public static final int ACCOUNT_INDEX = 12;

    private Node peoplePane;
    private TableView<Model.Person> peopleTable;

    private void showPeoplePage() {
        if (peoplePane == null) {
            peoplePane = buildPeoplePane();
        }
        setCenter(peoplePane);
        reloadPeople();
    }

    private Node buildPeoplePane() {
        Label t = new Label("人员名单");
        t.getStyleClass().add("page-title");
        Label hint = new Label("负责人、发布人从这里选，同一个名字只写一种写法。只有姓名必填，"
                + "部门 / 岗位 / 性别可以慢慢补。删人时如果还有任务挂着他，会改成「停用」而不是真删，历史记录不变。\n"
                + "你自己不在这里出现：系统已经把你固定放在名单 0 号位，新增任务时负责人留空就默认是你。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        peopleTable = new TableView<>();
        peopleTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        peopleTable.setPlaceholder(new Label(
                "名单还是空的：点「从任务里补全名单」一键把历史任务里出现过的名字收进来"));
        peopleTable.getColumns().addAll(
                personColumn("姓名", 110, p -> p.name()),
                personColumn("部门", 110, p -> p.department()),
                personColumn("岗位", 110, p -> p.role()),
                personColumn("性别", 60, p -> p.gender()),
                personColumn("联系方式", 130, p -> p.phone()),
                personColumn("状态", 70, p -> p.active() ? "在用" : "已停用"));
        peopleTable.setRowFactory(tv -> {
            javafx.scene.control.TableRow<Model.Person> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    personDialog(row.getItem());
                }
            });
            return row;
        });

        Button add = new Button("+ 新增人员");
        add.getStyleClass().add("btn-primary");
        add.setOnAction(e -> personDialog(null));

        Button edit = new Button("编辑");
        edit.getStyleClass().add("btn-ghost");
        edit.setOnAction(e -> {
            Model.Person p = peopleTable.getSelectionModel().getSelectedItem();
            if (p == null) {
                Dialogs.info("先在列表里选一个人");
                return;
            }
            personDialog(p);
        });

        Button del = new Button("删除 / 停用");
        del.getStyleClass().add("btn-ghost");
        del.setOnAction(e -> {
            Model.Person p = peopleTable.getSelectionModel().getSelectedItem();
            if (p == null) {
                Dialogs.info("先在列表里选一个人");
                return;
            }
            if (!Dialogs.confirm("确定要删掉「" + p.name() + "」吗？\n\n"
                    + "如果还有任务挂在他名下，会自动改成「停用」——历史记录里的名字不会消失，只是以后选不到。")) {
                return;
            }
            try {
                boolean removed = svc.removePerson(p.id());
                reloadPeople();
                Dialogs.info(removed ? "已删除。" : "还有任务挂着他，已改为「停用」。");
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });

        Button backfill = new Button("从任务里补全名单");
        backfill.getStyleClass().add("btn-ghost");
        backfill.setOnAction(e -> {
            int n = svc.backfillPeople();
            reloadPeople();
            Dialogs.info(n == 0 ? "没有新名字，名单已经全了。" : "补进来 " + n + " 个人。");
        });

        Button tidy = new Button("整理名单");
        tidy.getStyleClass().add("btn-ghost");
        tidy.setOnAction(e -> {
            if (!Dialogs.confirm("会去掉名字首尾空格、把同名合并成一条，任务里的引用一起改。继续？")) {
                return;
            }
            int n = svc.normalizePeople();
            reloadPeople();
            Dialogs.info(n == 0 ? "名单很干净，没有需要合并的。" : "合并了 " + n + " 条重复。");
        });

        Button importBtn = new Button("从 Excel 导入");
        importBtn.getStyleClass().add("btn-ghost");
        importBtn.setOnAction(e -> importPeopleDialog());

        Button exportBtn = new Button("导出名单");
        exportBtn.getStyleClass().add("btn-ghost");
        exportBtn.setOnAction(e -> exportPeopleDialog(false));

        Button templateBtn = new Button("下载模板");
        templateBtn.getStyleClass().add("btn-ghost");
        templateBtn.setOnAction(e -> exportPeopleDialog(true));

        HBox bar = new HBox(8, add, edit, del, backfill, tidy, importBtn, exportBtn, templateBtn);
        bar.setAlignment(Pos.CENTER_LEFT);

        Label tip = new Label("双击一行也能编辑。名单改动只影响以后能选到什么，不会改写历史任务上的文字。");
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);

        VBox box = new VBox(10, t, hint, bar, peopleTable, tip);
        VBox.setVgrow(peopleTable, Priority.ALWAYS);
        box.setPadding(new Insets(12, 14, 14, 14));
        return box;
    }

    private javafx.scene.control.TableColumn<Model.Person, String> personColumn(
            String title, double width, java.util.function.Function<Model.Person, String> getter) {
        javafx.scene.control.TableColumn<Model.Person, String> c =
                new javafx.scene.control.TableColumn<>(title);
        c.setPrefWidth(width);
        c.setCellValueFactory(d -> {
            String v = getter.apply(d.getValue());
            return new javafx.beans.property.SimpleStringProperty(v == null ? "" : v);
        });
        return c;
    }

    /** 导名单：template=true 只出一个带示例的空白模板。 */
    private void exportPeopleDialog(boolean template) {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle(template ? "保存人员模板" : "导出人员名单");
        chooser.getExtensionFilters().add(
                new javafx.stage.FileChooser.ExtensionFilter("Excel 工作簿 (*.xlsx)", "*.xlsx"));
        chooser.setInitialFileName(template ? "人员导入模板.xlsx"
                : "人员名单_" + java.time.LocalDate.now() + ".xlsx");
        java.io.File file = chooser.showSaveDialog(getScene() == null ? null : getScene().getWindow());
        if (file == null) {
            return;
        }
        java.nio.file.Path target = file.toPath();
        if (!target.toString().toLowerCase().endsWith(".xlsx")) {
            target = java.nio.file.Path.of(file.getAbsolutePath() + ".xlsx");
        }
        try {
            if (template) {
                account().exportPeopleTemplate(target);
            } else {
                account().exportPeople(target);
            }
            Dialogs.info((template ? "模板已保存到\n" : "已导出 " + svc.people(true).size() + " 人到\n")
                    + target.toAbsolutePath());
        } catch (Exception ex) {
            Dialogs.error("导出失败：" + ex.getMessage());
        }
    }

    /** 从 xlsx 导人员：先问清楚要不要先看结果，再一次性写库。 */
    private void importPeopleDialog() {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle("导入人员名单");
        chooser.getExtensionFilters().add(
                new javafx.stage.FileChooser.ExtensionFilter("Excel 工作簿 (*.xlsx)", "*.xlsx"));
        java.io.File file = chooser.showOpenDialog(getScene() == null ? null : getScene().getWindow());
        if (file == null) {
            return;
        }
        try {
            int n = account().importPeople(file.toPath());
            reloadPeople();
            Dialogs.info(n == 0
                    ? "一行都没导进来：检查第一行是不是「姓名」表头，或名字列是不是空的。"
                    : "导入完成，新增 / 更新共 " + n + " 人。同名的人只覆盖了非空字段，表格里空着的格子没动原有资料。");
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
        } catch (Exception ex) {
            Dialogs.error("导入失败：" + ex.getMessage());
        }
    }

    private void reloadPeople() {        if (peopleTable == null) {
            return;
        }
        Model.Person sel = peopleTable.getSelectionModel().getSelectedItem();
        long keep = sel == null ? -1 : sel.id();
        peopleTable.getItems().setAll(svc.people(true));
        if (keep > 0) {
            for (Model.Person p : peopleTable.getItems()) {
                if (p.id() == keep) {
                    peopleTable.getSelectionModel().select(p);
                    break;
                }
            }
        }
    }

    /** 新增（p=null）或编辑一个人。 */
    private void personDialog(Model.Person p) {
        boolean isNew = p == null;
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d =
                Dialogs.attach(new javafx.scene.control.Dialog<>());
        d.setTitle(isNew ? "新增人员" : "编辑人员");
        d.setHeaderText(isNew ? "只有姓名必填，其它可以以后再补"
                : "改完只影响以后下拉能选到什么，不会改写历史任务上的文字");
        javafx.scene.control.ButtonType ok = new javafx.scene.control.ButtonType("保存",
                javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, javafx.scene.control.ButtonType.CANCEL);

        TextField name = new TextField(isNew ? "" : p.name());
        TextField dep = new TextField(isNew ? "" : p.department());
        TextField role = new TextField(isNew ? "" : p.role());
        javafx.scene.control.ComboBox<String> gender = new javafx.scene.control.ComboBox<>();
        gender.getItems().addAll("", "男", "女");
        gender.setValue(isNew || p.gender() == null ? "" : p.gender());
        TextField phone = new TextField(isNew ? "" : p.phone());
        javafx.scene.control.CheckBox active = new javafx.scene.control.CheckBox("在用（取消勾选＝停用）");
        active.setSelected(isNew || p.active());

        javafx.scene.layout.GridPane g = new javafx.scene.layout.GridPane();
        g.setHgap(10);
        g.setVgap(8);
        int row = 0;
        g.add(new Label("姓名 *"), 0, row);
        g.add(name, 1, row++);
        g.add(new Label("部门"), 0, row);
        g.add(dep, 1, row++);
        g.add(new Label("岗位"), 0, row);
        g.add(role, 1, row++);
        g.add(new Label("性别"), 0, row);
        g.add(gender, 1, row++);
        g.add(new Label("联系方式"), 0, row);
        g.add(phone, 1, row++);
        g.add(new Label("状态"), 0, row);
        g.add(active, 1, row);
        name.setPrefWidth(230);

        javafx.scene.control.ScrollPane spd = new javafx.scene.control.ScrollPane(g);
        spd.setFitToWidth(true);
        spd.setPrefHeight(250);
        d.getDialogPane().setContent(spd);
        d.getDialogPane().setPrefWidth(400);
        javafx.application.Platform.runLater(name::requestFocus);

        java.util.Optional<javafx.scene.control.ButtonType> r = d.showAndWait();
        if (r.isEmpty() || r.get() != ok) {
            return;
        }
        try {
            if (isNew) {
                svc.addPerson(name.getText(), phone.getText(), role.getText(), dep.getText(),
                        gender.getValue());
            } else {
                svc.updatePerson(p.id(), name.getText(), phone.getText(), role.getText(), dep.getText(),
                        gender.getValue(), active.isSelected());
            }
            reloadPeople();
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    // ================= 个人中心 =================

    private Node accountPane;
    private TextField acReal;
    private TextField acPhone;
    private TextField acEmail;
    private javafx.scene.control.CheckBox acRemember;
    private PasswordField acRememberPwd;
    private javafx.scene.control.Spinner<Integer> acVerifyDays;
    private Label acVerifyStatus;
    private PasswordField acOldPwd;
    private PasswordField acNewPwd;
    private PasswordField acNewPwd2;
    private PasswordField acOldPhrase;
    private PasswordField acNewPhrase;
    private TextField acHint;
    private javafx.scene.control.TextArea acLogs;

    private void showAccountPage() {
        if (accountPane == null) {
            accountPane = buildAccountPane();
        }
        setCenter(accountPane);
        refreshAccountPane();
    }

    private Node buildAccountPane() {
        Label t = new Label("个人中心");
        t.getStyleClass().add("page-title");
        Label hint = new Label("这台机器上的账号资料。密码只存哈希，忘了只能用密保口令重置 —— "
                + "密保口令也忘了，就只能删掉数据库重新开始，所以提示语写个只有你自己看得懂的。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        // ---- 个人信息 ----
        acReal = new TextField();
        acReal.setPromptText("真实姓名，填了会同步进人员名单");
        acPhone = new TextField();
        acPhone.setPromptText("手机号，可空");
        acEmail = new TextField();
        acEmail.setPromptText("邮箱，可空");
        Button saveProfile = new Button("保存资料");
        saveProfile.getStyleClass().add("btn-primary");
        saveProfile.setOnAction(e -> {
            try {
                account().updateProfile(acReal.getText(), acPhone.getText(), acEmail.getText());
                // 名字变了，「我的」快捷视图按它筛，顺手同步到行为页的“我的名字”
                if (prefs != null && acReal.getText() != null && !acReal.getText().isBlank()) {
                    prefs.put(KEY_ME, acReal.getText().trim());
                    if (bhMe != null) {
                        bhMe.setText(acReal.getText().trim());
                    }
                }
                // 人员名单里 id=0 的自己也跟着改名
                try {
                    svc.ensureSelf(acReal.getText());
                } catch (RuntimeException ignored) {
                    // 名单更新失败不影响资料保存
                }
                refreshAccountPane();
                Dialogs.info("资料已保存。");
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        javafx.scene.layout.GridPane pg = new javafx.scene.layout.GridPane();
        pg.setHgap(10);
        pg.setVgap(8);
        pg.add(new Label("真实姓名"), 0, 0);
        pg.add(acReal, 1, 0);
        pg.add(new Label("手机"), 0, 1);
        pg.add(acPhone, 1, 1);
        pg.add(new Label("邮箱"), 0, 2);
        pg.add(acEmail, 1, 2);
        acReal.setPrefWidth(240);
        acPhone.setPrefWidth(240);
        acEmail.setPrefWidth(240);
        VBox profileBox = new VBox(8, sectionTitle("个人信息"), pg, saveProfile);
        profileBox.getStyleClass().add("settings-card");

        // ---- 免密登录与强制复核 ----
        acRemember = new javafx.scene.control.CheckBox(
                "免密登录：这段时间内打开不输密码。取消勾选就是每次都要输。");
        acVerifyDays = new javafx.scene.control.Spinner<>(1, 90, 30);
        acVerifyDays.setEditable(true);
        acVerifyDays.setPrefWidth(90);
        acRememberPwd = new PasswordField();
        acRememberPwd.setPromptText("改免密设置要验一次密码");
        acRememberPwd.setPrefWidth(220);
        acVerifyStatus = new Label();
        acVerifyStatus.getStyleClass().add("muted");
        acVerifyStatus.setWrapText(true);

        Button saveRemember = new Button("保存免密设置");
        saveRemember.getStyleClass().add("btn-primary");
        saveRemember.setOnAction(e -> {
            try {
                account().setVerifyDays(acVerifyDays.getValue());
                account().setRemember(acRemember.isSelected(), acRememberPwd.getText());
                acRememberPwd.clear();
                refreshAccountPane();
                Dialogs.info(acRemember.isSelected()
                        ? "已开启免密登录，最多 " + account().profile().verifyDays() + " 天后强制再验一次密码。"
                        : "已关闭免密登录，下次启动要输密码。");
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        Button verifyNow = new Button("现在就验一次密码");
        verifyNow.getStyleClass().add("btn-ghost");
        verifyNow.setOnAction(e -> {
            if (!passwordPrompt("验证当前密码", "验证过了，免密期从今天重新开始算。")) {
                return;
            }
            refreshAccountPane();
        });

        HBox daysRow = new HBox(8, new Label("复核周期"), acVerifyDays, new Label("天（最多 90 天）"));
        daysRow.setAlignment(Pos.CENTER_LEFT);
        HBox pwdRow = new HBox(8, acRememberPwd, saveRemember, verifyNow);
        pwdRow.setAlignment(Pos.CENTER_LEFT);
        Label verifyTip = new Label("为什么还要强制复核：系统里存的是客户的服务器地址和口令，"
                + "笔记本丢了、被同事借用，免密就等于没有门。所以免密只能省「日常输入」，不能永久免。");
        verifyTip.getStyleClass().add("muted");
        verifyTip.setWrapText(true);
        VBox rememberBox = new VBox(8, sectionTitle("免密登录与强制复核"),
                acRemember, acVerifyStatus, daysRow, pwdRow, verifyTip);
        rememberBox.getStyleClass().add("settings-card");

        // ---- 修改密码 ----
        acOldPwd = new PasswordField();
        acOldPwd.setPromptText("原密码");
        acNewPwd = new PasswordField();
        acNewPwd.setPromptText("新密码，至少 8 位");
        acNewPwd2 = new PasswordField();
        acNewPwd2.setPromptText("再输一遍");
        Button savePwd = new Button("修改密码");
        savePwd.getStyleClass().add("btn-primary");
        savePwd.setOnAction(e -> {
            try {
                if (!java.util.Objects.equals(acNewPwd.getText(), acNewPwd2.getText())) {
                    throw new DomainException("两次输入的新密码不一样");
                }
                account().changePassword(acOldPwd.getText(), acNewPwd.getText());
                acOldPwd.clear();
                acNewPwd.clear();
                acNewPwd2.clear();
                Dialogs.info("密码已修改，下次登录用新密码。");
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        HBox pwd3 = new HBox(8, acOldPwd, acNewPwd, acNewPwd2, savePwd);
        pwd3.setAlignment(Pos.CENTER_LEFT);
        acOldPwd.setPrefWidth(150);
        acNewPwd.setPrefWidth(150);
        acNewPwd2.setPrefWidth(150);
        VBox pwdBox = new VBox(8, sectionTitle("修改密码"), pwd3);
        pwdBox.getStyleClass().add("settings-card");

        // ---- 修改密保口令 ----
        acOldPhrase = new PasswordField();
        acOldPhrase.setPromptText("原密保口令");
        acNewPhrase = new PasswordField();
        acNewPhrase.setPromptText("新密保口令，至少 6 位");
        acHint = new TextField();
        acHint.setPromptText("提示语，忘记密码时会显示这句");
        Button savePhrase = new Button("修改密保");
        savePhrase.getStyleClass().add("btn-primary");
        savePhrase.setOnAction(e -> {
            try {
                account().changePhrase(acOldPhrase.getText(), acNewPhrase.getText(), acHint.getText());
                acOldPhrase.clear();
                acNewPhrase.clear();
                refreshAccountPane();
                Dialogs.info("密保口令已更新。");
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        HBox phraseRow = new HBox(8, acOldPhrase, acNewPhrase, acHint, savePhrase);
        phraseRow.setAlignment(Pos.CENTER_LEFT);
        acOldPhrase.setPrefWidth(140);
        acNewPhrase.setPrefWidth(150);
        acHint.setPrefWidth(220);
        VBox phraseBox = new VBox(8, sectionTitle("密保口令（忘记密码时唯一的自救通道）"), phraseRow);
        phraseBox.getStyleClass().add("settings-card");

        // ---- 登录记录 ----
        acLogs = new javafx.scene.control.TextArea();
        acLogs.setEditable(false);
        acLogs.setPrefRowCount(5);
        acLogs.setStyle("-fx-font-family: Consolas, monospace;");
        Button refreshLogs = new Button("刷新");
        refreshLogs.getStyleClass().add("btn-ghost");
        refreshLogs.setOnAction(e -> refreshLogs());
        VBox logBox = new VBox(8, sectionTitle("最近的登录记录"), acLogs, refreshLogs);
        logBox.getStyleClass().add("settings-card");

        VBox box = new VBox(12, t, hint, profileBox, rememberBox, pwdBox, phraseBox, logBox);
        box.setPadding(new Insets(12, 14, 14, 14));
        javafx.scene.control.ScrollPane sp = new javafx.scene.control.ScrollPane(box);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("edge-to-edge");
        box.maxWidthProperty().bind(sp.widthProperty().subtract(24));
        return sp;
    }

    private void refreshAccountPane() {
        if (acReal == null) {
            return;
        }
        try {
            Model.Profile p = account().profile();
            acReal.setText(p.realName());
            acPhone.setText(p.phone());
            acEmail.setText(p.email());
            acRemember.setSelected(p.remember());
            acVerifyDays.getValueFactory().setValue(Math.max(1, Math.min(90, p.verifyDays())));
            acHint.setText(account().phraseHint(p.username()));
            long left = account().daysUntilRecheck();
            String who = p.username() + (p.realName().isBlank() ? "" : "（" + p.realName() + "）");
            if (!p.remember()) {
                acVerifyStatus.setText("当前账号 " + who + "：免密登录未开启，每次启动都要输密码。");
            } else if (left <= 0) {
                acVerifyStatus.setText("当前账号 " + who + "：上一次验证已超过 " + p.verifyDays()
                        + " 天，下次启动会用密码拦一次。");
            } else {
                acVerifyStatus.setText("当前账号 " + who + "：免密有效，还有 " + left + " 天到期（到期后强制验密码）。");
            }
            refreshLogs();
        } catch (DomainException ex) {
            acVerifyStatus.setText("读不到账号资料：" + ex.getMessage());
        }
    }

    private void refreshLogs() {
        if (acLogs == null) {
            return;
        }
        try {
            java.util.List<String> rows = account().recentLogins(8);
            acLogs.setText(rows.isEmpty() ? "（还没有记录）" : String.join("\n", rows));
        } catch (DomainException ex) {
            acLogs.setText("读不到登录记录：" + ex.getMessage());
        }
    }

    // ================= 数据维护 =================

    /** 数据维护页签（设置第 14 项，索引 13）。 */
    public static final int DATA_INDEX = 13;

    private Node dataPane;
    private Label dataRoundInfo;
    private Label dataRoundCal;

    private void showDataPage() {
        if (dataPane == null) {
            dataPane = buildDataPane();
        }
        setCenter(dataPane);
        refreshDataPane();
    }

    private Node buildDataPane() {
        Label t = new Label("数据维护");
        t.getStyleClass().add("page-title");
        Label hint = new Label("补数据、收拾脏账的地方。这里只动下面写明白的那几类记录，别的一概不碰。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        dataRoundInfo = new Label("");
        dataRoundInfo.setWrapText(true);
        Button backfill = new Button("补记为通过");
        backfill.getStyleClass().add("btn-primary");
        backfill.setTooltip(new javafx.scene.control.Tooltip(
                "任务已经验收/完成、最后一轮结果却空着的那几轮，补记成「通过」；中间几轮当时过没过无从得知，不动"));
        backfill.setOnAction(e -> {
            int n = svc.backfillRoundsOfClosedTasks();
            refreshDataPane();
            Dialogs.info(n == 0 ? "没有可补记的轮次。" : "已把 " + n + " 轮补记成「通过」。");
            if (afterRestore != null) {
                afterRestore.run();
            }
        });
        Button refresh = new Button("刷新");
        refresh.getStyleClass().add("btn-ghost");
        refresh.setOnAction(e -> refreshDataPane());
        HBox row = new HBox(8, backfill, refresh);
        row.setAlignment(Pos.CENTER_LEFT);
        VBox roundBox = new VBox(8, sectionTitle("提交轮次结果"), dataRoundInfo, row);
        roundBox.getStyleClass().add("settings-card");

        // 第二张：按状态历史校准。比"按任务状态猜"硬：日志里每一次「测试中→修复中」就是一轮没过
        dataRoundCal = new Label("");
        dataRoundCal.setWrapText(true);
        Button calibrate = new Button("按状态历史定结果");
        calibrate.getStyleClass().add("btn-primary");
        calibrate.setTooltip(new javafx.scene.control.Tooltip(
                "日志里「检查中 → 待确认」那一轮算通过、「检查中 → 返工中」那一轮算不通过；日志和轮次对不上的任务跳过，不猜"));
        calibrate.setOnAction(e -> {
            int n = svc.calibrateRoundResults();
            refreshDataPane();
            Dialogs.info(n == 0 ? "没有能校准的轮次。" : "按状态历史校准了 " + n + " 轮结果。");
            if (afterRestore != null) {
                afterRestore.run();
            }
        });
        Button refresh2 = new Button("刷新");
        refresh2.getStyleClass().add("btn-ghost");
        refresh2.setOnAction(e -> refreshDataPane());
        HBox row2 = new HBox(8, calibrate, refresh2);
        row2.setAlignment(Pos.CENTER_LEFT);
        VBox calBox = new VBox(8, sectionTitle("按状态历史校准轮次结果"), dataRoundCal, row2);
        calBox.getStyleClass().add("settings-card");

        // 第三张：附件中心。散在各条任务里的附件，这里能一次看全、按任务归堆
        Label attHint = new Label("全部任务的附件都在这里：按任务分组看，能直接定位到那条任务，"
                + "也能顺手清掉不用的文件。");
        attHint.getStyleClass().add("muted");
        attHint.setWrapText(true);
        Button attBtn = new Button("打开附件中心…");
        attBtn.getStyleClass().add("btn-primary");
        attBtn.setOnAction(e -> Dialogs.attachmentCenter(svc, task -> { }));
        HBox row3 = new HBox(8, attBtn);
        row3.setAlignment(Pos.CENTER_LEFT);
        VBox attBox = new VBox(8, sectionTitle("附件与文件"), attHint, row3);
        attBox.getStyleClass().add("settings-card");

        VBox box = new VBox(12, t, hint, roundBox, calBox, attBox);
        box.setPadding(new Insets(12, 14, 14, 14));
        javafx.scene.control.ScrollPane sp = new javafx.scene.control.ScrollPane(box);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(javafx.scene.control.ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("edge-to-edge");
        box.maxWidthProperty().bind(sp.widthProperty().subtract(24));

        // 自动化验证：-Dtaskflow.preview.backfill=<png> 直接走一次「补记历史轮次结果」的完整回调链
        // （按钮 → 刷新本页 → afterRestore 全局刷新），不弹提示框，用于回归"点一下就崩"这类问题
        String backShot = System.getProperty("taskflow.preview.backfill");
        if (backShot != null && !backShot.isBlank()) {
            javafx.application.Platform.runLater(() -> {
                int done = svc.backfillRoundsOfClosedTasks();
                refreshDataPane();
                if (afterRestore != null) {
                    afterRestore.run();
                }
                System.out.println("[Backfill] rows=" + done);
                System.out.flush();
                Screenshot.saveScene(getScene(), backShot);
                Runtime.getRuntime().halt(0);
            });
        }

        // 自动化验证：-Dtaskflow.preview.calibrate=<png> 进页面直接跑一次校准并截图（不弹提示框）
        String calShot = System.getProperty("taskflow.preview.calibrate");
        if (calShot != null && !calShot.isBlank()) {
            javafx.application.Platform.runLater(() -> {
                int done = svc.calibrateRoundResults();
                refreshDataPane();
                System.out.println("[Calibrate] rows=" + done);
                System.out.flush();
                Screenshot.saveScene(getScene(), calShot);
                Runtime.getRuntime().halt(0);
            });
        }
        return sp;
    }

    private void refreshDataPane() {
        if (dataRoundInfo == null) {
            return;
        }
        int n = svc.pendingRoundsOfClosedTasks();
        dataRoundInfo.setText(n == 0
                ? "没有缺结果的轮次：每次提交的结果都记着了。"
                : "有 " + n + " 轮「任务已经确认 / 完成，检查结果却空着」。这类可以放心补记成「通过」"
                  + "—— 任务能确认完成，说明检查那一关是过了的。中间那几轮当时过没过无从得知，"
                  + "这里不动，去任务详情里用「改结果」手工定。");
        if (dataRoundCal != null) {
            int m = svc.calibratableRounds();
            dataRoundCal.setText(m == 0
                    ? "没有能从状态历史定出结果的空轮次。"
                    : "有 " + m + " 轮能从状态历史定出结果：日志里「检查中 → 待确认」的那一轮是通过，"
                      + "「检查中 → 返工中」的那一轮是不通过。只写还空着的，已经记过的不覆盖。"
                      + "日志和轮次对不上的任务会跳过，不猜。");
        }
    }

    /** 弹一个只有密码框的小窗，验过返回 true。 */
    private boolean passwordPrompt(String title, String doneMessage) {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d =
                Dialogs.attach(new javafx.scene.control.Dialog<>());
        d.setTitle(title);
        d.setHeaderText("输入当前密码");
        javafx.scene.control.ButtonType ok = new javafx.scene.control.ButtonType("确定",
                javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, javafx.scene.control.ButtonType.CANCEL);
        PasswordField pwd = new PasswordField();
        pwd.setPromptText("密码");
        pwd.setPrefWidth(240);
        VBox v = new VBox(8, pwd);
        d.getDialogPane().setContent(v);
        javafx.application.Platform.runLater(pwd::requestFocus);
        java.util.Optional<javafx.scene.control.ButtonType> r = d.showAndWait();
        if (r.isEmpty() || r.get() != ok) {
            return false;
        }
        try {
            if (!account().verifyPassword(pwd.getText())) {
                Dialogs.error("密码不对");
                return false;
            }
            account().markVerifiedNow();
            Dialogs.info(doneMessage);
            return true;
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
            return false;
        }
    }
}
