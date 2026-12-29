package com.taskflow.ui;

import com.taskflow.core.DomainException;
import com.taskflow.core.Model;
import com.taskflow.core.Statuses;

import com.taskflow.db.TaskDao;
import com.taskflow.service.TaskService;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SeparatorMenuItem;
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

import java.util.List;
import java.util.Map;

/**
 * 主界面，Web 后台风格：
 * 左侧状态导航（带数量）→ 顶部筛选栏 → 中间任务表格 → 双击行弹出详情与流转记录。
 * 默认不显示已完成，其余状态按需切换，不再一次性平铺 8 列。
 */
public final class MainWindow extends BorderPane {

    private static final String ALL = "";

    private final TaskService svc;
    /** 每页条数、默认排序这些界面偏好。 */
    private final UiPrefs prefs;
    /** 登录用的账号服务；自动化冒烟时为 null（走免登录分支）。 */
    private com.taskflow.service.AccountService account;

    private final TableView<Model.Task> table = new TableView<>();
    /**
     * 表格外面那层白底容器。列表区实际有多宽以它为准：
     * Pane 布局时会把 table 重新缩到自身的首选宽度（也就是列宽之和），
     * 所以「容器已经变宽、表格还没跟上」的那一瞬间如果按 table.getWidth() 分列宽，
     * 就会把总和锁在旧值上，右侧永远留一条白边（弹窗关掉、窗口拉宽之后最容易踩）。
     */
    private javafx.scene.layout.Pane tableHost;
    /** 星标任务 id（存偏好文件，不占数据库字段；单机台账够用且不动表结构）。 */
    private final java.util.LinkedHashSet<Long> starredIds = new java.util.LinkedHashSet<>();
    private final TextField searchField = new TextField();
    private final TextField requesterField = new TextField();
    private final TextField ownerField = new TextField();
    private final ComboBox<String> branchFilter = new ComboBox<>();
    private final CheckBox onlyOverdue = new CheckBox("仅看逾期");
    /** 只显示没填计划完成日的任务：排期漏掉的那些，最容易烂在列表里。 */
    private final CheckBox noPlanOnly = new CheckBox("仅看未排期");
    private final java.util.List<String> branchCodes = new java.util.ArrayList<>();
    private final TextField dateFrom = new TextField();
    private final TextField dateTo = new TextField();
    private final CheckBox showDone = new CheckBox("含已完成");
    /** 这次查询是不是带了搜索词：搜索时已完成也要一起搜，否则刚做完的活搜不着，像丢了数据。 */
    private boolean searchActive;
    private final ComboBox<String> categoryFilter = new ComboBox<>();
    private final ComboBox<String> statusFilter = new ComboBox<>();
    private final ComboBox<String> folderFilter = new ComboBox<>();
    private final Label summary = new Label();
    /** 状态栏里的两个快捷块：逾期 N 条 / 今日到期 N 条，点一下就筛出来。 */
    private final javafx.scene.control.Button lateChip = new javafx.scene.control.Button();
    private final javafx.scene.control.Button todayChip = new javafx.scene.control.Button();
    /** 整体完成度：启动就算一次，之后每次刷新跟着更新，随时知道“还剩多少”。 */
    private final javafx.scene.control.Button progressChip = new javafx.scene.control.Button();
    private boolean hasProgress;
    /** 删除后的撤销条：20 秒内点“撤销”就能把刚删的任务从回收站捞回来。 */
    private final HBox undoBar = new HBox(10);
    private final Label undoText = new Label();
    private javafx.animation.PauseTransition undoTimeout;
    /** 桌面小组件（未完成任务浮窗），首次点顶栏「组件」才创建。 */
    private Widget widget;
    /** 任务页的两种看法：表格列表 / 看板（拖拽改状态）。选择记进 ui-prefs。 */
    private BoardView boardView;
    private boolean boardMode;
    private javafx.scene.control.Button viewBtn;
    private javafx.scene.layout.StackPane listArea;
    private Node pagerNode;
    /** 界面术语：改一个字，全应用的说法跟着变（不改库）。 */
    private final Terms terms;

    /** 任务页筛选行的字段名（术语改了即时刷新）。名字带 lbl 前缀，别和 fOwner 这类输入框撞。 */
    private Label lblTask;
    private Label lblStatus;
    private Label lblFolder;
    private Label lblCat;
    private Label lblReq;
    private Label lblOwner;
    private Label lblBranch;
    private Label lblPlan;

    /** 术语保存后调用：导航、设置菜单、筛选标签、页签文字立刻变。 */
    public void applyTermsNow() {
        if (navFolders != null) {
            navFolders.setText(terms.folder());
        }
        if (navTasks != null) {
            navTasks.setText(terms.task());
        }
        if (lblTask != null) {
            lblTask.setText(terms.task() + "名称");
        }
        if (lblStatus != null) {
            lblStatus.setText(terms.status());
        }
        if (lblFolder != null) {
            lblFolder.setText(terms.folder());
        }
        if (lblCat != null) {
            lblCat.setText(terms.category());
        }
        if (lblReq != null) {
            lblReq.setText(terms.requester());
        }
        if (lblOwner != null) {
            lblOwner.setText(terms.owner());
        }
        if (lblBranch != null) {
            lblBranch.setText(terms.branch());
        }
        if (lblPlan != null) {
            lblPlan.setText(terms.plan());
        }
        if (settingsPage != null) {
            settingsPage.syncTabLabels();
        }
        // 表头和按钮是按术语建出来的，改完重载一次列表让它们跟着换
        reload();
    }
    /** 顶栏全局搜索框：搜任务和任务组，和当前列表筛选无关。 */
    private final TextField globalSearch = new TextField();
    /** 最近一次窗口宽度、以及两个提醒块是否该出现（窄窗口要收起来）。 */
    private double lastWidth;
    private boolean hasLate;
    private boolean hasToday;
    /** 备份提醒块：超过一周没备份就亮出来，点一下直接备份。 */
    private javafx.scene.control.Button backupChip;
    private boolean backupStale;
    /** 页脚「启动 x.xs」：把这次启动各段耗时摆在明面上。 */
    private javafx.scene.control.Label bootChip;
    /** 窄窗口下临时收起的列（创建时间、返工/问题）。 */
    private final java.util.List<TableColumn<Model.Task, String>> narrowCols =
            new java.util.ArrayList<>();
    private boolean narrowHidden;
    /** 窄窗口下要保住最小宽度的列。 */
    private final java.util.Map<TableColumn<Model.Task, String>, Double> minCols =
            new java.util.HashMap<>();
    /** 表头文字节点：窄窗口把“优先级”缩成“优先”，避免被省略号截断。 */
    private final java.util.Map<String, Label> headerLabels = new java.util.HashMap<>();
    /** 任务组页的列权重与窄窗口处理。 */
    private final java.util.Map<TableColumn<Model.Folder, String>, Double> folderWeights =
            new java.util.LinkedHashMap<>();
    private final java.util.List<TableColumn<Model.Folder, String>> folderNarrowCols =
            new java.util.ArrayList<>();
    private final java.util.Map<TableColumn<Model.Folder, String>, Double> folderMinCols =
            new java.util.HashMap<>();
    private boolean folderNarrowHidden;

    /** 表格行高与表头高：跟随机「界面字号」缩放，字号变大不能让文字被裁。 */
    private double rowH = Theme.BASE_ROW;
    private double headH = 36;

    /** 任务组表列宽：按还在显示的列权重归一化分配。 */
    private void fitFolderColumns() {
        if (folderTable == null || folderWeights.isEmpty()) {
            return;
        }
        double usable = folderTable.getWidth() - 38;
        if (usable <= 80) {
            return;
        }
        double sum = 0;
        for (TableColumn<Model.Folder, ?> c : folderTable.getColumns()) {
            sum += folderWeights.getOrDefault(c, 0.0);
        }
        if (sum <= 0) {
            return;
        }
        for (TableColumn<Model.Folder, ?> c : folderTable.getColumns()) {
            double w = folderWeights.getOrDefault(c, 0.0);
            if (w > 0) {
                c.setPrefWidth(usable * w / sum);
            }
        }
    }

    /** 与下拉框选项一一对应的取值，避免再从显示文案里反解。 */
    private final java.util.List<String> statusCodes = new java.util.ArrayList<>();
    private final java.util.List<Long> folderIdsInFilter = new java.util.ArrayList<>();
    private boolean fillingFilters;
    /** 批量改控件（如“清除”）时挡住排序/含已完成触发的重复查询。 */
    private boolean suppressReload;
    /** 用户是否主动提交过筛选（经 applyQuery）。首屏/数据刷新不算，用于默认视图仍隐藏已完成。 */
    private boolean queryTouched;

    private String currentStatus = ALL;
    private long currentFolderId = 0;
    private Long selectedId;

    // 顶层导航（任务组 / 任务 / 日历 / 时间线 / 设置 / 备份还原 / 帮助）与三个页面
    private Label navFolders;
    private Label navTasks;
    private Label navCalendar;
    /** 回收站：一级菜单，点开切到回收站页。 */
    private Label navRecycle;
    /** 回收站页：懒加载，第一次点进去才建。 */
    private RecyclePage recyclePage;
    private Label navTimeline;
    /** 统计：一级菜单，下拉里是概览、报表、体检、久未更新、星标。 */
    private Label navStats;
    private javafx.scene.control.ContextMenu statsMenu;
    private Label navSettings;
    private Label navBackup;
    private javafx.scene.control.ContextMenu backupMenu;
    /** 帮助菜单：功能介绍、检查更新、关于我们。 */
    private javafx.scene.control.ContextMenu helpMenu;
    /** 顶栏「帮助」节点，供自动化预览弹出菜单。 */
    private Node navHelpNode;
    private javafx.scene.layout.HBox menuBar;
    private Node taskPage;
    private Node folderPage;
    private Node calendarPage;
    private CalendarView calendarView;
    private Node timelinePage;
    private TimelineView timelineView;
    private SettingsPage settingsPage;
    private TableView<Model.Folder> folderTable;
    private Label folderSummary;

    // 分页：任务页和任务组页各一套（每页 10/20/50，默认 20）
    private final javafx.collections.ObservableList<Model.Task> taskAll =
            javafx.collections.FXCollections.observableArrayList();
    private int taskPageIndex;
    private final ComboBox<Integer> taskPageSize = new ComboBox<>();
    private final Button taskPrev = new Button("‹ 上一页");
    private final Button taskNext = new Button("下一页 ›");
    private final Label taskPageInfo = new Label();
    private final Label taskPageTotal = new Label();

    private final javafx.collections.ObservableList<Model.Folder> folderAll =
            javafx.collections.FXCollections.observableArrayList();
    private int folderPageIndex;
    private final ComboBox<Integer> folderPageSize = new ComboBox<>();
    private final Button folderPrev = new Button("‹ 上一页");
    private final Button folderNext = new Button("下一页 ›");
    private final Label folderPageInfo = new Label();
    private final Label folderPageTotal = new Label();

    // 任务组页的查询条件
    private TextField fKeyword;
    private ComboBox<String> fStage;
    private ComboBox<String> fProject;
    private TextField fRequester;
    private TextField fOwner;
    private DatePicker fFrom;
    private DatePicker fTo;
    private final java.util.List<String> fStageCodes = new java.util.ArrayList<>();
    private final java.util.List<Long> fProjectIds = new java.util.ArrayList<>();
    private boolean folderFilling;

    public MainWindow(TaskService svc) {
        com.taskflow.Main.trace("MW:ctor");
        this.svc = svc;
        this.prefs = UiPrefs.load(svc.dataDir());
        // 组件默认值改过（关 → 开），偏好迁移要在读设置之前做完，放构造里而不是 startupHints，
        // 免得自动化/预览路径跳过提示时迁移也不执行，出现「同一个库两种默认」。
        migrateWidgetDefault();
        // 主题/字号偏好也在这一份里：先挂给 Theme，后面建界面时才能按当前设置出图
        Theme.init(this.prefs);
        loadStarred();
        this.terms = Terms.of(this.prefs);
        // 阶段自动同步开关跟着设置走；开着就把历史数据先对齐一次，避免进界面就一堆“已完成但有未完成任务”的组
        svc.setAutoStage(prefs.getBool(SettingsPage.KEY_AUTO_STAGE, true));
        if (svc.autoStage()) {
            try {
                svc.syncAllFolderStages();
            } catch (RuntimeException ignored) {
                // 同步失败不挡启动
            }
        }
        // 「我自己」固定是人员名单 id=0 那条：老库启动时补一次，名字跟「我的名字」/账号名走。
        // 这样新增任务时负责人留空就有主了，用户不用先把自己手填进名单。
        try {
            svc.ensureSelf(prefs.get(SettingsPage.KEY_ME, ""));
        } catch (RuntimeException ignored) {
            // 名单初始化失败不挡启动
        }
        // 上次按哪列排的，这次接着按那列排（白名单外的值一律退回“创建时间倒序”）
        String savedSort = prefs.get("sort.order", "created");
        if (SORT_KEYS.contains(savedSort)) {
            sortOrder = savedSort;
            sortAsc = prefs.getBool("sort.asc", !("created".equals(savedSort)
                    || "updated".equals(savedSort)));
        }

        // 老库里的流转规则 sort_no 全是 0，开库时归一成 10/20/30…，按钮顺序才稳定
        try {
            svc.normalizeTransitionOrder();
        } catch (RuntimeException ignored) {
            // 顺序整理失败不影响启动
        }

        taskPage = buildList();
        com.taskflow.Main.trace("MW:list");
        folderPage = buildFolderPage();
        com.taskflow.Main.trace("MW:folders");
        calendarView = new CalendarView(svc, this::openDetail);
        calendarPage = calendarView.node();
        com.taskflow.Main.trace("MW:calendar");
        timelineView = new TimelineView(svc, this::openDetail,
                () -> Dialogs.todayFocus(svc, this::openDetail));
        timelinePage = timelineView.node();
        com.taskflow.Main.trace("MW:timeline");
        settingsPage = new SettingsPage(svc, () -> {
            reloadNavOnly();
            reloadFolders();
        });
        com.taskflow.Main.trace("MW:settings");
        // 设置页要改提醒开关、组件开关，必须和主窗共用同一份偏好对象，否则互相覆盖
        settingsPage.setPrefs(prefs);
        settingsPage.setWidgetActions(this::showWidget, () -> {
            if (widget != null) {
                widget.hide();
            }
        });
        // 术语保存后立刻刷新导航和字段名
        SettingsPage.afterTermsChanged = this::applyTermsNow;
        // 设置 ▸ 行为 ▸ 托盘：给一个不依赖托盘右键的退出入口。
        // 万一托盘右键在某个环境里失灵，用户还能从界面里正常退出，不必去任务管理器杀进程。
        SettingsPage.quitAction = this::quitApp;
        // 设置 ▸ 行为 ▸ 外观：换主题/字号后立刻生效，不用重启
        settingsPage.setOnAppearanceChange(this::applyAppearance);
        // 设置里重新打开「空列表引导卡」后立刻生效，不用重启
        settingsPage.setOnEmptyGuideChange(() -> {
            emptyGuideClosed = false;
            applyEmptyListPlaceholder();
        });
        // 设置 ▸ 行为 ▸ 看板每列条数：改完立刻按新条数重画
        settingsPage.setOnBoardCapChange(n -> {
            if (boardView != null) {
                boardView.setCap(n);
            }
            reload();
        });
        // 页面根节点的标记：界面自测靠它量「这一页有没有铺满窗口、左右边界对不对」。
        // 样式表里没有 .app-page 规则，纯标记，不影响外观。
        getStyleClass().add("app-page");
        buildMenuBar();
        setupPagerBindings();
        applyAppearance();
        com.taskflow.Main.trace("MW:appearance");
        reload();
        com.taskflow.Main.trace("MW:reload");
        showTaskPage();
        com.taskflow.Main.trace("MW:showTaskPage");
        // 还原上次的筛选/排序（在第一次 reload 之后，下拉项已就绪）
        restoreViewState();
        com.taskflow.Main.trace("MW:restore");

        // 在弹窗里新建任务组（可能顺带批量建任务）后，两个列表都要刷新
        Dialogs.afterFolderCreated = () -> {
            reloadFolders();
            reload();
        };
        // 设置页恢复备份后，全应用数据都变了，三个页面一起刷
        SettingsPage.afterRestore = () -> {
            reloadFolders();
            reload();
            settingsPage.refresh();
        };

        startBackupTimer();
    }

    /**
     * 挂登录用的账号服务：人员名单与个人中心都用这一份，避免两处各建一个 DAO 互相看不见。
     * 不传（自动化冒烟）时退回 TaskService 里已经绑好的那份。
     */
    public void setAccount(com.taskflow.service.AccountService a) {
        if (a == null) {
            return;
        }
        this.account = a;
        svc.bindAccount(a);
        if (settingsPage != null) {
            settingsPage.setAccount(a);
        }
    }

    /**
     * 应用外观设置：主题 + 字号 + 表格行高。
     * 行高必须跟着字号一起缩放，否则字号放大后固定行高会把文字裁掉。
     */
    private void applyAppearance() {
        rowH = Theme.rowHeight();
        headH = Math.max(36, rowH + 2);
        if (folderTable != null) {
            folderTable.setFixedCellSize(rowH);
        }
        if (table != null) {
            table.setFixedCellSize(rowH);
        }
        applyPagerWidth(taskPageSize);
        applyPagerWidth(folderPageSize);
        Theme.applyScene(getScene());
        if (folderTableFit != null) {
            folderTableFit.run();
        }
        if (taskTableFit != null) {
            taskTableFit.run();
        }
    }

    /** 定时备份：每 30 秒看一眼是否到了设置里的时刻（当天只跑一次）。 */
    private void startBackupTimer() {
        // 顺便每 30 分钟看一眼到期任务：程序挂着不关的时候，光靠启动那一次提醒会漏。
        // Reminder 内部有“今天已弹过”的标记，不会反复打扰。
        final int[] ticks = {0};
        javafx.animation.Timeline timer = new javafx.animation.Timeline(
                new javafx.animation.KeyFrame(javafx.util.Duration.seconds(30), e -> {
                    try {
                        java.nio.file.Path p = svc.scheduledBackupIfDue();
                        if (p != null) {
                            System.out.println("[TaskFlow] 定时备份完成: " + p);
                        }
                    } catch (Exception ex) {
                        System.out.println("[TaskFlow] 定时备份失败（忽略）: " + ex.getMessage());
                    }
                    ticks[0]++;
                    // 单条任务的定时提醒：每 30 秒看一次，到点就弹（弹过即标记）
                    try {
                        Reminder.checkTaskReminders(svc, t -> {
                            bringToFront();
                            openDetail(t);
                        });
                    } catch (Exception ex) {
                        System.out.println("[TaskFlow] 任务提醒检查失败（忽略）: " + ex.getMessage());
                    }
                    if (ticks[0] % 60 == 0) {
                        Reminder.maybeShow(svc, prefs, () -> Dialogs.todayFocus(svc, this::openDetail),
                                t -> {
                                    bringToFront();
                                    openDetail(t);
                                });
                    }
                }));
        timer.setCycleCount(javafx.animation.Animation.INDEFINITE);
        timer.play();
    }

    // ---------------- 菜单（由自绘标题栏承载） ----------------

    /** 供外部（自绘标题栏）取用的菜单栏节点。 */
    public Node titleMenus() {
        return menuBar;
    }

    /** 弹窗挂 owner 用：拿当前窗口，拿不到就给 null（不阻塞弹窗显示）。 */
    private javafx.stage.Window winOf() {
        return getScene() == null ? null : getScene().getWindow();
    }

    private void buildMenuBar() {
        // 不再用 MenuBar：Menu 没有子项时只能靠 setOnShowing 假装“点击”，
        // 收起后 MenuBar 的内部选中态会卡住，点第二次就再也切不动页。
        // 这里直接用三个可点的文本做成导航，行为完全可控。
        navFolders = navItem(terms.folder(), this::showFolderPage);
        navTasks = navItem(terms.task(), this::showTaskPage);

        // 回收站独立成顶栏一级菜单：删除是高频动作，进回收站捞回也不该藏在工具栏角落里；
        // 做成页而不是弹窗 —— 在里面挑要恢复哪几条时，弹窗会把列表挡个正着
        navRecycle = navItem("回收站", this::showRecyclePage);

        // 日历：任务多起来以后，“哪天要交”比“有哪几条”更要紧
        navCalendar = navItem("日历", this::showCalendarPage);
        navTimeline = navItem("时间线", this::showTimelinePage);

        // 统计独立成顶栏一级菜单：概览、报表、体检、久未更新、星标都是“看一眼数据”的事，
        // 全从工具栏那个小下拉挪出来，免得和筛选、批量按钮挤在一行里
        navStats = navItem("统计", null);
        statsMenu = new javafx.scene.control.ContextMenu();
        MenuItem miOverview = new MenuItem("统计概览");
        miOverview.setOnAction(e -> showStats());
        // 报表按周期分：日报到年报都是一套口径，只是区间不同
        javafx.scene.control.Menu reportMenu = new javafx.scene.control.Menu("报表");
        for (Dialogs.ReportKind kind : Dialogs.ReportKind.values()) {
            MenuItem mi = new MenuItem(kind.title);
            mi.setOnAction(e -> Dialogs.report(svc, kind));
            reportMenu.getItems().add(mi);
        }
        MenuItem miHealth = new MenuItem("数据体检…");
        miHealth.setOnAction(e -> Dialogs.healthCheck(svc,
                prefs.getInt(SettingsPage.KEY_KEEP_DAYS, 30), () -> {
            reloadFolders();
            reload();
        }));
        MenuItem miStale = new MenuItem("久未更新的任务…");
        miStale.setOnAction(e -> Dialogs.staleTasks(svc, 30, t -> {
            showTaskPage();
            openDetail(t);
        }, () -> {
            reloadFolders();
            reload();
        }));
        // 星标：今天要盯的那三五条，混在几十条里翻太费劲，单独攒一个清单
        MenuItem miStar = new MenuItem("★ 星标任务…");
        miStar.setOnAction(e -> Dialogs.starredTasks(svc, starredIds, t -> {
            showTaskPage();
            openDetail(t);
        }, () -> {
            saveStarred();
            reload();
        }, id -> {
            starredIds.remove(id);
            saveStarred();
        }));
        statsMenu.getItems().addAll(miOverview, new SeparatorMenuItem(), reportMenu, miHealth, miStale, miStar);
        navStats.setOnMouseClicked(e -> {
            if (statsMenu.isShowing()) {
                statsMenu.hide();
            } else {
                statsMenu.show(navStats, javafx.geometry.Side.BOTTOM, 0, 4);
            }
            e.consume();
        });

        // 「今日」和「组件」不放顶栏：这两个是弹窗/浮窗，不是页面，
        // 混在导航里容易让人以为点了会切页。今日入口在任务页工具栏（Ctrl+1），
        // 组件入口在 设置 ▸ 启动 / 提醒 / 组件。

        // 设置：页内自带头一排子页签，顶栏再挂一个 14 项下拉就是两套一样的菜单，
        // 这里只保留页内那套 —— 点「设置」直接进页，要跳哪一页在页里点。
        navSettings = navItem("设置", this::showSettingsPage);

        // 备份还原：备份/还原是最常用的两个数据安全动作，单独放顶栏，不进设置
        navBackup = navItem("备份还原", null);
        backupMenu = new javafx.scene.control.ContextMenu();
        backupMenu.getItems().addAll(
                menuItem("备份", () -> settingsPage.backupNowDialog()),
                menuItem("还原", () -> settingsPage.restoreDialog()),
                new SeparatorMenuItem(),
                menuItem("打开备份目录", () -> settingsPage.openBackupDirForUser()),
                menuItem("备份设置…", () -> {
                    showSettingsPage();
                    settingsPage.selectKind(7);
                }));
        navBackup.setOnMouseClicked(e -> {
            if (backupMenu.isShowing()) {
                backupMenu.hide();
            } else {
                backupMenu.show(navBackup, javafx.geometry.Side.BOTTOM, 0, 4);
            }
            e.consume();
        });

        // 帮助：功能介绍（左树右手册）、检查更新、关于我们
        Node navHelp = navItem("帮助", null);
        navHelpNode = navHelp;
        helpMenu = new javafx.scene.control.ContextMenu();
        helpMenu.getItems().addAll(
                menuItem("功能介绍", () -> AboutWindow.openManual(winOf(), svc.dataDir())),
                new SeparatorMenuItem(),
                menuItem("检查更新…", () -> com.taskflow.update.UpdateUI.checkManually(
                        winOf(), svc.dataDir())),
                menuItem("关于我们", () -> AboutWindow.openAbout(winOf(), svc.dataDir())));
        navHelp.setOnMouseClicked(e -> {
            if (helpMenu.isShowing()) {
                helpMenu.hide();
            } else {
                helpMenu.show(navHelp, javafx.geometry.Side.BOTTOM, 0, 4);
            }
            e.consume();
        });

        menuBar = new javafx.scene.layout.HBox(2, navFolders, navTasks,
                navCalendar, navTimeline, navStats, navSettings, navBackup, navRecycle, navHelp);
        menuBar.setAlignment(Pos.CENTER_LEFT);
        menuBar.getStyleClass().add("app-menu");
        menuBar.setMaxWidth(Region.USE_PREF_SIZE);

        // 顶栏右上角的全局搜索：搜任务和任务组，回车打开结果窗
        globalSearch.setPromptText("搜索任务 / 任务组");
        globalSearch.getStyleClass().add("global-search");
        globalSearch.setPrefWidth(196);
        globalSearch.setMinWidth(120);
        globalSearch.setMaxWidth(196);
        globalSearch.setOnAction(e -> openGlobalSearch(globalSearch.getText()));
    }

    /** 顶栏搜索框（交给自绘标题栏摆到窗口按钮左边）。 */
    public Node titleSearch() {
        return globalSearch;
    }

    /** 打开全局搜索窗；任务结果双击后清掉列表筛选并定位到那一行。 */
    public void openGlobalSearch(String keyword) {
        Dialogs.globalSearch(svc, keyword, this::locateTask, f -> previewFolderView(f.id()));
    }

    /** 仅自动化预览用：直接弹出「今日待办」。 */
    public void previewToday() {
        Dialogs.todayFocus(svc, this::openDetail);
    }

    /**
     * 装托盘并接管窗口关闭：关窗=缩到托盘（设置里可关掉这个行为）。
     *
     * <p>不接管的话，用户点右上角 × 就真退出，于是“边干活边记一条”这件事永远做不到——
     * 每次都要重新启动、重新找位置，这才是台账工具最容易流失的地方。
     */
    public void installTray(javafx.stage.Stage stage) {
        trayStage = stage;
        if (!Boolean.getBoolean("taskflow.tray") && !prefs.getBool(SettingsPage.KEY_TRAY, true)) {
            return;
        }
        Tray.setOwner(stage);
        boolean ok = Tray.install(this::showFromTray, this::todayFromTray,
                this::newTaskFromTray, this::quitApp);
        if (!ok) {
            return;
        }
        // 关键：托盘驻留时不能让 JavaFX 自己收摊。
        // 默认 implicitExit=true —— 主窗一 hide，JavaFX 认为「最后一个窗口没了」，直接把界面线程关掉：
        // 托盘图标还在（AWT 线程吊着 JVM），但 stage.show() 再也不会生效，点图标、双击桌面图标都没反应，
        // 进程还占着单实例锁。这就是「关掉窗口、进程还在、又提示只能开一个」的全部原因。
        javafx.application.Platform.setImplicitExit(false);
        stage.setOnCloseRequest(e -> {
            if (quitting) {
                return;
            }
            e.consume();
            stage.hide();
            if (prefs.getBool(SettingsPage.KEY_TRAY_TIP, true)) {
                prefs.putBool(SettingsPage.KEY_TRAY_TIP, false);
                Tray.notify("TaskFlow 仍在后台", "已缩到托盘，点图标回来；右键可退出。");
            }
        });
    }

    private javafx.stage.Stage trayStage;
    private boolean quitting;

    private void showFromTray() {
        if (trayStage == null) {
            return;
        }
        trayStage.show();
        trayStage.toFront();
    }

    private void todayFromTray() {
        showFromTray();
        Dialogs.todayFocus(svc, this::openDetail);
    }

    private void newTaskFromTray() {
        showFromTray();
        newTaskAction();
    }

    /** 托盘「退出」：真的走退出流程，别被 onCloseRequest 又拦回来。 */
    public void quitApp() {
        quitting = true;
        Tray.remove();
        javafx.application.Platform.exit();
        System.exit(0);
    }

    /** 开关桌面上的未完成任务浮窗（设置页的「组件」开关走这里）。 */
    public void toggleWidget() {
        widget().toggle();
    }

    public void showWidget() {
        widget().show();
    }

    private Widget widget() {
        if (widget == null) {
            widget = new Widget(svc, prefs, t -> {
                openDetail(t);
                bringToFront();
            }, this::bringToFront);
        }
        return widget;
    }

    /** 从组件点进来时把主窗顶起来（最小化也还原）。 */
    private void bringToFront() {
        javafx.stage.Stage st = mainStage();
        if (st == null) {
            return;
        }
        if (st.isIconified()) {
            st.setIconified(false);
        }
        st.show();
        st.toFront();
        st.requestFocus();
    }

    private javafx.stage.Stage mainStage() {
        if (getScene() == null || getScene().getWindow() == null) {
            return null;
        }
        return (javafx.stage.Stage) getScene().getWindow();
    }

    /**
     * 启动后的两件事：到期提醒 + 还原上次的桌面组件。
     * 只在正常运行时调（截图/预览运行不打扰），由 Main 在窗口显示后触发。
     */
    public void startupHints() {
        Reminder.maybeShow(svc, prefs, () -> Dialogs.todayFocus(svc, this::openDetail), t -> {
            bringToFront();
            openDetail(t);
        });
        // 组件默认开：这条信息全天都要瞄，没人愿意先去设置里找开关。
        // 用户在设置里关掉、或点了组件右上角的 ×，都会记成 false，之后就不自动弹了。
        if (prefs.getBool(Widget.KEY_SHOW, true)) {
            javafx.application.Platform.runLater(() -> widget().show());
        }
    }

    /**
     * 组件默认值从「关」改成「开」之后，老库里那条显式的 widget.show=false 是改版之前留下的，
     * 光改代码里的默认值对它不生效（有记录时默认值用不上）。
     * 用一个一次性标记把它搬过来一次；之后用户在设置里或组件上的 × 关掉，就永久尊重这个选择。
     */
    private void migrateWidgetDefault() {
        if (prefs.getBool("widget.defaultOn.migrated", false)) {
            return;
        }
        prefs.putBool(Widget.KEY_SHOW, true);
        prefs.putBool("widget.defaultOn.migrated", true);
    }

    /** 每页条数、排序这些偏好（提醒开关、组件位置也放在同一份文件里）。 */
    public UiPrefs userPrefs() {
        return prefs;
    }

    /** 仅自动化预览用：弹出「新建任务」弹窗。 */
    public void previewNewTask() {
        newTaskAction();
    }

    /** 仅自动化预览用：弹出「批量新增任务」弹窗。 */
    public void previewTaskBatch() {
        Dialogs.batchNewTasks(svc, currentFolder());
    }

    /** 仅自动化预览用：全选任务组后弹出批量改状态 / 批量改项目（wie=stage|project）。 */
    public void previewFolderBatch(String what) {
        showFolderPage();
        folderTable.getSelectionModel().selectAll();
        if ("project".equals(what)) {
            batchFolderProject();
        } else {
            batchFolderStage();
        }
    }

    /** 仅自动化预览用：选中前几条任务后弹出「批量设置计划开始日」。 */
    public void previewBatchPlanStart() {
        showTaskPage();
        table.getSelectionModel().clearSelection();
        for (int i = 0; i < Math.min(3, table.getItems().size()); i++) {
            table.getSelectionModel().select(i);
        }
        batchSetPlanStart();
    }

    /** 在任务列表里定位并选中某条任务：清筛选 → 按标题过滤 → 选中并滚动到可见。 */
    private void locateTask(Model.Task t) {
        showTaskPage();
        clearTaskFilters();
        suppressReload = true;
        try {
            // 已完成的任务默认不显示，定位时要放开，否则点进来是空表
            showDone.setSelected(true);
            searchField.setText(t.title());
        } finally {
            suppressReload = false;
        }
        selectedId = t.id();
        taskPageIndex = 0;
        reload();
        table.requestFocus();
    }

    /** 顶栏上的一个可点文本。 */
    private Label navItem(String text, Runnable action) {
        Label l = new Label(text);
        l.getStyleClass().add("nav-item");
        if (action != null) {
            l.setOnMouseClicked(e -> {
                action.run();
                if (e != null) {
                    e.consume();
                }
            });
        }
        // 别让点击冒泡到标题栏，否则会被当成拖动/双击最大化
        l.setOnMousePressed(e -> e.consume());
        return l;
    }

    /** 自动化预览：按文字点一下顶栏导航（不靠 Robot 抢前台，也能验证点击真的切页）。 */
    public void previewClickNav(String text) {
        if (menuBar == null) {
            return;
        }
        for (javafx.scene.Node n : menuBar.getChildren()) {
            if (n instanceof Label l && text.equals(l.getText()) && l.getOnMouseClicked() != null) {
                l.getOnMouseClicked().handle(null);
                return;
            }
        }
    }

    /** 自动化预览：把「帮助」下拉菜单弹出来（截图用）。 */
    public void previewHelpMenu() {
        if (helpMenu == null || navHelpNode == null || navHelpNode.getScene() == null) {
            return;
        }
        javafx.geometry.Bounds b = navHelpNode.localToScreen(navHelpNode.getBoundsInLocal());
        if (b == null) {
            return;
        }
        helpMenu.show(navHelpNode, b.getMinX(), b.getMaxY() + 2);
    }

    /** 自动化预览：把「统计」下拉菜单弹出来（截图用）。 */
    public void previewStatsMenu() {
        if (statsMenu == null || navStats == null || navStats.getScene() == null) {
            return;
        }
        javafx.geometry.Bounds b = navStats.localToScreen(navStats.getBoundsInLocal());
        if (b == null) {
            return;
        }
        statsMenu.show(navStats, b.getMinX(), b.getMaxY() + 2);
    }

    /** 自动化预览：把「备份还原」下拉菜单弹出来（截图用）。 */
    public void previewBackupMenu() {
        if (backupMenu == null || navBackup == null || navBackup.getScene() == null) {
            return;
        }
        javafx.geometry.Bounds b = navBackup.localToScreen(navBackup.getBoundsInLocal());
        if (b == null) {
            return;
        }
        backupMenu.show(navBackup, b.getMinX(), b.getMaxY() + 2);
    }

    private MenuItem menuItem(String text, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.setOnAction(e -> action.run());
        return item;
    }

    private void refreshCurrent() {
        if (isFolderPage()) {
            reloadFolders();
        } else if (isSettingsPage()) {
            settingsPage.refresh();
        } else {
            reload();
        }
    }

    private void newFolderAction() {
        Dialogs.newFolder(svc).ifPresent(id -> {
            if (isFolderPage()) {
                folderPageIndex = Integer.MAX_VALUE;
                reloadFolders();
            } else {
                showTaskPage();
                selectFolder(id);
            }
        });
    }

    private void newTaskAction() {
        Dialogs.newTask(svc, currentFolder()).ifPresent(id -> {
            selectedId = id;
            taskPageIndex = Integer.MAX_VALUE;
            reload();
        });
    }

    /** 仅自动化预览用：直接弹速记窗并填好示例。 */
    public void previewQuickAdd() {
        QuickAdd.open(svc, prefs.get(SettingsPage.KEY_ME, ""), () -> {
            reloadFolders();
            reload();
        }, System.getProperty("taskflow.preview.quickText", "整理本月报销单 !P1 @张三 明天"));
    }

    /** 速记：一行字建一条任务，建完刷新列表并选中。 */
    private void quickAddAction() {
        QuickAdd.open(svc, prefs.get(SettingsPage.KEY_ME, ""), () -> {
            taskPageIndex = Integer.MAX_VALUE;
            reloadFolders();
            reload();
        });
    }

    /** 导出当前任务组列表（含筛选结果）为 xlsx。 */
    private void exportFolders() {
        reloadFolders();
        List<Model.Folder> list = new java.util.ArrayList<>(folderAll);
        if (list.isEmpty()) {
            Dialogs.info("当前列表是空的，没有可导出的任务组");
            return;
        }
        saveXlsx("导出任务组", "任务组导出", "任务组", folderHead(), folderRows(list));
    }

    /** 导出当前任务列表（含筛选结果）为 xlsx。 */
    private void exportTasks() {
        List<Model.Task> list = new java.util.ArrayList<>(taskAll);
        if (list.isEmpty()) {
            Dialogs.info("当前列表是空的，没有可导出的任务");
            return;
        }
        saveXlsx("导出任务", "任务导出", "任务", taskHead(), taskRows(list));
    }

    private List<String> folderHead() {
        return List.of("名称", "所属项目", "状态", "安排时间", "地点", "负责人", "发布人", "任务数", "未完成");
    }

    private List<List<String>> folderRows(List<Model.Folder> list) {
        List<List<String>> rows = new java.util.ArrayList<>();
        for (Model.Folder f : list) {
            rows.add(List.of(
                    nz(f.name()),
                    nz(f.projectName()),
                    svc.stageName(f.stage()),
                    nz(f.scheduledAt()),
                    nz(f.place()),
                    nz(f.owner()),
                    nz(f.requester()),
                    String.valueOf(f.taskCount()),
                    String.valueOf(f.openCount())));
        }
        return rows;
    }

    private List<String> taskHead() {
        return List.of("优先级", "任务名称", "所属任务组", "所属项目", "类别", "状态",
                "发布人", "负责人", "安排时间", "计划完成", "是否逾期", "逾期天数",
                "返工次数", "未关闭问题", "标签", "附件数", "创建时间");
    }

    private List<List<String>> taskRows(List<Model.Task> list) {
        List<List<String>> rows = new java.util.ArrayList<>();
        java.time.LocalDate today = java.time.LocalDate.now();
        for (Model.Task t : list) {
            long late = 0;
            try {
                if (t.planEnd() != null && t.planEnd().length() >= 10) {
                    late = java.time.temporal.ChronoUnit.DAYS.between(
                            java.time.LocalDate.parse(t.planEnd().substring(0, 10)), today);
                }
            } catch (Exception ignored) {
                // 日期格式不对就当没逾期
            }
            boolean overdue = t.overdue() && late > 0;
            int att = 0;
            try {
                att = svc.attachments(TaskService.OWNER_TASK, t.id()).size();
            } catch (Exception ignored) {
                // 附件数拿不到不影响导出
            }
            rows.add(List.of(
                    svc.dictName(TaskService.DICT_PRIORITY, t.priority(), nz(t.priority())),
                    nz(t.title()),
                    nz(t.folderName()),
                    nz(t.projectName()),
                    svc.categoryName(t.category()),
                    svc.statusName(t.status()),
                    nz(t.requester()),
                    nz(t.owner()),
                    nz(t.scheduledAt()),
                    nz(t.planEnd()),
                    overdue ? "是" : "",
                    overdue ? String.valueOf(late) : "",
                    String.valueOf(t.reworkCount()),
                    String.valueOf(t.openIssues()),
                    nz(t.branchName()),
                    String.valueOf(att),
                    nz(t.createdAt())));
        }
        return rows;
    }

    /** 自动化验证用：不走文件选择框，直接写到指定路径。 */
    public boolean exportFoldersTo(String path) {
        reloadFolders();
        return writeXlsx(path, "任务组", folderHead(), folderRows(new java.util.ArrayList<>(folderTable.getItems())));
    }

    public boolean exportTasksTo(String path) {
        return writeXlsx(path, "任务", taskHead(), taskRows(new java.util.ArrayList<>(taskAll)));
    }

    private boolean writeXlsx(String path, String sheetName, List<String> head, List<List<String>> rows) {
        try {
            com.taskflow.service.Xlsx.write(java.nio.file.Path.of(path), sheetName, head, rows);
            return true;
        } catch (Exception ex) {
            Dialogs.error("导出失败：" + ex.getMessage());
            return false;
        }
    }

    private void saveXlsx(String title, String defaultName, String sheetName,
                          List<String> head, List<List<String>> rows) {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(
                new javafx.stage.FileChooser.ExtensionFilter("Excel 工作簿 (*.xlsx)", "*.xlsx"));
        chooser.setInitialFileName(defaultName + "_" + java.time.LocalDate.now() + ".xlsx");
        java.io.File file = chooser.showSaveDialog(getScene() == null ? null : getScene().getWindow());
        if (file == null) {
            return;
        }
        String path = file.getAbsolutePath();
        if (!path.toLowerCase().endsWith(".xlsx")) {
            file = new java.io.File(path + ".xlsx");
        }
        try {
            com.taskflow.service.Xlsx.write(file.toPath(), sheetName, head, rows);
            Dialogs.info("已导出 " + rows.size() + " 条到\n" + file.getAbsolutePath());
        } catch (Exception ex) {
            Dialogs.error("导出失败：" + ex.getMessage());
        }
    }

    private boolean isFolderPage() {
        return getCenter() == folderPage;
    }

    /** 切到任务页：筛选栏 + 任务表格（筛选条件全部收在上方，不再占左侧一栏）。 */
    public void showTaskPage() {
        setLeft(null);
        setCenter(taskPage);
        markMenu(navTasks);
        reload();
    }

    /** 切到回收站页：已删除任务 / 已删除任务组两个页签，切页而不是弹窗。 */
    public void showRecyclePage() {
        setLeft(null);
        if (recyclePage == null) {
            recyclePage = new RecyclePage(svc, () -> {
                reloadFolders();
                reload();
            });
        }
        setCenter(recyclePage);
        markMenu(navRecycle);
        recyclePage.refresh();
    }
    /** 切到任务组页：全宽的任务组列表，可以新增/编辑/删除。 */
    public void showFolderPage() {
        setLeft(null);
        setCenter(folderPage);
        markMenu(navFolders);
        reloadFolders();
    }

    /**
     * 启动冒烟：把每个页面都真实构建一遍。
     * SelfTest 只测服务层，页面里写错的 SQL（比如把任务组列名写成 folder_id）
     * 只有真正建界面才会暴露 —— 这个方法就是给那种情况兜底的。
     */
    public java.util.List<String> smokePages() {
        java.util.List<String> ok = new java.util.ArrayList<>();
        showTaskPage();
        ok.add("任务页");
        showFolderPage();
        ok.add("任务组页");
        showCalendarPage();
        ok.add("日历页");
        showTimelinePage();
        ok.add("时间线页");
        showRecyclePage();
        ok.add("回收站页");
        for (int kind = 0; kind < 6; kind++) {
            showSettingsPage(kind);
            ok.add("设置页#" + kind);
        }
        showSettingsPage(SettingsPage.PEOPLE_INDEX);
        ok.add("设置页#人员名单");
        showSettingsPage(SettingsPage.ACCOUNT_INDEX);
        ok.add("设置页#个人中心");
        showSettingsPage(SettingsPage.DATA_INDEX);
        ok.add("设置页#数据维护");
        showTaskPage();
        return ok;
    }

    /**
     * 弹窗冒烟：把常用的十几个弹窗真构建一遍（打开 → 自动关闭 → 下一个）。
     * 页面冒烟盖不到弹窗里的查询，而弹窗里的 SQL 写错同样是「一点就炸」。
     * 做法：开一个后台线程，延时把除主窗以外的所有窗口 hide 掉，
     * 这样阻塞在 showAndWait 里的弹窗会返回，流程能继续往下走。
     */
    public java.util.List<String> smokeDialogs() {
        java.util.List<String> ok = new java.util.ArrayList<>();
        java.util.List<Runnable> openers = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();

        Model.Folder f0 = svc.folders().isEmpty() ? null : svc.folders().get(0);
        Model.Task t0 = svc.tasks("").isEmpty() ? null : svc.tasks("").get(0);
        Model.DictItem anyDict = svc.dict(TaskService.DICT_TASK_STATUS).isEmpty()
                ? null : svc.dict(TaskService.DICT_TASK_STATUS).get(0);

        add(names, openers, "新建任务", () -> Dialogs.newTask(svc, f0));
        add(names, openers, "新建任务组", () -> Dialogs.newFolder(svc));
        add(names, openers, "批量新增任务", () -> Dialogs.batchNewTasks(svc, f0));
        add(names, openers, "统计概览", () -> Dialogs.stats(svc, lastReloadFilter == null
                ? currentFilter() : lastReloadFilter));
        add(names, openers, "今日待办", () -> Dialogs.todayFocus(svc, t -> { }));
        add(names, openers, "全局搜索", () -> Dialogs.globalSearch(svc, "报销", t -> { }, f -> { }));
        add(names, openers, "附件中心", () -> Dialogs.attachmentCenter(svc, t -> { }));
        add(names, openers, "通知历史", () -> Dialogs.notifyHistory(svc, t -> { }));
        add(names, openers, "星标任务", () -> Dialogs.starredTasks(svc,
                new java.util.LinkedHashSet<>(java.util.List.of(t0 == null ? 0L : t0.id())),
                t -> { }, () -> { }, id -> { }));
        add(names, openers, "数据体检", () -> Dialogs.healthCheck(svc, () -> { }));
        add(names, openers, "久未更新", () -> Dialogs.staleTasks(svc, 30, t -> { }, () -> { }));
        add(names, openers, "日报", () -> Dialogs.report(svc, Dialogs.ReportKind.DAILY));
        add(names, openers, "年报", () -> Dialogs.report(svc, Dialogs.ReportKind.YEARLY));
        if (t0 != null) {
            long id = t0.id();
            add(names, openers, "编辑任务", () -> Dialogs.editTask(svc, svc.task(id)));
            add(names, openers, "任务详情", () -> {
                javafx.stage.Window owner = getScene() == null ? null : getScene().getWindow();
                TaskDetailDialog.open(owner, svc, id, () -> { });
            });
        }
        if (f0 != null) {
            Model.Folder f = f0;
            add(names, openers, "任务组详情", () -> Dialogs.viewFolder(svc, f, () -> { }));
            add(names, openers, "编辑任务组", () -> Dialogs.editFolder(svc, svc.folder(f.id())));
        }
        if (anyDict != null) {
            Model.DictItem d = anyDict;
            add(names, openers, "字典项详情", () -> Dialogs.viewDict(svc, d, "任务状态"));
        }

        javafx.stage.Window main = getScene() == null ? null : getScene().getWindow();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            Runnable opener = openers.get(i);
            ok.add(name + " 构建成功");
            System.out.println("[Smoke] 弹窗 " + name + " 开始构建");
            Thread closer = new Thread(() -> {
                try {
                    Thread.sleep(700);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                }
                javafx.application.Platform.runLater(() -> {
                    for (javafx.stage.Window w : javafx.stage.Window.getWindows()) {
                        if (w != main && w.isShowing()) {
                            w.hide();
                        }
                    }
                });
            }, "taskflow-smoke-closer-" + i);
            closer.setDaemon(true);
            closer.start();
            opener.run(); // 阻塞在 showAndWait，等上面的 hide 解开
        }
        return ok;
    }

    private static void add(java.util.List<String> names, java.util.List<Runnable> openers,
                            String name, Runnable r) {
        names.add(name);
        openers.add(r);
    }

    /** 切到日历页：按计划完成日看这个月每天压了多少活。 */
    public void showCalendarPage() {
        setLeft(null);
        setCenter(calendarPage);
        markMenu(navCalendar);
        if (calendarView != null) {
            calendarView.refresh();
        }
    }

    /** 切到时间线页：按计划区间看任务在时间轴上压在哪几周。 */
    public void showTimelinePage() {
        setLeft(null);
        setCenter(timelinePage);
        markMenu(navTimeline);
        if (timelineView != null) {
            timelineView.refresh();
        }
    }

    /** 预览/自动化验证用：日历翻到指定月份。 */
    public void previewCalendarMonth(int year, int month) {
        if (calendarView != null) {
            calendarView.showMonth(java.time.YearMonth.of(year, month));
        }
    }

    /** 高亮当前页对应的导航文字。 */
    private void markMenu(Label active) {
        if (menuBar == null) {
            return;
        }
        for (Node n : menuBar.getChildren()) {
            n.getStyleClass().remove("nav-active");
        }
        if (active != null) {
            active.getStyleClass().add("nav-active");
        }
    }

    /** 切到设置页：五类字典的维护界面。 */
    public void showSettingsPage() {
        showSettingsPage(-1);
    }

    /** 切到设置页并直接选中某个子菜单（0 项目 … 5 代码分支，6 流转规则）。 */
    public void showSettingsPage(int kindIndex) {
        setLeft(null);
        setCenter(settingsPage);
        markMenu(navSettings);
        settingsPage.refresh();
        if (kindIndex >= 0) {
            settingsPage.selectKind(kindIndex);
        }
    }

    private boolean isSettingsPage() {
        return getCenter() == settingsPage;
    }

    /** 预览/自动化验证用。 */
    public void selectSettingsKind(int idx) {
        settingsPage.selectKind(idx);
    }

    /** 预览/自动化验证用：按类别过滤并刷新。 */
    public void selectCategory(String code) {
        String name = "全部";
        for (Model.DictItem it : svc.dict(TaskService.DICT_CATEGORY)) {
            if (it.code().equals(code)) {
                name = it.name();
            }
        }
        fillingCategory = true;
        try {
            categoryFilter.setValue(name);
        } finally {
            fillingCategory = false;
        }
        reload();
    }

    /** 字典变化后刷新筛选下拉与列表，不动表格选中行。 */
    private void reloadNavOnly() {
        if (!isFolderPage() && !isSettingsPage()) {
            fillCategoryFilter();
            reload();
        }
    }

    // ---------------- 中间列表 ----------------

    // ---------------- 任务组列表页 ----------------

    private Node buildFolderPage() {
        folderSummary = new Label();
        folderSummary.getStyleClass().add("muted");

        // 第一行：字段名 + 条件（改完点“查询”或回车才生效）
        Label nameLabel = filterLabel("名称");
        fKeyword = new TextField();
        fKeyword.setPrefWidth(160);
        fKeyword.setMinWidth(120);
        fKeyword.setOnAction(e -> reloadFolders());
        javafx.scene.control.Tooltip.install(fKeyword,
                new javafx.scene.control.Tooltip("按 名称 / 地点 / 发布人 / 项目 模糊匹配"));

        Label stageLabel = filterLabel("状态");
        fStage = new ComboBox<>();
        fStage.setPrefWidth(104);
        fStage.setMinWidth(100);
        fStage.setMaxWidth(180);

        Label projectLabel = filterLabel("项目");
        fProject = new ComboBox<>();
        fProject.setPrefWidth(104);
        fProject.setMinWidth(100);
        fProject.setMaxWidth(230);

        Label requesterLabel = filterLabel("发布人");
        fRequester = new TextField();
        fRequester.setPrefWidth(130);
        fRequester.setOnAction(e -> reloadFolders());
        javafx.scene.control.Tooltip.install(fRequester,
                new javafx.scene.control.Tooltip("按发布人模糊匹配"));
        HBox.setHgrow(fRequester, Priority.ALWAYS);
        fRequester.setMaxWidth(320);
        AutoComplete.attach(fRequester, () -> {
            java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(svc.requesters());
            for (Model.Folder f : svc.folders()) {
                if (f.requester() != null && !f.requester().isBlank()) {
                    all.add(f.requester());
                }
            }
            return List.copyOf(all);
        });

        Label ownerLabel = filterLabel("负责人");
        fOwner = new TextField();
        fOwner.setPrefWidth(130);
        fOwner.setOnAction(e -> reloadFolders());
        javafx.scene.control.Tooltip.install(fOwner,
                new javafx.scene.control.Tooltip("按任务组负责人模糊匹配"));
        HBox.setHgrow(fOwner, Priority.ALWAYS);
        fOwner.setMaxWidth(260);
        AutoComplete.attach(fOwner, () -> {
            java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(svc.owners());
            for (Model.Folder f : svc.folders()) {
                if (f.owner() != null && !f.owner().isBlank()) {
                    all.add(f.owner());
                }
            }
            return List.copyOf(all);
        });

        // 窗口拉宽时条件往后撑、铺满整行（不换行）；到了上限多出来的都给“名称”
        HBox.setHgrow(fKeyword, Priority.ALWAYS);
        fKeyword.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(fStage, Priority.ALWAYS);
        HBox.setHgrow(fProject, Priority.ALWAYS);

        // 折叠区（“更多”）：发布人 + 安排时间区间 + 清除
        Label rangeLabel = filterLabel("安排时间");
        fFrom = new DatePicker();
        fFrom.setPromptText("yyyy-MM-dd");
        fFrom.setPrefWidth(140);
        fFrom.setMinWidth(110);

        fTo = new DatePicker();
        fTo.setPromptText("yyyy-MM-dd");
        fTo.setPrefWidth(140);
        fTo.setMinWidth(110);

        Label tilde = new Label("至");
        tilde.getStyleClass().add("muted");

        Button clear = new Button("清除");
        clear.getStyleClass().add("btn-ghost");
        clear.setOnAction(e -> clearFolderFilters());

        Button query = new Button("查询");
        query.getStyleClass().add("btn-primary");
        query.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        query.setOnAction(e -> {
            folderPageIndex = 0;
            reloadFolders();
        });

        Button add = new Button("+ 新增");
        add.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        add.getStyleClass().add("btn-ghost");
        add.setOnAction(e -> Dialogs.newFolder(svc).ifPresent(id -> {
            folderPageIndex = Integer.MAX_VALUE;
            reloadFolders();
        }));

        Button export = new Button("导出");
        export.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        export.getStyleClass().add("btn-ghost");
        export.setOnAction(e -> exportFolders());

        // 任务组批量：一批组一起改状态 / 挪项目 / 清理，比一个个点右键快得多
        Button fBatch = new Button("批量");
        fBatch.getStyleClass().add("btn-ghost");
        fBatch.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        javafx.scene.control.ContextMenu fBatchMenu = new javafx.scene.control.ContextMenu();
        MenuItem fmiStage = new MenuItem("批量改状态…");
        fmiStage.setOnAction(e -> batchFolderStage());
        MenuItem fmiProject = new MenuItem("批量改所属项目…");
        fmiProject.setOnAction(e -> batchFolderProject());
        MenuItem fmiDel = new MenuItem("批量删除任务组…");
        fmiDel.setOnAction(e -> batchDeleteFolders());
        fBatchMenu.getItems().addAll(fmiStage, fmiProject, new SeparatorMenuItem(), fmiDel);
        fBatchMenu.setOnShowing(e -> {
            int n = selectedFolderIds().size();
            String suffix = n > 0 ? "（已选 " + n + " 个）" : "";
            fmiStage.setText("批量改状态…" + suffix);
            fmiProject.setText("批量改所属项目…" + suffix);
            fmiDel.setText("批量删除任务组…" + suffix);
        });
        fBatch.setOnAction(e ->
                fBatchMenu.show(fBatch, javafx.geometry.Side.BOTTOM, 0, 4));

        FilterBar fb = new FilterBar();
        fb.unit(nameLabel, fKeyword);
        fb.unit(stageLabel, fStage);
        fb.unit(projectLabel, fProject);
        fb.unit(requesterLabel, fRequester);
        fb.unit(ownerLabel, fOwner);
        fb.unit(rangeLabel, fFrom, tilde, fTo);
        fb.unit(clear);
        fb.buttons(query, fb.toggle, add, fBatch, export);
        if (Boolean.getBoolean("taskflow.preview.more")) {
            fb.open = true;
        }
        javafx.application.Platform.runLater(fb::layoutChildren);

        VBox bar = fb.root;

        folderTable = new TableView<>();
        Label fEmptyTitle = new Label("没有匹配的任务组");
        fEmptyTitle.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: " + Theme.ink("#6b7280") + ";");
        Label fEmptyTip = new Label("换个筛选条件试试；任务组用来按批次/项目把任务归堆，建组时还能顺手批量录入任务。");
        fEmptyTip.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#9aa3af") + ";");
        Button fEmptyAdd = new Button("+ 新增任务组");
        fEmptyAdd.getStyleClass().add("btn-primary");
        fEmptyAdd.setOnAction(e -> Dialogs.newFolder(svc).ifPresent(id -> {
            folderPageIndex = Integer.MAX_VALUE;
            reloadFolders();
        }));
        VBox fEmptyBox = new VBox(8, fEmptyTitle, fEmptyTip, fEmptyAdd);
        fEmptyBox.setAlignment(Pos.CENTER);
        fEmptyBox.setMaxWidth(Double.MAX_VALUE);
        folderTable.setPlaceholder(fEmptyBox);
        folderTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        // Region 的 maxWidth 默认等于它自己的 prefWidth，而表格容器的 prefWidth 又是由表格算出来的
        // —— 「容器宽 = 表格宽、表格宽 = 容器宽」互相咬住，宽度被钉死；窗口拉宽不跟、缩窄顶出错位。
        folderTable.setMaxWidth(Double.MAX_VALUE);
        folderTable.setFixedCellSize(rowH);
        // 批量操作要靠多选，JavaFX 默认是单选：不显式打开，Ctrl+点击也只会挪走选中行
        folderTable.getSelectionModel().setSelectionMode(
                javafx.scene.control.SelectionMode.MULTIPLE);
        folderTable.setRowFactory(tv -> {
            TableRow<Model.Folder> row = new TableRow<>();
            // 双击 = 跳到任务列表并筛选该组全部任务（含已完成）；查看详情走右键菜单
            row.setOnMouseClicked(ev -> {
                if (ev.getClickCount() == 2 && !row.isEmpty()) {
                    Model.Folder f = row.getItem();
                    if (f != null) {
                        jumpToFolderTasks(f.id(), true);
                    }
                }
            });
            row.itemProperty().addListener((o, a, f) ->
                    row.setContextMenu(f == null ? null : folderMenu(row)));
            attachDropTargetFolder(row);
            return row;
        });

        TableColumn<Model.Folder, String> name = folderCol(terms.folder() + "名称", 220, Model.Folder::name);
        name.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                setStyle(empty ? "" : "-fx-font-weight: bold; -fx-text-fill: " + Theme.ink("#111827") + ";");
            }
        });

        // 状态：文字按阶段上色，一眼分得出未开始 / 进行中 / 测试中 / 已完成（名称与颜色都来自字典）
        TableColumn<Model.Folder, String> stage = folderCol(terms.status(), 90, Model.Folder::stage);
        stage.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(svc.stageName(v));
                    setStyle("-fx-text-fill: " + svc.stageColor(v) + "; -fx-font-weight: bold;");
                }
            }
        });

        TableColumn<Model.Folder, String> project = folderCol(terms.project(), 120,
                f -> blankTo(f.projectName()));
        TableColumn<Model.Folder, String> scheduled = folderCol("安排时间", 100,
                f -> blankTo(f.scheduledAt()));
        TableColumn<Model.Folder, String> place = folderCol("地点", 140, f -> blankTo(f.place()));
        TableColumn<Model.Folder, String> owner = folderCol(terms.owner(), 80, f -> blankTo(f.owner()));
        TableColumn<Model.Folder, String> requester = folderCol(terms.requester(), 80, f -> blankTo(f.requester()));
        TableColumn<Model.Folder, String> tasks = folderCol(terms.task(), 60,
                f -> String.valueOf(f.taskCount()));
        TableColumn<Model.Folder, String> open = folderCol("未完成", 70,
                f -> String.valueOf(f.openCount()));
        // 19 个组里哪个在堆：一次查出每组逾期数，别点进去才知道
        java.util.Map<Long, Integer> lateByFolder = svc.overdueByFolder();
        TableColumn<Model.Folder, String> lateCol = folderCol("逾期", 56, f -> {
            int n = lateByFolder.getOrDefault(f.id(), 0);
            return n == 0 ? "-" : String.valueOf(n);
        });
        lateCol.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                if (empty || v == null || "-".equals(v)) {
                    setStyle("-fx-text-fill: " + Theme.ink("#8B95A5") + ";");
                } else {
                    setStyle("-fx-text-fill: " + Theme.ink("#b42318")
                            + "; -fx-font-weight: bold; -fx-font-size: 11.5px;");
                }
            }
        });
        // 这两个数字是入口：点一下跳到任务列表并选中该任务组
        jumpCell(tasks, true);
        jumpCell(open, false);
        // 进度：任务组最容易问的一句话是“这组干到哪了”，
        // 两个数字（3 / 8）要心算，一根小进度条一眼就有答案。
        TableColumn<Model.Folder, String> progress = folderCol("进度", 96, f -> {
            int total = f.taskCount();
            int done = Math.max(0, total - f.openCount());
            return total == 0 ? "-" : done + "/" + total;
        });
        progress.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                Model.Folder f = empty || getTableRow() == null ? null : getTableRow().getItem();
                int total = f == null ? 0 : f.taskCount();
                if (empty || f == null || total == 0) {
                    setText(empty ? null : "-");
                    setGraphic(null);
                    return;
                }
                int done = Math.max(0, total - f.openCount());
                double ratio = (double) done / total;
                // 用两块 Region 自绘进度条：JavaFX 的 ProgressBar 在 34px 行高里会被压成一根发丝
                javafx.scene.layout.Region track = new javafx.scene.layout.Region();
                track.setPrefSize(56, 6);
                track.setMinSize(56, 6);
                track.setMaxSize(56, 6);
                track.setStyle("-fx-background-color: #eceff4; -fx-background-radius: 3;");
                javafx.scene.layout.Region fill = new javafx.scene.layout.Region();
                fill.setPrefSize(ratio <= 0 ? 0 : Math.max(3, 56 * ratio), 6);
                fill.setMinSize(Math.max(3, 56 * ratio), 6);
                fill.setMaxSize(Math.max(3, 56 * ratio), 6);
                fill.setStyle("-fx-background-color: " + (ratio >= 1 ? "#12b76a" : "#2f6fed")
                        + "; -fx-background-radius: 3;");
                javafx.scene.layout.StackPane bar = new javafx.scene.layout.StackPane(track, fill);
                javafx.scene.layout.StackPane.setAlignment(fill, Pos.CENTER_LEFT);
                bar.setAlignment(Pos.CENTER_LEFT);
                Label lbl = new Label(v);
                lbl.setStyle("-fx-font-size: 11px; -fx-text-fill: "
                        + (ratio >= 1 ? "#12b76a" : "#5b6472") + ";");
                javafx.scene.layout.HBox box = new javafx.scene.layout.HBox(6, bar, lbl);
                box.setAlignment(Pos.CENTER_LEFT);
                javafx.scene.control.Tooltip.install(box,
                        new javafx.scene.control.Tooltip("已完成 " + done + " / 共 " + total + " 条任务"));
                setText(null);
                setGraphic(box);
            }
        });

        // 列头排序（与任务页一致）：任务组全量加载，排序在内存里做，不影响分页
        sortableFolderHeader(name, "name");
        sortableFolderHeader(project, "project");
        sortableFolderHeader(stage, "stage");
        sortableFolderHeader(scheduled, "scheduled");
        sortableFolderHeader(place, "place");
        sortableFolderHeader(owner, "owner");
        sortableFolderHeader(requester, "requester");
        sortableFolderHeader(tasks, "tasks");
        sortableFolderHeader(open, "open");

        registerFolderColumn("name", name);
        registerFolderColumn("project", project);
        registerFolderColumn("stage", stage);
        registerFolderColumn("scheduled", scheduled);
        registerFolderColumn("place", place);
        registerFolderColumn("owner", owner);
        registerFolderColumn("requester", requester);
        registerFolderColumn("tasks", tasks);
        registerFolderColumn("open", open);
        registerFolderColumn("late", lateCol);
        registerFolderColumn("progress", progress);        loadColumnPrefs();
        rebuildFolderColumns();

        // 窄窗口（<900px）：9 列在 700px 里每列只剩三四十像素，列名全变省略号。
        // 收起“安排时间 / 地点 / 未完成”三列，并把常看的几列保一个能显示完整列名的宽度。
        folderNarrowCols.add(scheduled);
        folderNarrowCols.add(place);
        folderNarrowCols.add(open);
        folderNarrowCols.add(progress);
        folderMinCols.put(stage, 66.0);
        folderMinCols.put(owner, 76.0);
        folderMinCols.put(requester, 76.0);
        folderMinCols.put(tasks, 56.0);


        // 列宽按列身份记权重（不按下标）：窄窗口收起几列后，下标会错位，
        // 用身份记就自动把宽度摊给还在的列。
        java.util.Map<TableColumn<Model.Folder, String>, Double> fratio =
                new java.util.LinkedHashMap<>();
        fratio.put(name, 0.225);
        fratio.put(project, 0.135);
        fratio.put(stage, 0.09);
        fratio.put(scheduled, 0.11);
        fratio.put(place, 0.14);
        fratio.put(owner, 0.08);
        fratio.put(requester, 0.08);
        fratio.put(tasks, 0.065);
        fratio.put(open, 0.075);
        fratio.put(progress, 0.12);
        folderWeights.putAll(fratio);
        folderTable.widthProperty().addListener((o, a, b) -> fitFolderColumns());

        Label tip = new Label("双击查看详情，右键可查看 / 编辑 / 删除 / 直接改状态，Ctrl+点击可多选后批量处理");
        tip.getStyleClass().add("muted");
        Region footSpacer = new Region();
        HBox.setHgrow(footSpacer, Priority.ALWAYS);
        HBox foot = new HBox(8, tip, footSpacer, folderSummary);
        foot.setAlignment(Pos.CENTER_LEFT);
        foot.getStyleClass().add("foot-bar");

        // 与任务页同样处理：白底容器吃掉剩余高度，表格只占整行，底部永远不留半行
        javafx.scene.layout.Pane fw = new javafx.scene.layout.Pane(folderTable);
        fw.getStyleClass().add("table-card");
        fw.setMinWidth(0);
        fw.setMaxWidth(Double.MAX_VALUE);
        fw.setMaxHeight(Double.MAX_VALUE);
        javafx.scene.shape.Rectangle fclip = new javafx.scene.shape.Rectangle();
        fclip.widthProperty().bind(fw.widthProperty());
        fclip.heightProperty().bind(fw.heightProperty());
        fw.setClip(fclip);
        Runnable fsize = () -> {
            double avail = fw.getHeight();
            int cap = folderPageSize.getValue() == null ? 10 : folderPageSize.getValue();
            int rows = (int) Math.floor((avail - headH) / rowH);
            rows = Math.max(3, Math.min(rows, cap));
            double h = headH + rowH * rows;
            if (h > avail) {
                h = avail;
            }
            folderTable.resizeRelocate(0, 0, fw.getWidth(), h);
            // 显式把首选宽度钉到容器宽度：否则 Pane 下一轮布局会拿「列宽之和」当表格宽度，
            // 表格首选宽度顶满根节点、超过窗口，弹窗关闭触发重排时把窗口撑宽、右侧留白，且不自己恢复。
            folderTable.setPrefWidth(fw.getWidth());
            folderTable.setMinHeight(h);
            folderTable.setPrefHeight(h);
            folderTable.setMaxHeight(h);
        };
        fw.widthProperty().addListener((o, a, b) -> fsize.run());
        fw.heightProperty().addListener((o, a, b) -> fsize.run());

        HBox fpager = pagerBar(folderPageSize, folderPrev, folderPageInfo, folderNext, folderPageTotal);
        VBox box = new VBox(0, bar, fw, fpager, foot);
        box.setPadding(new Insets(10, 12, 0, 12));
        VBox.setVgrow(fw, Priority.ALWAYS);
        folderTableFit = fsize;
        javafx.application.Platform.runLater(() -> folderTableFit.run());
        return box;
    }

    /** 筛选条件前的小字段名。 */
    private static Label filterLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("field-label");
        l.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        return l;
    }

    private TableColumn<Model.Folder, String> folderCol(
            String name, double width, java.util.function.Function<Model.Folder, String> getter) {
        TableColumn<Model.Folder, String> c = new TableColumn<>(name);
        c.setPrefWidth(width);
        c.setSortable(false);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(getter.apply(d.getValue())));
        return c;
    }

    /** 把数量列做成可点的链接：点一下跳到任务列表，并按该任务组筛选。 */
    private void jumpCell(TableColumn<Model.Folder, String> col, boolean includeDone) {
        col.setCellFactory(c -> new TableCell<>() {
            {
                setOnMouseClicked(e -> {
                    if (isEmpty() || getItem() == null || "0".equals(getItem()) || getTableRow() == null) {
                        return;
                    }
                    Model.Folder f = getTableRow().getItem();
                    if (f == null || f.taskCount() == 0) {
                        return;
                    }
                    e.consume();
                    jumpToFolderTasks(f.id(), includeDone);
                });
            }

            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                boolean hot = !empty && v != null && !"0".equals(v);
                setStyle(hot
                        ? "-fx-text-fill: " + Theme.ink("#2f6fed") + "; -fx-underline: true; -fx-cursor: hand;"
                        : "-fx-text-fill: " + Theme.ink("#9aa3af") + ";");
                javafx.scene.control.Tooltip.install(this, hot
                        ? new javafx.scene.control.Tooltip("点击查看这个任务组的"
                            + (includeDone ? "全部 " : "未完成 ") + v + " 条任务")
                        : null);
            }
        });
    }

    /** 仅自动化预览用：把搜索词填进搜索框并查一次（验证“搜索能搜到已完成的任务”）。 */
    public void previewSearch(String text) {
        searchField.setText(text);
        applyQuery();
    }

    /** 跳到任务列表并选中指定任务组。includeDone=true 表示连同已完成一起看。 */
    public void jumpToFolderTasks(long folderId, boolean includeDone) {
        showTaskPage();
        showDone.setSelected(includeDone);
        selectFolder(folderId);
    }

    /** 行右键菜单：查看 / 编辑 / 删除 / 标记（标记就是从设置里的任务组状态下拉选一个）。 */
    private ContextMenu folderMenu(TableRow<Model.Folder> row) {
        Model.Folder f = row.getItem();
        ContextMenu menu = new ContextMenu();

        MenuItem view = new MenuItem("查看");
        view.setOnAction(e -> Dialogs.viewFolder(svc, f));

        MenuItem edit = new MenuItem("编辑");
        edit.setOnAction(e -> {
            if (Dialogs.editFolder(svc, f)) {
                reloadFolders();
            }
        });

        MenuItem del = new MenuItem("删除");
        del.setOnAction(e -> deleteFolder(f));

        // 复制任务组：上一批改改就能当这一批用，比重新建组再录任务快
        MenuItem dup = new MenuItem("复制任务组（含 " + f.taskCount() + " 条任务）");
        dup.setOnAction(e -> {
            try {
                long newId = svc.duplicateFolder(f.id());
                folderPageIndex = Integer.MAX_VALUE;
                reloadFolders();
                folderSummary.setText("已复制任务组「" + f.name() + "」为副本（任务全部重置为待开始）#"
                        + newId);
            } catch (com.taskflow.core.DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });

        // 状态标记不再做成“标记 ▸”二级子菜单：悬停再点容易误触、也看不出当前是哪个状态，
        // 直接平铺成一层——当前状态打勾，点一下就切，和顶栏下拉一个手感。
        menu.getItems().addAll(view, edit, dup, del, new javafx.scene.control.SeparatorMenuItem());
        for (Model.DictItem it : svc.dict(TaskService.DICT_STAGE)) {
            boolean cur = it.code().equals(f.stage());
            MenuItem mi = new MenuItem((cur ? "✓ " : "") + "标记为" + it.name());
            mi.setOnAction(e -> markFolder(f, it.code()));
            menu.getItems().add(mi);
        }
        return menu;
    }

    /** 自动化预览用：返回任务组列表第一行的右键菜单（不弹出）。 */
    public ContextMenu demoFolderMenu() {
        if (folderTable == null) {
            return null;
        }
        for (Node n : folderTable.lookupAll(".table-row-cell")) {
            if (n instanceof TableRow<?> r && !r.isEmpty()) {
                @SuppressWarnings("unchecked")
                TableRow<Model.Folder> fr = (TableRow<Model.Folder>) r;
                return folderMenu(fr);
            }
        }
        return null;
    }

    private void markFolder(Model.Folder f, String stage) {
        if (stage.equals(f.stage())) {
            return;
        }
        try {
            // 只改状态：其余字段原样带回去（尤其负责人，别因为少了参数被清空）
            svc.updateFolder(f.id(), f.name(), f.owner(), f.scheduledAt(), f.place(), f.requester(),
                    f.projectId() > 0 ? f.projectId() : null, stage, false, false);
            reloadFolders();
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    private void deleteFolder(Model.Folder f) {
        String msg;
        if (f.taskCount() > 0) {
            // 组里还有任务时，确认框必须先把「会一起删掉」说清楚，不能删完才让用户发现
            msg = "「" + f.name() + "」下面还有 " + f.taskCount() + " 条" + terms.task() + "。\n"
                    + "删除" + terms.folder() + "会把这些" + terms.task() + "一起删掉（都会进回收站，可逐条恢复）。\n"
                    + "确认删除？";
        } else {
            msg = "确认删除「" + f.name() + "」？只删" + terms.folder() + "本身，不改动其它数据。";
        }
        if (!Dialogs.confirm(msg)) {
            return;
        }
        try {
            svc.deleteFolder(f.id());
            reloadFolders();
            reload();
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    // ---------------- 任务组批量操作 ----------------

    /** 任务组列表里选中的 id（多选）。 */
    private List<Long> selectedFolderIds() {
        List<Long> out = new java.util.ArrayList<>();
        for (Model.Folder f : folderTable.getSelectionModel().getSelectedItems()) {
            if (f != null) {
                out.add(f.id());
            }
        }
        return out;
    }

    private boolean requireFolderSelection(List<Long> ids) {
        if (ids.isEmpty()) {
            Dialogs.info("先在任务组列表里选中要处理的组（Ctrl+点击可多选，Shift+点击选一段）");
            return false;
        }
        return true;
    }

    /** 字典下拉：统一显示 name（record 默认 toString 会把整串字段都打出来）。 */
    private javafx.scene.control.ComboBox<Model.DictItem> dictCombo(String kind, boolean allowNone) {
        javafx.scene.control.ComboBox<Model.DictItem> combo = new javafx.scene.control.ComboBox<>();
        if (allowNone) {
            combo.getItems().add(null);
        }
        combo.getItems().addAll(svc.dict(kind));
        combo.setPrefWidth(240);
        javafx.util.StringConverter<Model.DictItem> cv = new javafx.util.StringConverter<>() {
            @Override
            public String toString(Model.DictItem it) {
                return it == null ? "（不指定）" : it.name();
            }

            @Override
            public Model.DictItem fromString(String s) {
                return null;
            }
        };
        combo.setConverter(cv);
        combo.getSelectionModel().selectFirst();
        return combo;
    }

    /** 批量改任务组状态：状态清单来自设置里的任务组状态字典。 */
    private void batchFolderStage() {
        List<Long> ids = selectedFolderIds();
        if (!requireFolderSelection(ids)) {
            return;
        }
        if (svc.dict(TaskService.DICT_STAGE).isEmpty()) {
            Dialogs.info("设置里还没有任务组状态，先去设置里加一个");
            return;
        }
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d = new javafx.scene.control.Dialog<>();
        Dialogs.attach(d);
        d.setTitle("批量改任务组状态");
        d.setHeaderText("把选中的 " + ids.size() + " 个任务组标记为：");
        javafx.scene.control.ComboBox<Model.DictItem> combo =
                dictCombo(TaskService.DICT_STAGE, false);
        d.getDialogPane().setContent(new javafx.scene.layout.VBox(8, combo));
        d.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK,
                javafx.scene.control.ButtonType.CANCEL);
        String shot = System.getProperty("taskflow.screenshot.fbatchstage");
        if (shot != null && !shot.isBlank()) {
            d.show();
            Screenshot.capture(d.getDialogPane().getScene(), shot, true);
            return;
        }
        java.util.Optional<javafx.scene.control.ButtonType> r = d.showAndWait();
        if (r.isEmpty() || r.get() != javafx.scene.control.ButtonType.OK) {
            return;
        }
        Model.DictItem pick = combo.getValue();
        if (pick == null) {
            return;
        }
        try {
            int n = svc.bulkFolderStage(ids, pick.code());
            reloadFolders();
            folderSummary.setText("已把 " + n + " 个任务组标记为「" + pick.name() + "」");
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    /** 批量改任务组所属项目，可顺带把组内任务的项目一起改。 */
    private void batchFolderProject() {
        List<Long> ids = selectedFolderIds();
        if (!requireFolderSelection(ids)) {
            return;
        }
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d = new javafx.scene.control.Dialog<>();
        Dialogs.attach(d);
        d.setTitle("批量改所属项目");
        d.setHeaderText("把选中的 " + ids.size() + " 个任务组挂到项目下：");
        javafx.scene.control.ComboBox<Model.DictItem> combo = dictCombo(TaskService.DICT_PROJECT, true);
        combo.getSelectionModel().selectFirst();
        javafx.scene.control.CheckBox sync = new javafx.scene.control.CheckBox(
                "同时把组内任务的项目也改成这个（任务自己挂的项目会被覆盖）");
        sync.setSelected(true);
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(10, combo, sync);
        d.getDialogPane().setContent(box);
        d.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK, javafx.scene.control.ButtonType.CANCEL);
        String shot = System.getProperty("taskflow.screenshot.fbatchproj");
        if (shot != null && !shot.isBlank()) {
            d.show();
            Screenshot.capture(d.getDialogPane().getScene(), shot, true);
            return;
        }
        java.util.Optional<javafx.scene.control.ButtonType> r = d.showAndWait();
        if (r.isEmpty() || r.get() != javafx.scene.control.ButtonType.OK) {
            return;
        }
        Model.DictItem it = combo.getValue();
        Long projectId = it == null ? null : it.id();
        try {
            int n = svc.bulkFolderProject(ids, projectId, sync.isSelected());
            reloadFolders();
            reload();
            folderSummary.setText("已把 " + n + " 个任务组挂到「"
                    + (it == null ? "不指定项目" : it.name()) + "」");
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    /** 批量把任务组放进回收站：组里的任务一起进去，确认框先把数量说清楚。 */
    private void batchDeleteFolders() {
        List<Long> ids = selectedFolderIds();
        if (!requireFolderSelection(ids)) {
            return;
        }
        // 选中组里一共有多少条任务：确认框必须先说清楚要连带删掉多少，别让用户删完才发现
        int tasks = 0;
        List<Model.Folder> known = new java.util.ArrayList<>();
        if (folderTable != null) {
            known.addAll(folderTable.getItems());
        } else {
            known.addAll(svc.folders());
        }
        for (Model.Folder f : known) {
            if (ids.contains(f.id())) {
                tasks += f.taskCount();
            }
        }
        String msg = "把选中的 " + ids.size() + " 个任务组放进回收站？";
        if (tasks > 0) {
            msg += "\n这些组下面还有 " + tasks + " 条" + terms.task() + "，会一起删掉（都进回收站，可逐条恢复）。";
        }
        if (!Dialogs.confirm(msg)) {
            return;
        }
        try {
            TaskService.FolderDeleteResult res = svc.bulkDeleteFolders(ids);
            reloadFolders();
            reload();
            folderSummary.setText("已删除 " + res.deleted() + " 个任务组"
                    + (res.tasksDeleted() > 0 ? "，连带 " + res.tasksDeleted() + " 条" + terms.task() : "")
                    + "（可在回收站恢复）");
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    /** 刷新任务组列表（每次进页面、增删改之后都调）。 */    /** 任务组列表的排序键与方向（点列头切换）。任务组是全量加载的，直接在内存里排。 */
    private String folderSortKey = "name";
    private boolean folderSortAsc = true;

    private List<Model.Folder> sortFolders(List<Model.Folder> in) {
        List<Model.Folder> out = new java.util.ArrayList<>(in);
        // 中文按拼音排才符合直觉（String.compareTo 是按 Unicode 码位，会排成 内/分/回 这种乱序）
        java.text.Collator coll = java.text.Collator.getInstance(java.util.Locale.CHINA);
        java.util.Comparator<String> cmp = (a, b) -> coll.compare(
                a == null ? "" : a, b == null ? "" : b);
        java.util.Comparator<Model.Folder> c;
        switch (folderSortKey) {
            case "stage" -> c = java.util.Comparator.comparing(Model.Folder::stage, cmp);
            case "project" -> c = java.util.Comparator.comparing(Model.Folder::projectName, cmp);
            case "scheduled" -> c = java.util.Comparator.comparing(Model.Folder::scheduledAt, cmp);
            case "place" -> c = java.util.Comparator.comparing(Model.Folder::place, cmp);
            case "owner" -> c = java.util.Comparator.comparing(Model.Folder::owner, cmp);
            case "requester" -> c = java.util.Comparator.comparing(Model.Folder::requester, cmp);
            case "tasks" -> c = java.util.Comparator.comparingInt(Model.Folder::taskCount);
            case "open" -> c = java.util.Comparator.comparingInt(Model.Folder::openCount);
            default -> c = java.util.Comparator.comparing(Model.Folder::name, cmp);
        }
        if (!folderSortAsc) {
            c = c.reversed();
        }
        out.sort(c.thenComparingLong(Model.Folder::id));
        return out;
    }

    /** 任务组表头排序：与任务页一致的手感（点同一列切换正反序）。 */
    private void sortableFolderHeader(TableColumn<Model.Folder, String> column, String key) {
        Label up = new Label("▲");
        Label down = new Label("▼");
        for (Label a : new Label[]{up, down}) {
            a.setStyle("-fx-font-size: 10px; -fx-padding: 0;");
            a.setMinWidth(10);
            a.setPrefWidth(10);
        }
        HBox arrows = new HBox(0, up, down);
        arrows.setAlignment(Pos.CENTER_RIGHT);
        arrows.setMinWidth(0);
        arrows.setPrefWidth(0);
        Label nameLabel = new Label(column.getText());
        nameLabel.getStyleClass().add("th-label");
        nameLabel.setMinWidth(0);
        nameLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(nameLabel, Priority.ALWAYS);
        HBox head = new HBox(4, nameLabel, arrows);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setMinWidth(0);
        head.prefWidthProperty().bind(column.widthProperty().subtract(6));
        head.setStyle("-fx-cursor: hand;");
        javafx.scene.control.Tooltip.install(head,
                new javafx.scene.control.Tooltip("点击表头切换升序 / 降序；右键可增减列"));
        head.setOnContextMenuRequested(ev -> {
            javafx.scene.control.ContextMenu m = columnMenu(false);
            m.show(head, ev.getScreenX(), ev.getScreenY());
            ev.consume();
        });
        column.setGraphic(head);
        column.setText("");
        column.setSortable(false);
        head.setOnMouseClicked(e -> {
            if (e.getButton() != javafx.scene.input.MouseButton.PRIMARY) {
                return;
            }
            if (key.equals(folderSortKey)) {
                folderSortAsc = !folderSortAsc;
            } else {
                folderSortKey = key;
                folderSortAsc = !("scheduled".equals(key));
            }
            applyFolderSortArrows();
            reloadFolders();
            e.consume();
        });
        folderSortHeaders.add(new Object[]{key, up, down});
        applyFolderSortArrows();
    }

    private final java.util.List<Object[]> folderSortHeaders = new java.util.ArrayList<>();

    private void applyFolderSortArrows() {
        for (Object[] h : folderSortHeaders) {
            boolean active = h[0].equals(folderSortKey);
            Label up = (Label) h[1];
            Label down = (Label) h[2];
            setShown(up, active && folderSortAsc);
            setShown(down, active && !folderSortAsc);
            up.setTextFill(Theme.inkColor("#2f6fed"));
            down.setTextFill(Theme.inkColor("#2f6fed"));
        }
    }

    public void reloadFolders() {
        if (folderTable == null) {
            return;
        }
        trimFolderInputs();
        List<Model.Folder> all = svc.folders();
        fillFolderFilters(all);
        List<Model.Folder> fs = all.stream().filter(this::folderMatch).toList();
        fs = sortFolders(fs);
        folderAll.setAll(fs);
        applyFolderPage();

        int openTotal = 0;
        int doing = 0;
        for (Model.Folder f : fs) {
            openTotal += f.openCount();
            if (!"DONE".equals(f.stage())) {
                doing++;
            }
        }
        folderSummary.setText("共 " + fs.size() + " 个任务组 · 未完成 " + openTotal + " 条任务 · "
                + doing + " 个还没全部完成");
    }

    /** 查询前去掉输入框首尾空格，并回写到控件里（看得见，不影响后续输入）。 */
    private void trimFolderInputs() {
        if (fKeyword != null && fKeyword.getText() != null) {
            String t = fKeyword.getText();
            if (!t.equals(t.trim())) {
                fKeyword.setText(t.trim());
            }
        }
        if (fRequester != null && fRequester.getText() != null) {
            String t = fRequester.getText();
            if (!t.equals(t.trim())) {
                fRequester.setText(t.trim());
            }
        }
        if (fOwner != null && fOwner.getText() != null) {
            String t = fOwner.getText();
            if (!t.equals(t.trim())) {
                fOwner.setText(t.trim());
            }
        }
    }

    /** 重建两个下拉的选项（不带条数），并尽量保留当前选中项。 */
    private void fillFolderFilters(List<Model.Folder> all) {
        folderFilling = true;
        try {
            // 状态
            String keepStage = fStageCode();
            List<String> sLabels = new java.util.ArrayList<>();
            fStageCodes.clear();
            sLabels.add("全部");
            fStageCodes.add("");
            for (Model.DictItem it : svc.dict(TaskService.DICT_STAGE)) {
                long n = all.stream().filter(f -> it.code().equals(f.stage())).count();
                if (n == 0) {
                    continue;
                }
                sLabels.add(it.name());
                fStageCodes.add(it.code());
            }
            fStage.getItems().setAll(sLabels);
            fStage.getSelectionModel().select(Math.max(fStageCodes.indexOf(keepStage), 0));

            // 所属项目
            long keepProj = fProjectId();
            List<String> pLabels = new java.util.ArrayList<>();
            fProjectIds.clear();
            pLabels.add("全部");
            fProjectIds.add(0L);
            for (Model.DictItem p : svc.dict(TaskService.DICT_PROJECT)) {
                long n = all.stream().filter(f -> f.projectId() == p.id()).count();
                if (n == 0) {
                    continue;
                }
                pLabels.add(p.name());
                fProjectIds.add(p.id());
            }
            fProject.getItems().setAll(pLabels);
            Integer pi = fProjectIds.indexOf(keepProj);
            fProject.getSelectionModel().select(pi < 0 ? 0 : pi);

            // 发布人改成输入框，按包含匹配，不再维护下拉选项
        } finally {
            folderFilling = false;
        }
    }

    private String fStageCode() {
        int i = fStage == null ? -1 : fStage.getSelectionModel().getSelectedIndex();
        return i >= 0 && i < fStageCodes.size() ? fStageCodes.get(i) : "";
    }

    private long fProjectId() {
        int i = fProject == null ? -1 : fProject.getSelectionModel().getSelectedIndex();
        return i >= 0 && i < fProjectIds.size() ? fProjectIds.get(i) : 0L;
    }

    private boolean folderMatch(Model.Folder f) {
        String kw = fKeyword == null ? null : fKeyword.getText();
        if (kw != null && !kw.isBlank()) {
            String hay = (nz(f.name()) + " " + nz(f.place()) + " " + nz(f.requester())
                    + " " + nz(f.projectName())).toLowerCase();
            if (!hay.contains(kw.trim().toLowerCase())) {
                return false;
            }
        }
        String st = fStageCode();
        if (!st.isEmpty() && !st.equals(f.stage())) {
            return false;
        }
        long pid = fProjectId();
        if (pid > 0 && f.projectId() != pid) {
            return false;
        }
        String req = fRequester == null ? null : fRequester.getText();
        if (req != null && !req.isBlank()
                && !nz(f.requester()).toLowerCase().contains(req.trim().toLowerCase())) {
            return false;
        }
        String own = fOwner == null ? null : fOwner.getText();
        if (own != null && !own.isBlank()
                && !nz(f.owner()).toLowerCase().contains(own.trim().toLowerCase())) {
            return false;
        }
        if ((fFrom != null && fFrom.getValue() != null) || (fTo != null && fTo.getValue() != null)) {
            java.time.LocalDate d = folderDate(f);
            if (d == null) {
                return false;
            }
            if (fFrom.getValue() != null && d.isBefore(fFrom.getValue())) {
                return false;
            }
            if (fTo.getValue() != null && d.isAfter(fTo.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static java.time.LocalDate folderDate(Model.Folder f) {
        String s = f.scheduledAt();
        if (s == null || s.length() < 10) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(s.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private void clearFolderFilters() {
        folderFilling = true;
        try {
            fKeyword.clear();
            fStage.getSelectionModel().select(0);
            fProject.getSelectionModel().select(0);
            fRequester.clear();
            if (fOwner != null) {
                fOwner.clear();
            }
            fFrom.setValue(null);
            fTo.setValue(null);
        } finally {
            folderFilling = false;
        }
        reloadFolders();
    }

    /**
     * 自适应筛选栏：条件按顺序尽量塞进第一行，宽度不够的才收进「更多」。
     * 拉宽窗口会把折叠项自动拉回来；全部放得下时「更多」按钮自动隐藏。
     */
    private static final class FilterBar {
        final HBox row = new HBox(6);
        final javafx.scene.layout.FlowPane more = new javafx.scene.layout.FlowPane(6, 8);
        final HBox buttons = new HBox(6);
        final Button toggle = new Button("更多 ▾");
        final java.util.List<HBox> units = new java.util.ArrayList<>();
        final VBox root = new VBox(8);
        boolean open;
        private int lastFit = -1;
        private boolean lastOverflow;
        private boolean busy;
        /** 按钮区的实测宽度：Button 在 skin/CSS 就绪前 prefWidth 是 0，直接测量会把宽度估小。 */
        private double buttonsW;
        private double toggleW;

        FilterBar() {
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMinWidth(0);
            more.setAlignment(Pos.CENTER_LEFT);
            more.setVisible(false);
            more.setManaged(false);
            buttons.setAlignment(Pos.CENTER_LEFT);
            toggle.getStyleClass().add("btn-ghost");
            toggle.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            toggle.setOnAction(e -> {
                open = !open;
                layoutChildren();
            });
            root.getChildren().addAll(row, more);
            root.getStyleClass().add("filter-bar");
            row.widthProperty().addListener((o, a, b) -> layoutChildren());
            // 首次布局时按钮还没有皮肤，prefWidth 量出来是 0；等它们真正排进场景后宽度才准，
            // 这两条监听保证“按钮区宽度”一旦拿到真值就重排一次，否则条件会挤到按钮上面去。
            buttons.widthProperty().addListener((o, a, b) -> watchButtons());
            toggle.widthProperty().addListener((o, a, b) -> watchButtons());
            javafx.animation.PauseTransition warm = new javafx.animation.PauseTransition(
                    javafx.util.Duration.millis(250));
            warm.setOnFinished(e -> layoutChildren());
            warm.play();
        }

        /** 记录按钮区的真实宽度（取测量值与已布局宽度的较大者），变大就重排。 */
        private void watchButtons() {
            double bw = Math.max(buttons.prefWidth(-1), buttons.getWidth());
            double tw = Math.max(toggle.prefWidth(-1), toggle.getWidth());
            boolean grew = false;
            if (bw > buttonsW + 0.5) {
                buttonsW = bw;
                grew = true;
            }
            if (tw > toggleW + 0.5) {
                toggleW = tw;
                grew = true;
            }
            if (grew && lastFit >= 0) {
                javafx.application.Platform.runLater(this::layoutChildren);
            }
        }

        /** 加一个“标签 + 控件”单位；返回它，方便给第一个单位设 grow 吃掉剩余宽度。 */
        HBox unit(Node... nodes) {
            HBox u = new HBox(6, nodes);
            u.setAlignment(Pos.CENTER_LEFT);
            // 整块不可压缩：一行放不下的整个条件挪到「更多」，绝不显示半截
            u.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            units.add(u);
            return u;
        }

        void buttons(Node... nodes) {
            buttons.getChildren().setAll(nodes);
        }

        /** 重新分配：放得下的留一行，放不下的进「更多」。 */
        void layoutChildren() {
            if (busy) {
                return;
            }
            double avail = row.getWidth() > 1 ? row.getWidth() : root.getWidth();
            if (avail <= 1) {
                return;
            }
            busy = true;
            try {
                // 预留按钮区宽度；「更多」即使当前隐藏也按占位算，避免反复抖动
                watchButtons();
                double reserved = buttonsW + 6
                        + (toggle.isManaged() ? 0 : toggleW + 6);
                double used = 0;
                int fit = 0;
                for (HBox u : units) {
                    double w = u.prefWidth(-1);
                    double need = used + (fit == 0 ? w : w + 6);
                    if (need + reserved > avail) {
                        break;
                    }
                    used = need;
                    fit++;
                }
                // 窗口窄到连第一个条件都放不下时 fit 保持 0：整行留给按钮，条件全进「更多」，不挤半截

                boolean overflow = fit < units.size();
                if (!overflow) {
                    open = false;
                }
                if (fit != lastFit || overflow != lastOverflow) {
                    java.util.List<Node> kids = new java.util.ArrayList<>();
                    for (int i = 0; i < fit; i++) {
                        kids.add(units.get(i));
                    }
                    // 多余宽度给空白块，按钮永远贴最右；条件本身的宽度不被拉变形
                    Region spacer = new Region();
                    HBox.setHgrow(spacer, Priority.ALWAYS);
                    kids.add(spacer);
                    kids.add(buttons);
                    row.getChildren().setAll(kids);

                    java.util.List<Node> extra = new java.util.ArrayList<>();
                    for (int i = fit; i < units.size(); i++) {
                        extra.add(units.get(i));
                    }
                    more.getChildren().setAll(extra);
                    lastFit = fit;
                    lastOverflow = overflow;
                }
                toggle.setVisible(overflow);
                toggle.setManaged(overflow);
                toggle.setText(open ? "收起 ▴" : "更多 ▾");
                boolean showMore = overflow && open;
                more.setPrefWrapLength(Math.max(240, avail - 20));
                more.setVisible(showMore);
                more.setManaged(showMore);
            } finally {
                busy = false;
            }
        }
    }

    // ---------------- 搜索历史 ----------------
    // 台账里的关键词高度重复（“接口”“缺陷修复”“某项目名”），每次重新打一遍很傻。
    // 记录最近 8 个，点搜索框右边的小箭头直接选。

    private static final String KEY_SEARCH_HISTORY = "search.history";

    private java.util.List<String> searchHistoryList() {
        String raw = prefs.get(KEY_SEARCH_HISTORY, "");
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw != null) {
            for (String s : raw.split("\u0001")) {
                if (s != null && !s.isBlank()) {
                    out.add(s.trim());
                }
            }
        }
        return out;
    }

    private void rememberSearch(String kw) {
        String t = kw == null ? "" : kw.trim();
        if (t.isEmpty()) {
            return;
        }
        java.util.List<String> h = searchHistoryList();
        h.remove(t);
        h.add(0, t);
        while (h.size() > 8) {
            h.remove(h.size() - 1);
        }
        prefs.put(KEY_SEARCH_HISTORY, String.join("\u0001", h));
    }

    private Node searchHistoryButton() {
        javafx.scene.control.Button b = new javafx.scene.control.Button("▾");
        b.getStyleClass().add("btn-ghost");
        b.setStyle("-fx-padding: 0 5 0 5; -fx-font-size: 11px; -fx-background-color: transparent;"
                + " -fx-border-color: transparent; -fx-text-fill: " + Theme.ink("#6b7480") + ";");
        b.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        b.setTooltip(new javafx.scene.control.Tooltip("最近搜过的关键词"));
        b.setOnAction(e -> {
            java.util.List<String> h = searchHistoryList();
            javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
            if (h.isEmpty()) {
                javafx.scene.control.MenuItem none = new javafx.scene.control.MenuItem("还没有搜索记录");
                none.setDisable(true);
                menu.getItems().add(none);
            } else {
                for (String k : h) {
                    javafx.scene.control.MenuItem mi = new javafx.scene.control.MenuItem(k);
                    mi.setOnAction(ev -> {
                        searchField.setText(k);
                        applyQuery();
                    });
                    menu.getItems().add(mi);
                }
                menu.getItems().add(new javafx.scene.control.SeparatorMenuItem());
                javafx.scene.control.MenuItem clear = new javafx.scene.control.MenuItem("清空记录");
                clear.setOnAction(ev -> {
                    prefs.put(KEY_SEARCH_HISTORY, null);
                    summary.setText("搜索记录已清空");
                });
                menu.getItems().add(clear);
            }
            menu.show(b, javafx.geometry.Side.BOTTOM, 0, 2);
        });
        return b;
    }

    private Node buildList() {        // 第一行：字段名 + 条件；改完点“查询”（或在输入框回车）才生效
        // 字段名都存成成员：术语改完能立刻刷新，不用重启
        Label nameLabel = filterLabel(terms.task() + "名称");
        lblTask = nameLabel;
        searchField.setPrefWidth(140);
        searchField.setMinWidth(120);
        searchField.setOnAction(e -> {
            rememberSearch(searchField.getText());
            applyQuery();
        });

        Label statusLabel = filterLabel(terms.status());
        lblStatus = statusLabel;
        statusFilter.setPrefWidth(112);
        statusFilter.setMinWidth(100);
        statusFilter.setMaxWidth(180);

        Label folderLabel = filterLabel(terms.folder());
        lblFolder = folderLabel;
        folderFilter.setPrefWidth(177);
        folderFilter.setMinWidth(165);
        folderFilter.setMaxWidth(345);

        // 窗口拉宽时条件往后撑、铺满整行（不换行）；到了上限多出来的都给“任务名称”
        HBox.setHgrow(searchField, Priority.ALWAYS);
        searchField.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(statusFilter, Priority.ALWAYS);
        HBox.setHgrow(folderFilter, Priority.ALWAYS);

        Label catLabel = filterLabel(terms.category());
        lblCat = catLabel;
        categoryFilter.setPrefWidth(104);
        categoryFilter.setMinWidth(90);
        categoryFilter.setMaxWidth(210);
        HBox.setHgrow(categoryFilter, Priority.ALWAYS);
        fillCategoryFilter();

        Label reqLabel = filterLabel(terms.requester());
        lblReq = reqLabel;
        requesterField.setPrefWidth(104);
        requesterField.setMinWidth(90);
        requesterField.setMaxWidth(320);
        HBox.setHgrow(requesterField, Priority.ALWAYS);
        requesterField.setOnAction(e -> applyQuery());
        AutoComplete.attach(requesterField, svc::requesters);

        Label ownerLabel = filterLabel(terms.owner());
        lblOwner = ownerLabel;
        ownerField.setPrefWidth(96);
        ownerField.setMinWidth(84);
        ownerField.setMaxWidth(260);
        HBox.setHgrow(ownerField, Priority.ALWAYS);
        ownerField.setOnAction(e -> applyQuery());
        AutoComplete.attach(ownerField, svc::owners);

        Label branchLabel = filterLabel(terms.branch());
        lblBranch = branchLabel;
        branchFilter.setPrefWidth(108);
        branchFilter.setMinWidth(96);
        branchFilter.setMaxWidth(200);
        branchFilter.setOnAction(e -> applyQuery());
        fillBranchFilter();

        onlyOverdue.setSelected(false);
        onlyOverdue.selectedProperty().addListener((o, a, b) -> {
            if (!suppressReload) {
                applyQuery();
            }
        });
        noPlanOnly.selectedProperty().addListener((o, a, b) -> {
            if (!suppressReload) {
                reload();
            }
        });

        Label planLabel = filterLabel(terms.plan());
        lblPlan = planLabel;
        dateFrom.setPromptText("yyyy-MM-dd");
        dateFrom.setPrefWidth(104);
        dateFrom.setMinWidth(92);
        dateFrom.setOnAction(e -> applyQuery());
        dateFrom.textProperty().addListener((o, a, b) -> markInvalid(dateFrom));

        dateTo.setPromptText("yyyy-MM-dd");
        dateTo.setPrefWidth(104);
        dateTo.setMinWidth(92);
        dateTo.setOnAction(e -> applyQuery());
        dateTo.textProperty().addListener((o, a, b) -> markInvalid(dateTo));

        Label tilde = filterLabel("至");

        // “含已完成”是显示开关，勾了立刻生效
        showDone.selectedProperty().addListener((o, a, b) -> {
            if (!suppressReload) {
                reload();
            }
        });

        Button clear = new Button("清除");
        clear.getStyleClass().add("btn-ghost");
        clear.setOnAction(e -> clearTaskFilters());

        // 一键切到“我负责的 / 我发布的”，前提是设置→行为里填了名字
        Button mine = quickScope("我的", true);
        Button minePub = quickScope("我发布的", false);

        Button query = new Button("查询");
        query.getStyleClass().add("btn-primary");
        query.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        query.setOnAction(e -> {
            rememberSearch(searchField.getText());
            applyQuery();
        });

        Button add = new Button("+ 新增");
        add.getStyleClass().add("btn-ghost");
        add.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        add.setOnAction(e -> newTaskAction());

        // 模板入口做成「+ 新增」旁边的按钮：只写一个小箭头，没人知道那是模板，
        // 直接写「模板 ▾」，一眼看得出点开是什么
        Button tpl = new Button("模板 ▾");
        tpl.getStyleClass().add("btn-ghost");
        tpl.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        tpl.setTooltip(new javafx.scene.control.Tooltip(
                "从模板一键建任务（字段 + 预置清单）；也可以把选中的任务存成模板"));
        tpl.setOnAction(e -> templateMenu(tpl));

        // 速记：一行字录一条任务（!P1 @张三 明天 +回归组 #需求），Ctrl+Shift+A 直达
        Button quick = new Button("速记");
        quick.getStyleClass().add("btn-ghost");
        quick.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        quick.setTooltip(new javafx.scene.control.Tooltip(
                "用一句话录一条任务：整理本月报销单 !P1 @张三 明天 +行政组 #财务（Ctrl+Shift+A）"));
        quick.setOnAction(e -> quickAddAction());

        Button export = new Button("导出");
        export.getStyleClass().add("btn-ghost");
        export.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        export.setOnAction(e -> exportTasks());

        // 视图：把「我的 + 逾期 + 某任务组」这种组合存下来，下次一点就回到这个筛选
        Button savedView = new Button("视图 ▾");
        savedView.getStyleClass().add("btn-ghost");
        savedView.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        savedView.setTooltip(new javafx.scene.control.Tooltip("保存 / 切换常用筛选组合"));
        savedView.setOnAction(e -> savedViewMenu(savedView));

        // 列表 / 看板：同一份数据两种看法，选了记住（下次进来还是这个视图）
        boardMode = prefs.getBool(SettingsPage.KEY_BOARD, false);
        viewBtn = new Button(boardMode ? "列表" : "看板");
        viewBtn.getStyleClass().add("btn-ghost");
        viewBtn.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        viewBtn.setTooltip(new javafx.scene.control.Tooltip(boardMode
                ? "切回表格列表（Ctrl+B）" : "切到看板：卡片拖到别的列就改状态（Ctrl+B）"));
        viewBtn.setOnAction(e -> toggleBoardMode());

        // 今日：早上开工先看「今天该干啥」。原来挂在顶栏菜单里，
        // 但它打开的是弹窗不是页面，挪到工具栏当按钮更不会误导（Ctrl+1 同样可开）
        Button todayBtn = new Button("今日");
        todayBtn.getStyleClass().add("btn-ghost");
        todayBtn.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        todayBtn.setTooltip(new javafx.scene.control.Tooltip(
                "今天该干的活：逾期 / 今天到期 / 本周到期（Ctrl+1）"));
        todayBtn.setOnAction(e -> Dialogs.todayFocus(svc, this::openDetail));

        // 批量：一条下拉把“批量新增”和各种批量修改收进来，按钮区不至于挤满
        Button batch = new Button("批量");
        batch.getStyleClass().add("btn-ghost");
        batch.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);

        javafx.scene.control.ContextMenu batchMenu = new javafx.scene.control.ContextMenu();
        MenuItem miImport = new MenuItem("从 Excel 导入任务…");
        miImport.setOnAction(e -> {
            int n = Dialogs.importTasks(svc);
            if (n > 0) {
                folderPageIndex = Integer.MAX_VALUE;
                reloadFolders();
                reload();
                summary.setText("已导入 " + n + " 条任务");
            }
        });
        MenuItem miAdd = new MenuItem("批量新增任务…");
        miAdd.setOnAction(e -> {
            int n = Dialogs.batchNewTasks(svc, currentFolder());
            if (n > 0) {
                reloadFolders();
                reload();
            }
        });
        MenuItem miStatus = new MenuItem("批量标记状态…");
        miStatus.setOnAction(e -> batchMarkStatus());
        MenuItem miOwner = new MenuItem("批量改负责人…");
        miOwner.setOnAction(e -> batchOwner());
        MenuItem miCat = new MenuItem("批量改类别…");
        miCat.setOnAction(e -> batchCategory());
        MenuItem miPriority = new MenuItem("批量改优先级…");
        miPriority.setOnAction(e -> batchPriority());
        MenuItem miFolder = new MenuItem("批量移到任务组…");
        miFolder.setOnAction(e -> batchMoveFolder());
        MenuItem miPostpone = new MenuItem("批量顺延计划完成日…");
        miPostpone.setOnAction(e -> batchPostpone());
        MenuItem miSetPlan = new MenuItem("批量设置计划完成日…");
        miSetPlan.setOnAction(e -> batchSetPlanEnd());
        MenuItem miSetStart = new MenuItem("批量设置计划开始日…");
        miSetStart.setOnAction(e -> batchSetPlanStart());
        MenuItem miDel = new MenuItem("批量删除…");
        miDel.setOnAction(e -> batchDelete());
        batchMenu.getItems().addAll(miImport, miAdd, new SeparatorMenuItem(),
                miStatus, miOwner, miCat, miPriority, miFolder, miPostpone, miSetPlan, miSetStart,
                new SeparatorMenuItem(), miDel);
        // 打开下拉时按当前选中数量提示，避免用户点了才发现没选中
        batchMenu.setOnShowing(e -> {
            int n = selectedTaskIds().size();
            String suffix = n > 0 ? "（已选 " + n + " 条）" : "";
            miStatus.setText("批量标记状态…" + suffix);
            miOwner.setText("批量改负责人…" + suffix);
            miCat.setText("批量改类别…" + suffix);
            miPriority.setText("批量改优先级…" + suffix);
            miFolder.setText("批量移到任务组…" + suffix);
            miPostpone.setText("批量顺延计划完成日…" + suffix);
            miSetPlan.setText("批量设置计划完成日…" + suffix);
            miSetStart.setText("批量设置计划开始日…" + suffix);
            miDel.setText("批量删除…" + suffix);
        });
        batch.setOnAction(e -> batchMenu.show(batch, javafx.geometry.Side.BOTTOM, 0, 4));

        // 条件按“常用度”排，一行放得下就都在一行，放不下的自动进「更多」
        FilterBar fb = new FilterBar();
        fb.unit(nameLabel, searchField, searchHistoryButton());
        // 「我的 / 我发布的」放在最前面：高频视图，不能被挤进「更多」
        fb.unit(mine);
        fb.unit(minePub);
        fb.unit(statusLabel, statusFilter);
        fb.unit(folderLabel, folderFilter);
        fb.unit(catLabel, categoryFilter);
        fb.unit(reqLabel, requesterField);
        fb.unit(ownerLabel, ownerField);
        fb.unit(branchLabel, branchFilter);
        fb.unit(planLabel, dateFrom, tilde, dateTo);
        fb.unit(onlyOverdue);
        fb.unit(noPlanOnly);
        fb.unit(showDone);
        fb.unit(savedView);
        fb.unit(clear);
        fb.buttons(query, fb.toggle, add, tpl, quick, batch, todayBtn, viewBtn, export);
        if (Boolean.getBoolean("taskflow.preview.more")) {
            fb.open = true;
        }
        javafx.application.Platform.runLater(fb::layoutChildren);

        VBox filters = fb.root;
        summary.getStyleClass().add("muted");

        buildTable();
        table.setMinWidth(0);
        // 关键：max 宽度必须是「无限」。
        // Region 的 maxWidth 默认等于它自己的 prefWidth，而表格容器的 prefWidth 又是由表格算出来的
        // —— 「容器宽 = 表格宽、表格宽 = 容器宽」这么互相咬住，宽度就被钉死在某一帧的值上：
        // 窗口拉宽不跟（右边空一条），窗口缩窄不缩（内容顶出窗口、整块往左错位）。
        table.setMaxWidth(Double.MAX_VALUE);

        // 表格放在一个白底容器里：容器吃掉剩余高度（看起来整块都是列表区），
        // 表格本身只取「表头 + 整行 × n」，多出来的高度是容器留白，绝不会露出半行
        javafx.scene.layout.Pane tw = new javafx.scene.layout.Pane(table);
        tw.getStyleClass().add("table-card");
        tableHost = tw;
        tw.setMinWidth(0);
        tw.setMaxWidth(Double.MAX_VALUE);
        tw.setMaxHeight(Double.MAX_VALUE);
        VBox.setVgrow(tw, Priority.ALWAYS);
        javafx.scene.shape.Rectangle clipR = new javafx.scene.shape.Rectangle();
        clipR.widthProperty().bind(tw.widthProperty());
        clipR.heightProperty().bind(tw.heightProperty());
        tw.setClip(clipR);

        // 空库引导不另做浮层：直接用表格自带的 placeholder（buildTable 里那张卡），
        // 免得和 TableView 自己的“没有数据”提示叠在一起
        Runnable sizeTable = () -> {
            double avail = tw.getHeight();
            int pageSize = taskPageSize.getValue() == null ? 10 : taskPageSize.getValue();
            int rows = (int) Math.floor((avail - headH) / rowH);
            rows = Math.max(3, Math.min(rows, pageSize));
            double h = headH + rowH * rows;
            if (h > avail) {
                h = avail;
            }
            table.resizeRelocate(0, 0, tw.getWidth(), h);
            // 显式把首选宽度钉到容器宽度：否则 Pane 下一轮布局会拿「列宽之和」当表格宽度，
            // 表格缩回去、右侧留白，而且越缩越窄。
            table.setPrefWidth(tw.getWidth());
            table.setMinHeight(h);
            table.setPrefHeight(h);
            table.setMaxHeight(h);
            fitColumns();
        };
        tw.widthProperty().addListener((o, a, b) -> sizeTable.run());
        tw.heightProperty().addListener((o, a, b) -> sizeTable.run());

        HBox pager = taskPager();
        pagerNode = pager;
        javafx.scene.layout.Region foot = (javafx.scene.layout.Region) footBar();

        // 看板：和表格叠在同一块区域里，切视图只切显隐，筛选条件实测都还在
        boardView = new BoardView(svc, terms, this::openDetail, () -> {
            reloadFolders();
            reload();
        }, this::showAllOfStatus);
        boardView.setCap(prefs.getInt(SettingsPage.KEY_BOARD_CAP, SettingsPage.BOARD_CAP_DEFAULT));
        // 自动化验证：-Dtaskflow.preview.boardCap=<n> 临时覆盖每列条数
        String capProp = System.getProperty("taskflow.preview.boardCap");
        if (capProp != null && !capProp.isBlank()) {
            try {
                boardView.setCap(Integer.parseInt(capProp.trim()));
                System.out.println("[Board] cap=" + boardView.cap());
            } catch (NumberFormatException ignored) {
                // 参数写错就用设置里的值
            }
        }
        listArea = new javafx.scene.layout.StackPane(tw, boardView.node());
        listArea.setMinWidth(0);
        VBox.setVgrow(listArea, Priority.ALWAYS);
        if (Boolean.getBoolean("taskflow.preview.board")) {
            boardMode = true;
            viewBtn.setText("列表");
            // 看板滚到底再截图：验证「本列共 N 条，只画了前 24 条」确实排在卡片后面。
            // 补卡期间列高度还在长，滚一次会被顶上去，所以接连滚几下，最后一下在截图前。
            if (Boolean.getBoolean("taskflow.preview.boardBottom")) {
                javafx.animation.Timeline tl = new javafx.animation.Timeline(
                        new javafx.animation.KeyFrame(javafx.util.Duration.millis(2200),
                                e -> boardView.scrollToBottom()),
                        new javafx.animation.KeyFrame(javafx.util.Duration.millis(2600),
                                e -> boardView.scrollToBottom()),
                        new javafx.animation.KeyFrame(javafx.util.Duration.millis(3200),
                                e -> boardView.scrollToBottom()),
                        new javafx.animation.KeyFrame(javafx.util.Duration.millis(3500),
                                e -> boardView.scrollToBottom()),
                        new javafx.animation.KeyFrame(javafx.util.Duration.millis(3800),
                                e -> boardView.scrollToBottom()));
                tl.play();
            }
            // 自动化：模拟点某一列末尾的「看全部 N 条」，验证会切到列表并按该状态筛
            String showAll = System.getProperty("taskflow.preview.boardShowAll");
            if (showAll != null && !showAll.isBlank()) {
                javafx.animation.PauseTransition pt = new javafx.animation.PauseTransition(
                        javafx.util.Duration.millis(1600));
                pt.setOnFinished(e -> showAllOfStatus(showAll.trim()));
                pt.play();
            }
        }

        VBox shell = new VBox(0, filters, listArea, undoBar, pager, foot);
        taskTableFit = sizeTable;
        filters.heightProperty().addListener((o, a, b) -> taskTableFit.run());
        javafx.application.Platform.runLater(() -> {
            taskTableFit.run();
            applyBoardVisibility();
        });
        // 自动化：-Dtaskflow.preview.palette=<png 前缀> 选中一条任务并打开流转面板，
        // 面板里再自动截一张、按数字走完一次流转。配 -Dtaskflow.preview.paletteTask=<任务id>、
        // -Dtaskflow.preview.palettePick=<第几个动作，默认 1>。
        String palBase = System.getProperty("taskflow.preview.palette");
        if (palBase != null && !palBase.isBlank()) {
            // 注意：不能用 PauseTransition 直接调 showAndWait —— 动画回调里 JavaFX 会抛
            // 「showAndWait is not allowed during animation or layout processing」。
            // 走独立定时器线程再 runLater，就跳出了动画的处理栈。
            later(2000, () -> autoStatusPalette(palBase));
        }
        // 自动化：-Dtaskflow.preview.bulkRemark=<png 前缀> 选两条任务走批量标记，验证备注落库
        String bulkBase = System.getProperty("taskflow.preview.bulkRemark");
        if (bulkBase != null && !bulkBase.isBlank()) {
            later(2000, () -> autoBulkRemark(bulkBase));
        }
        return shell;
    }

    // ---------------- 模板 ----------------

    /** 模板下拉：从模板新建 / 删除模板 / 把选中任务存为模板。 */
    private void templateMenu(javafx.scene.control.Button anchor) {
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        java.util.List<Model.Template> tpls = svc.templates();
        if (tpls.isEmpty()) {
            MenuItem empty = new MenuItem("还没有模板：选中一条任务 → 存为模板");
            empty.setDisable(true);
            menu.getItems().add(empty);
        }
        for (Model.Template t : tpls) {
            String off = t.offsetDays() == 0 ? ""
                    : "（计划完成 " + (t.offsetDays() > 0 ? "+" : "") + t.offsetDays() + " 天）";
            MenuItem mi = new MenuItem("从模板新建：" + t.name() + off);
            mi.setOnAction(e -> newFromTemplate(t));
            menu.getItems().add(mi);
        }
        if (!tpls.isEmpty()) {
            javafx.scene.control.Menu del = new javafx.scene.control.Menu("删除模板");
            for (Model.Template t : tpls) {
                MenuItem mi = new MenuItem(t.name());
                mi.setOnAction(e -> {
                    if (Dialogs.confirm("删除模板「" + t.name() + "」？\n已按它建出来的任务不受影响。")) {
                        svc.deleteTemplate(t.id());
                        summary.setText("模板「" + t.name() + "」已删除");
                    }
                });
                del.getItems().add(mi);
            }
            menu.getItems().add(del);
        }
        menu.getItems().add(new SeparatorMenuItem());
        MenuItem save = new MenuItem("把选中的任务存为模板…");
        save.setDisable(selectedTaskIds().size() != 1);
        save.setOnAction(e -> saveSelectedAsTemplate());
        menu.getItems().add(save);
        menu.show(anchor, javafx.geometry.Side.BOTTOM, 0, 4);
    }

    /** 用模板建任务：落到当前任务组（没选任务组就不挂组），清单一起带过来。 */
    private void newFromTemplate(Model.Template tpl) {
        Model.Folder folder = currentFolder();
        try {
            long id = svc.createFromTemplate(tpl.id(), folder == null ? null : folder.id(),
                    svc.selfName());
            taskPageIndex = Integer.MAX_VALUE;
            reloadFolders();
            reload();
            summary.setText("已按模板「" + tpl.name() + "」建了 1 条任务");
            openDetail(svc.task(id));
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    /** 把选中任务的字段和清单存成模板；计划完成偏移天数按“今天 → 原计划日”换算。 */
    private void saveSelectedAsTemplate() {
        java.util.List<Long> ids = selectedTaskIds();
        if (ids.size() != 1) {
            Dialogs.info("先选中一条任务，再把它存成模板。");
            return;
        }
        Model.Task t = svc.task(ids.get(0));
        if (t == null) {
            return;
        }
        String name = Dialogs.askText("存为模板", null, "模板名称（下次在「模板」里一键新建）", t.title());
        if (name == null || name.isBlank()) {
            return;
        }
        StringBuilder checks = new StringBuilder();
        for (Model.Check c : svc.checks(t.id())) {
            checks.append(c.title()).append('\n');
        }
        int offset = 0;
        if (t.planEnd() != null && t.planEnd().length() >= 10) {
            try {
                offset = (int) java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(),
                        java.time.LocalDate.parse(t.planEnd().substring(0, 10)));
            } catch (Exception ignored) {
                offset = 0;
            }
        }
        try {
            svc.saveTemplate(new Model.Template(0, name.trim(), t.title(), t.description() == null ? "" : t.description(),
                    t.priority(), t.category(), t.owner(), t.requester(), offset, checks.toString(), 0));
            summary.setText("已存为模板「" + name.trim() + "」");
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    // ---------------- 保存的筛选视图 ----------------

    /** 当前筛选组合，按 key=value 存；只存真正有值的项。 */
    private java.util.Map<String, String> currentFilterSpec() {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("keyword", searchField.getText() == null ? "" : searchField.getText().trim());
        m.put("status", ALL.equals(currentStatus) ? "" : currentStatus);
        m.put("folder", currentFolderId <= 0 ? "" : String.valueOf(currentFolderId));
        m.put("category", currentCategoryCode());
        m.put("branch", currentBranchCode());
        m.put("requester", requesterField.getText() == null ? "" : requesterField.getText().trim());
        m.put("owner", ownerField.getText() == null ? "" : ownerField.getText().trim());
        m.put("from", dateFrom.getText() == null ? "" : dateFrom.getText().trim());
        m.put("to", dateTo.getText() == null ? "" : dateTo.getText().trim());
        m.put("overdue", onlyOverdue.isSelected() ? "1" : "");
        m.put("noplan", noPlanOnly.isSelected() ? "1" : "");
        m.put("done", showDone.isSelected() ? "1" : "");
        m.put("sort", sortOrder);
        m.put("asc", sortAsc ? "1" : "");
        return m;
    }

    private void savedViewMenu(javafx.scene.control.Button anchor) {
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        java.util.List<Model.FilterView> views = svc.filterViews();
        if (views.isEmpty()) {
            MenuItem empty = new MenuItem("还没有保存的视图：先设好筛选，再点这里保存");
            empty.setDisable(true);
            menu.getItems().add(empty);
        }
        for (Model.FilterView v : views) {
            MenuItem mi = new MenuItem("切到：" + v.name());
            mi.setOnAction(e -> applyFilterSpec(TaskService.decodeSpec(v.spec())));
            menu.getItems().add(mi);
        }
        if (!views.isEmpty()) {
            javafx.scene.control.Menu del = new javafx.scene.control.Menu("删除视图");
            for (Model.FilterView v : views) {
                MenuItem mi = new MenuItem(v.name());
                mi.setOnAction(e -> {
                    if (Dialogs.confirm("删除视图「" + v.name() + "」？（只删这个筛选组合，不删任务）")) {
                        svc.deleteFilterView(v.id());
                        summary.setText("视图「" + v.name() + "」已删除");
                    }
                });
                del.getItems().add(mi);
            }
            menu.getItems().add(del);
        }
        menu.getItems().add(new SeparatorMenuItem());
        MenuItem save = new MenuItem("把当前筛选存为视图…");
        save.setOnAction(e -> {
            String name = Dialogs.askText("保存视图", null,
                    "视图名称（例如：我的逾期 / 回归组待测）", "");
            if (name == null || name.isBlank()) {
                return;
            }
            try {
                svc.saveFilterView(name, currentFilterSpec());
                summary.setText("筛选已存为视图「" + name.trim() + "」");
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        menu.getItems().add(save);
        menu.show(anchor, javafx.geometry.Side.BOTTOM, 0, 4);
    }

    /** 应用保存的筛选：所有控件都回填后再查一次，避免逐个触发查询。 */
    private void applyFilterSpec(java.util.Map<String, String> spec) {
        suppressReload = true;
        try {
            searchField.setText(spec.getOrDefault("keyword", ""));
            requesterField.setText(spec.getOrDefault("requester", ""));
            ownerField.setText(spec.getOrDefault("owner", ""));
            dateFrom.setText(spec.getOrDefault("from", ""));
            dateTo.setText(spec.getOrDefault("to", ""));
            onlyOverdue.setSelected("1".equals(spec.getOrDefault("overdue", "")));
            noPlanOnly.setSelected("1".equals(spec.getOrDefault("noplan", "")));
            showDone.setSelected("1".equals(spec.getOrDefault("done", "")));

            String status = spec.getOrDefault("status", "");
            int si = 0;
            for (int i = 0; i < statusCodes.size(); i++) {
                if (statusCodes.get(i).equals(status)) {
                    si = i;
                }
            }
            statusFilter.getSelectionModel().select(si);

            String folder = spec.getOrDefault("folder", "");
            long fid = 0;
            try {
                fid = folder.isEmpty() ? 0 : Long.parseLong(folder);
            } catch (NumberFormatException ignored) {
                fid = 0;
            }
            int fi = 0;
            for (int i = 0; i < folderIdsInFilter.size(); i++) {
                if (folderIdsInFilter.get(i) == fid) {
                    fi = i;
                }
            }
            folderFilter.getSelectionModel().select(fi);

            selectByCode(categoryFilter, TaskService.DICT_CATEGORY, spec.getOrDefault("category", ""));
            String branch = spec.getOrDefault("branch", "");
            branchFilter.setValue(branch.isEmpty() ? "全部" : branch);

            String sort = spec.getOrDefault("sort", "");
            if (!sort.isEmpty()) {
                sortOrder = sort;
                sortAsc = "1".equals(spec.getOrDefault("asc", ""));
                applySortArrows();
            }
        } finally {
            suppressReload = false;
        }
        applyQuery();
    }

    /** 按字典编码在下拉里选中对应项（下拉显示的是名称）。 */
    private void selectByCode(ComboBox<String> box, String kind, String code) {
        if (code == null || code.isEmpty()) {
            box.getSelectionModel().selectFirst();
            return;
        }
        String name = svc.dictName(kind, code, "");
        if (name == null || name.isEmpty()) {
            box.getSelectionModel().selectFirst();
            return;
        }
        box.setValue(name);
    }

    /** 切「列表 / 看板」：看板不分页，一次铺开当前筛选的全部任务。 */
    private void toggleBoardMode() {
        boardMode = !boardMode;
        prefs.putBool(SettingsPage.KEY_BOARD, boardMode);
        if (viewBtn != null) {
            viewBtn.setText(boardMode ? "列表" : "看板");
            viewBtn.setTooltip(new javafx.scene.control.Tooltip(boardMode
                    ? "切回表格列表（Ctrl+B）" : "切到看板：卡片拖到别的列就改状态（Ctrl+B）"));
        }
        applyBoardVisibility();
    }

    /** 按当前模式摆显隐：看板隐藏表格、分页与“空库”引导。 */
    private void applyBoardVisibility() {
        if (viewBtn == null || listArea == null) {
            return;
        }
        Node tableCard = listArea.getChildren().get(0);
        setShown(tableCard, !boardMode);
        setShown(boardView.node(), boardMode);
        if (pagerNode != null) {
            setShown(pagerNode, !boardMode);
        }
        if (boardMode) {
            boardView.setBadges(checkProgress, attachNames);
            boardView.render(taskAll);
        } else if (taskTableFit != null) {
            taskTableFit.run();
        }
    }

    /** 任务表格的高度调整（按整行），由 buildList 注入。 */
    private Runnable taskTableFit;

    /** 建一张“还没有任务”的引导卡：新建任务 / 新建任务组 / 从 Excel 导入。 */
    private javafx.scene.layout.VBox emptyStateNode() {
        Label title = new Label("这里还空着");
        title.getStyleClass().add("empty-title");
        Label desc = new Label("先建一个" + terms.folder() + "把活分组，或者直接建一条"
                + terms.task() + "；手上已有 Excel 的可以一次导进来。");
        desc.getStyleClass().add("muted");
        desc.setWrapText(true);
        desc.setMaxWidth(420);

        javafx.scene.control.Button addTask = new javafx.scene.control.Button("+ 新建" + terms.task());
        addTask.getStyleClass().add("btn-primary");
        addTask.setOnAction(e -> newTaskAction());
        javafx.scene.control.Button addFolder = new javafx.scene.control.Button("+ 新建" + terms.folder());
        addFolder.getStyleClass().add("btn-ghost");
        addFolder.setOnAction(e -> newFolderAction());
        javafx.scene.control.Button imp = new javafx.scene.control.Button("从 Excel 导入");
        imp.getStyleClass().add("btn-ghost");
        imp.setOnAction(e -> {
            int n = Dialogs.importTasks(svc);
            if (n > 0) {
                reloadFolders();
                reload();
                summary.setText("已导入 " + n + " 条" + terms.task());
            }
        });
        HBox btns = new HBox(8, addTask, addFolder, imp);
        btns.setAlignment(Pos.CENTER_LEFT);

        // 右上角关闭：这张卡占着整个列表区，不想看的时候要能直接关掉，
        // 关掉后只留一行小字提示，本次运行内不再自动变回大卡片
        Button closeBtn = new Button("×");
        closeBtn.setFocusTraversable(false);
        closeBtn.setMinWidth(Region.USE_PREF_SIZE);
        closeBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: " + Theme.ink("#9aa3af")
                + "; -fx-font-size: 14px; -fx-cursor: hand; -fx-padding: 0 2 0 2;");
        closeBtn.setTooltip(new javafx.scene.control.Tooltip("关掉这张引导卡（以后启动也不再弹，可在 设置 ▸ 启动/提醒 里打开）"));
        closeBtn.setOnAction(e -> {
            emptyGuideClosed = true;
            // 记住这个选择：否则每次启动列表空着又弹一遍，等于没关掉
            if (prefs != null) {
                prefs.putBool(SettingsPage.KEY_EMPTY_GUIDE, true);
            }
            applyEmptyListPlaceholder();
        });
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox head = new HBox(8, title, sp, closeBtn);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setMaxWidth(Double.MAX_VALUE);

        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(8, head, desc, btns);
        box.setAlignment(Pos.TOP_LEFT);
        box.getStyleClass().add("empty-state");
        // 固定一个不大的宽度：标题和 × 各占一头，又不至于把列表区撑满
        box.setPrefWidth(460);
        box.setMaxWidth(Region.USE_PREF_SIZE);
        box.setMaxHeight(Region.USE_PREF_SIZE);
        emptyGuideCard = box;
        return box;
    }

    /** 空列表的引导卡与一行小字提示；只在库里一条任务都没有时才给大卡片。 */
    private javafx.scene.layout.VBox emptyGuideCard;
    private Label emptyTipLabel;
    private Node emptyPlaceholderNode;
    /** 用户点过引导卡的 ×（或设置里关掉）：本次运行内不再自动弹回大卡片。 */
    private boolean emptyGuideClosed;

    /**
     * 列表空着的时候到底显示什么：
     * <ul>
     *   <li>库里本来有任务、只是当前筛选没筛出来 → 只给一句提示，不再弹“这里还空着”的大卡片。
     *       否则用户明明有数据，却看到「先建一个任务组」的引导，像在说他的东西没了。</li>
     *   <li>库里一条任务都没有 → 给带三个入口的引导卡（右上角可关，关了记住不再弹）。</li>
     * </ul>
     */
    private void applyEmptyListPlaceholder() {
        if (table == null) {
            return;
        }
        boolean anyTask;
        try {
            anyTask = !svc.tasks("").isEmpty();
        } catch (RuntimeException ex) {
            // 查不出来就按“有数据”处理：宁可少弹引导卡，也别误报“库是空的”吓人
            anyTask = true;
        }
        boolean guideOff = emptyGuideClosed
                || (prefs != null && prefs.getBool(SettingsPage.KEY_EMPTY_GUIDE, false));
        Node next;
        if (anyTask || guideOff) {
            if (emptyTipLabel == null) {
                emptyTipLabel = new Label();
                emptyTipLabel.getStyleClass().add("muted");
                emptyTipLabel.setWrapText(true);
                emptyTipLabel.setMaxWidth(460);
                emptyTipLabel.setMinHeight(Region.USE_PREF_SIZE);
            }
            emptyTipLabel.setText(anyTask
                    ? "没有符合当前筛选条件的" + terms.task() + "。清空筛选，或者换个条件再看看。"
                    : "还没有" + terms.task() + "。用上方的「新增」或「速记」建一条，也可以从 Excel 导入。");
            next = emptyTipLabel;
        } else {
            next = emptyGuideCard != null ? emptyGuideCard : emptyStateNode();
        }
        if (emptyPlaceholderNode != next) {
            emptyPlaceholderNode = next;
            table.setPlaceholder(next);
        }
    }

    /** 列表当前实际生效的筛选（统计弹窗沿用，保证和列表是同一套口径）。 */
    private TaskDao.Filter lastReloadFilter;

    // ---------------- 批量操作 ----------------

    /** 当前在列表里选中的任务 id（表格多选）。 */
    private List<Long> selectedTaskIds() {
        List<Long> out = new java.util.ArrayList<>();
        for (Model.Task t : table.getSelectionModel().getSelectedItems()) {
            if (t != null) {
                out.add(t.id());
            }
        }
        return out;
    }

    private boolean requireSelection(List<Long> ids) {
        if (ids.isEmpty()) {
            Dialogs.info("先在列表里选中要处理的任务（Ctrl+点击可多选，Shift+点击选一段）");
            return false;
        }
        return true;
    }

    private void batchMarkStatus() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        Dialogs.StatusPick pick = Dialogs.chooseStatus(svc, "批量标记状态", ids.size());
        if (pick == null) {
            return;
        }
        try {
            int n = svc.bulkMarkStatus(ids, pick.code(), pick.remark());
            reloadFolders();
            reload();
            summary.setText("已把 " + n + " 条任务标记为「" + svc.statusName(pick.code()) + "」");
        } catch (com.taskflow.core.DomainException e) {
            Dialogs.error(e.getMessage());
        }
    }

    /**
     * 键盘流转面板（Ctrl+Shift+S）：只列「当前状态真正能走的动作」，按数字直接走。
     * 表格式列表里右键找「标记」太费劲，状态多的时候尤其慢。
     */
    private void statusPalette() {
        final String autoBase = System.getProperty("taskflow.preview.palette");
        List<Model.Task> picked = new java.util.ArrayList<>(
                table.getSelectionModel().getSelectedItems());
        if (picked.isEmpty()) {
            summary.setText("先在列表里选一条任务，再按 Ctrl+Shift+S");
            if (autoBase != null) {
                System.out.println("[Palette] abort: 没选中任务");
            }
            return;
        }
        if (picked.size() > 1) {
            summary.setText("流转面板一次只推一条：请只选一条任务");
            if (autoBase != null) {
                System.out.println("[Palette] abort: 选中 " + picked.size() + " 条");
            }
            return;
        }
        Model.Task t = picked.get(0);
        List<Model.Transition> actions = svc.stateMachine().actionsOf(t.status());
        if (actions.isEmpty()) {
            summary.setText("「" + svc.statusName(t.status()) + "」当前没有可选的操作（可在设置 ▸ 流程规则里加）");
            if (autoBase != null) {
                System.out.println("[Palette] abort: 无可用动作 status=" + t.status());
            }
            return;
        }

        javafx.scene.control.Dialog<Integer> d = Dialogs.attach(new javafx.scene.control.Dialog<>());
        d.setTitle("流转任务");
        d.setHeaderText("「" + t.title() + "」现在是「" + svc.statusName(t.status()) + "」");
        d.getDialogPane().getButtonTypes().add(javafx.scene.control.ButtonType.CANCEL);
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(6);
        java.util.List<javafx.scene.control.Button> btns = new java.util.ArrayList<>();
        int i = 1;
        for (Model.Transition tr : actions) {
            // 规则里的动作名本身常常就是「XX→YY」（比如「验收通过→完成」），
            // 再无条件拼「→ 目标状态」会变成「验收通过→完成   → 已完成」，读着像两件事。
            // 名字里已经带箭头的就不再补目标，没带的才补。
            String text = (i <= 9 ? ("[" + i + "] ") : "")
                    + tr.label()
                    + (tr.label().indexOf('→') >= 0 ? "" : "   → " + svc.statusName(tr.to()))
                    + (tr.needRemark() ? "（要填原因）" : "");
            javafx.scene.control.Button b = new javafx.scene.control.Button(text);
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            final int idx = i;
            b.setOnAction(e -> {
                d.setResult(idx);
                d.close();
            });
            btns.add(b);
            box.getChildren().add(b);
            i++;
        }
        javafx.scene.control.Label tip = new javafx.scene.control.Label("按数字键直接选，ESC 取消");
        tip.getStyleClass().add("muted");
        box.getChildren().add(tip);
        d.getDialogPane().setContent(box);
        d.getDialogPane().setPrefWidth(420);
        // 数字键要等对话框的 Scene 建出来才挂得上
        d.setOnShown(e -> {
            javafx.collections.ObservableMap<javafx.scene.input.KeyCombination,
                    Runnable> acc = d.getDialogPane().getScene().getAccelerators();
            for (int k = 0; k < btns.size() && k < 9; k++) {
                javafx.scene.input.KeyCode code = switch (k) {
                    case 0 -> javafx.scene.input.KeyCode.DIGIT1;
                    case 1 -> javafx.scene.input.KeyCode.DIGIT2;
                    case 2 -> javafx.scene.input.KeyCode.DIGIT3;
                    case 3 -> javafx.scene.input.KeyCode.DIGIT4;
                    case 4 -> javafx.scene.input.KeyCode.DIGIT5;
                    case 5 -> javafx.scene.input.KeyCode.DIGIT6;
                    case 6 -> javafx.scene.input.KeyCode.DIGIT7;
                    case 7 -> javafx.scene.input.KeyCode.DIGIT8;
                    default -> javafx.scene.input.KeyCode.DIGIT9;
                };
                javafx.scene.control.Button b = btns.get(k);
                acc.put(new javafx.scene.input.KeyCodeCombination(code), b::fire);
            }
            // 焦点故意不落在任何动作按钮上：这个面板是给手快的人用的，
            // 打开只想看看有哪些动作时，顺手一个回车不能等于「执行第 1 个动作」
            // （第 1 个动作常常就是「验收通过→完成」，误触代价太大）。
            // 动作按钮干脆不参与 Tab 遍历，焦点自然落到「取消」；要执行必须显式按数字键或点按钮。
            for (javafx.scene.control.Button pb : btns) {
                pb.setFocusTraversable(false);
            }
            // 自动化：先给面板留证据，再真走一次「按数字键」该触发的那个动作
            if (autoBase != null && !autoBase.isBlank()) {
                later(900, () -> {
                    Screenshot.saveScene(d.getDialogPane().getScene(), autoBase + "-panel.png");
                    StringBuilder keys = new StringBuilder();
                    for (javafx.scene.input.KeyCombination kc : acc.keySet()) {
                        keys.append(kc.getDisplayText()).append(' ');
                    }
                    javafx.scene.Node fo = d.getDialogPane().getScene().getFocusOwner();
                    System.out.println("[Palette] buttons=" + btns.size()
                            + " accelerators=[" + keys.toString().trim() + "]"
                            + " focus=" + (fo == null ? "none"
                            : (fo instanceof javafx.scene.control.Button lb
                            ? "Button:" + lb.getText() : fo.getClass().getSimpleName())));
                    int pick = 1;
                    String ps = System.getProperty("taskflow.preview.palettePick");
                    if (ps != null && !ps.isBlank()) {
                        try {
                            pick = Integer.parseInt(ps.trim());
                        } catch (NumberFormatException ignored) {
                            pick = 1;
                        }
                    }
                    pick = Math.max(1, Math.min(btns.size(), pick));
                    System.out.println("[Palette] fire#" + pick + " " + btns.get(pick - 1).getText());
                    btns.get(pick - 1).fire();
                });
            }
        });

        java.util.Optional<Integer> r = d.showAndWait();
        if (r.isEmpty() || r.get() < 1 || r.get() > actions.size()) {
            return;
        }
        Model.Transition tr = actions.get(r.get() - 1);
        // 需要原因时由 Dialogs.runTransition 弹框补填并重试，这里不再自己判断一次
        boolean ok = Dialogs.runTransition(svc, t.id(), tr.action(), tr.label());
        if (ok) {
            reloadFolders();
            reload();
            summary.setText("「" + t.title() + "」：" + svc.statusName(t.status())
                    + " → " + svc.statusName(tr.to()));
        } else {
            summary.setText("这次流转没有执行（原因没填，或这一步当前不允许）");
        }
        if (autoBase != null && !autoBase.isBlank()) {
            later(900, () -> {
                Screenshot.saveScene(table.getScene(), autoBase + "-after.png");
                Model.Task now = svc.task(t.id());
                java.util.List<Model.StatusLog> logs = svc.history(t.id());
                System.out.println("[Palette] ok=" + ok
                        + " now=" + (now == null ? "GONE" : now.status())
                        + " history=" + logs.size());
                for (Model.StatusLog l : logs.subList(0, Math.min(3, logs.size()))) {
                    System.out.println("[Palette] log " + l.fromStatus() + " -> " + l.toStatus()
                            + " action=" + l.action() + " remark=" + l.remark()
                            + " at=" + l.occurredAt());
                }
                System.out.println("[Palette] DONE");
                System.out.flush();
                Runtime.getRuntime().halt(0);
            });
        }
    }

    /** 自动化入口：选前两条任务走一遍批量标记，把每条的流转记录打出来看备注在不在。 */
    private void autoBulkRemark(String base) {
        List<Model.Task> items = new java.util.ArrayList<>(table.getItems());
        if (items.size() < 2) {
            System.out.println("[BulkRemark] 页面任务不足 2 条: " + items.size());
            System.out.flush();
            Runtime.getRuntime().halt(0);
            return;
        }
        List<Long> ids = new java.util.ArrayList<>();
        ids.add(items.get(0).id());
        ids.add(items.get(1).id());
        table.getSelectionModel().clearSelection();
        // MULTIPLE 模式下 select(i) 会清掉前一次选择，必须用 selectIndices
        table.getSelectionModel().selectIndices(0, 1);
        System.out.println("[BulkRemark] ids=" + ids
                + " selected=" + table.getSelectionModel().getSelectedItems().size()
                + " statuses=" + items.get(0).status() + "/" + items.get(1).status());
        batchMarkStatus();
        later(700, () -> {
            Screenshot.saveScene(table.getScene(), base + "-after.png");
            for (Long id : ids) {
                Model.Task now = svc.task(id);
                java.util.List<Model.StatusLog> logs = svc.history(id);
                String head = logs.isEmpty() ? "无记录"
                        : (logs.get(0).fromStatus() + " -> " + logs.get(0).toStatus()
                        + " action=" + logs.get(0).action()
                        + " remark=" + logs.get(0).remark());
                System.out.println("[BulkRemark] task " + id + " now="
                        + (now == null ? "GONE" : now.status()) + " | " + head);
            }
            System.out.println("[BulkRemark] DONE");
            System.out.flush();
            Runtime.getRuntime().halt(0);
        });
    }

    /**
     * 延时在 FX 线程执行（自动化验证专用）。
     *
     * <p>不用 PauseTransition 的原因：动画回调里调 {@code Dialog.showAndWait} 会被 JavaFX 直接拒，
     * 抛「showAndWait is not allowed during animation or layout processing」。独立定时器线程再
     * runLater 就跳出了动画的处理栈。
     */
    private static void later(long millis, Runnable action) {
        new java.util.Timer(true).schedule(new java.util.TimerTask() {
            @Override
            public void run() {
                javafx.application.Platform.runLater(action);
            }
        }, Math.max(0, millis));
    }

    /** 自动化入口：挑一条当前页里能流转的任务选中，然后照常走 Ctrl+Shift+S 那条路。 */
    private void autoStatusPalette(String base) {        long want = -1;
        String idp = System.getProperty("taskflow.preview.paletteTask");
        if (idp != null && !idp.isBlank()) {
            try {
                want = Long.parseLong(idp.trim());
            } catch (NumberFormatException ignored) {
                want = -1;
            }
        }
        Model.Task target = null;
        for (Model.Task x : table.getItems()) {
            if (x.id() == want) {
                target = x;
                break;
            }
        }
        if (target == null) {
            for (Model.Task x : table.getItems()) {
                if (!svc.stateMachine().actionsOf(x.status()).isEmpty()) {
                    target = x;
                    break;
                }
            }
        }
        if (target == null) {
            System.out.println("[Palette] NO-TARGET items=" + table.getItems().size());
            System.out.flush();
            Runtime.getRuntime().halt(0);
            return;
        }
        System.out.println("[Palette] target id=" + target.id() + " status=" + target.status()
                + " actions=" + svc.stateMachine().actionsOf(target.status()).size()
                + " title=" + target.title());
        int idx = table.getItems().indexOf(target);
        table.getSelectionModel().clearSelection();
        if (idx >= 0) {
            table.getSelectionModel().select(idx);
            table.getFocusModel().focus(idx);
        } else {
            table.getSelectionModel().select(target);
        }
        System.out.println("[Palette] selected=" + table.getSelectionModel().getSelectedItems().size()
                + " idx=" + idx + " of " + table.getItems().size());
        statusPalette();
    }

    private void batchOwner() {        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        String owner = Dialogs.choosePerson(svc, "批量改负责人",
                "将 " + ids.size() + " 条任务的负责人改为：", "");
        if (owner == null) {
            return;
        }
        svc.bulkAssign(ids, owner);
        reload();
        summary.setText("已修改 " + ids.size() + " 条任务的负责人");
    }

    /** 批量改优先级：一批琐事一起降级、或一批交付一起升级，比逐条开弹窗快。 */
    private void batchPriority() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                new javafx.scene.control.Dialog<>();
        dialog.setTitle("批量改优先级");
        dialog.setHeaderText("把选中的 " + ids.size() + " 条任务的优先级改为：");
        dialog.getDialogPane().getButtonTypes().addAll(
                javafx.scene.control.ButtonType.OK, javafx.scene.control.ButtonType.CANCEL);
        javafx.scene.control.ComboBox<String> box = Dialogs.priorityBox(svc, "P2");
        box.setMaxWidth(Double.MAX_VALUE);
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8,
                new Label("优先级（值来自设置 ▸ 字典 ▸ 优先级，可自定义）"), box,
                Dialogs.mutedLabel("已完成 / 已取消的任务也会一并改，但不动它们已有的完成记录。"));
        content.setPadding(new javafx.geometry.Insets(6, 4, 4, 4));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(420);
        String shot = System.getProperty("taskflow.screenshot.batchPriority");
        if (shot != null && !shot.isBlank()) {
            dialog.setOnShown(e -> Screenshot.captureWindow(
                    dialog.getDialogPane().getScene().getWindow(),
                    "taskflow.screenshot.batchPriority"));
        }
        if (dialog.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL)
                != javafx.scene.control.ButtonType.OK) {
            return;
        }
        try {
            String v = box.getValue() == null ? "" : box.getValue().trim();
            int n = svc.bulkPriority(ids, v);
            table.getSelectionModel().clearSelection();
            reload();
            summary.setText("已把 " + n + " 条任务的优先级改为 " + v);
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    private void batchCategory() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        String code = Dialogs.chooseCategory(svc, ids.size());
        if (code == null) {
            return;
        }
        svc.bulkCategory(ids, code);
        reload();
        summary.setText("已修改 " + ids.size() + " 条任务的类别");
    }

    /** 批量移到任务组：一次把一堆散任务归到一个批次里。 */
    private void batchMoveFolder() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                new javafx.scene.control.Dialog<>();
        dialog.setTitle("批量移到任务组");
        dialog.setHeaderText("把选中的 " + ids.size() + " 条任务移到：");
        dialog.getDialogPane().getButtonTypes().addAll(
                javafx.scene.control.ButtonType.OK, javafx.scene.control.ButtonType.CANCEL);
        javafx.scene.control.ComboBox<Model.Folder> box = Dialogs.folderBox(svc, currentFolder());
        box.setMaxWidth(Double.MAX_VALUE);
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8,
                new Label("目标任务组（选“不指定”表示移出，变成未分组）"), box);
        content.setPadding(new javafx.geometry.Insets(6, 4, 4, 4));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(420);
        if (dialog.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL)
                != javafx.scene.control.ButtonType.OK) {
            return;
        }
        Model.Folder target = box.getValue();
        int n = svc.bulkMoveFolder(ids, target == null ? null : target.id());
        table.getSelectionModel().clearSelection();
        reloadFolders();
        reload();
        summary.setText(target == null
                ? "已把 " + n + " 条任务移出任务组"
                : "已把 " + n + " 条任务移到「" + target.name() + "」");
    }

    /** 批量顺延：逾期一堆时最常用的补救动作，比逐条改日期快得多。 */
    private void batchPostpone() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                new javafx.scene.control.Dialog<>();
        dialog.setTitle("批量顺延计划完成日");
        dialog.setHeaderText("把选中的 " + ids.size() + " 条任务的计划完成日整体挪动：");
        dialog.getDialogPane().getButtonTypes().addAll(
                javafx.scene.control.ButtonType.OK, javafx.scene.control.ButtonType.CANCEL);
        javafx.scene.control.Spinner<Integer> days =
                new javafx.scene.control.Spinner<>(-365, 365, 1);
        days.setEditable(true);
        days.setPrefWidth(110);
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8,
                new Label("天数（正数往后推，负数往前挪）"), days,
                Dialogs.mutedLabel("只改没有完成的、且已有计划完成日的任务；已完成/已取消的不动。"));
        content.setPadding(new javafx.geometry.Insets(6, 4, 4, 4));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(420);
        if (dialog.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL)
                != javafx.scene.control.ButtonType.OK) {
            return;
        }
        try {
            int n = svc.bulkPostpone(ids, days.getValue() == null ? 0 : days.getValue());
            table.getSelectionModel().clearSelection();
            reload();
            summary.setText("已顺延 " + n + " 条任务的计划完成日 " + days.getValue() + " 天");
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    /** 批量把计划完成日对齐到同一天：排期“这批都压到本周五”用得上。 */
    private void batchSetPlanEnd() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                new javafx.scene.control.Dialog<>();
        dialog.setTitle("批量设置计划完成日");
        dialog.setHeaderText("把选中的 " + ids.size() + " 条任务的计划完成日统一设为：");
        dialog.getDialogPane().getButtonTypes().addAll(
                javafx.scene.control.ButtonType.OK, javafx.scene.control.ButtonType.CANCEL);
        javafx.scene.control.DatePicker picker = new javafx.scene.control.DatePicker(
                java.time.LocalDate.now().plusDays(3));
        picker.setPrefWidth(180);
        javafx.scene.layout.HBox quick = new javafx.scene.layout.HBox(6,
                quickDate("今天", 0, picker), quickDate("明天", 1, picker),
                quickDate("本周五", -1, picker), quickDate("下周五", -2, picker));
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8,
                new Label("日期"), picker, quick,
                Dialogs.mutedLabel("只改未完成、未取消的任务；已完成/已取消的不动。"));
        content.setPadding(new javafx.geometry.Insets(6, 4, 4, 4));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(430);
        if (dialog.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL)
                != javafx.scene.control.ButtonType.OK) {
            return;
        }
        if (picker.getValue() == null) {
            Dialogs.error("请选择计划完成日");
            return;
        }
        try {
            String date = picker.getValue().toString();
            int n = svc.bulkSetPlanEnd(ids, date);
            table.getSelectionModel().clearSelection();
            reload();
            summary.setText("已把 " + n + " 条任务的计划完成日设为 " + date);
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    /**
     * 批量设置计划开始日：一批任务要“统一到某天动工”时用。
     * 只动未完成、未取消的；开始日会晚于自己的计划完成日时跳过并如实报数。
     */
    private void batchSetPlanStart() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog =
                new javafx.scene.control.Dialog<>();
        dialog.setTitle("批量设置计划开始日");
        dialog.setHeaderText("把选中的 " + ids.size() + " 条任务的计划开始日统一设为：");
        dialog.getDialogPane().getButtonTypes().addAll(
                javafx.scene.control.ButtonType.OK, javafx.scene.control.ButtonType.CANCEL);
        javafx.scene.control.DatePicker picker = new javafx.scene.control.DatePicker(
                java.time.LocalDate.now());
        picker.setPrefWidth(180);
        javafx.scene.layout.HBox quick = new javafx.scene.layout.HBox(6,
                quickDate("今天", 0, picker), quickDate("明天", 1, picker),
                quickDate("下周一", 2, picker));
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8,
                new Label("日期"), picker, quick,
                Dialogs.mutedLabel("只改未完成、未取消的任务；开始日会晚于该任务自己的计划完成日时跳过。"));
        content.setPadding(new javafx.geometry.Insets(6, 4, 4, 4));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(430);
        String shot = System.getProperty("taskflow.screenshot.batchStart");
        if (shot != null && !shot.isBlank()) {
            dialog.setOnShown(e -> Screenshot.captureWindow(
                    dialog.getDialogPane().getScene().getWindow(), "taskflow.screenshot.batchStart"));
        }
        if (dialog.showAndWait().orElse(javafx.scene.control.ButtonType.CANCEL)
                != javafx.scene.control.ButtonType.OK) {
            return;
        }
        if (picker.getValue() == null) {
            Dialogs.error("请选择计划开始日");
            return;
        }
        String date = picker.getValue().toString();
        int[] skipped = new int[1];
        try {
            int n = svc.bulkSetPlanStart(ids, date, skipped);
            table.getSelectionModel().clearSelection();
            reload();
            summary.setText(skipped[0] > 0
                    ? "已把 " + n + " 条任务的计划开始日设为 " + date
                    + "；另有 " + skipped[0] + " 条跳过（已完成/已取消，或开始晚于完成日）"
                    : "已把 " + n + " 条任务的计划开始日设为 " + date);
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    /** 快捷日期按钮：0=今天，1=明天，-1=本周五，-2=下周五，2=下周一。 */
    private static javafx.scene.control.Button quickDate(String text, int mode,
                                                         javafx.scene.control.DatePicker target) {
        javafx.scene.control.Button b = new javafx.scene.control.Button(text);
        b.getStyleClass().add("btn-ghost");
        b.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        b.setOnAction(e -> {
            java.time.LocalDate today = java.time.LocalDate.now();
            java.time.LocalDate d;
            if (mode == 0) {
                d = today;
            } else if (mode == 1) {
                d = today.plusDays(1);
            } else if (mode == 2) {
                // 下周一：本周一 + 7 天
                java.time.LocalDate monday = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(
                        java.time.DayOfWeek.MONDAY));
                d = monday.isAfter(today) ? monday : monday.plusWeeks(1);
            } else {
                // 本周五 / 下周五：周一为一周起点
                java.time.LocalDate friday = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(
                        java.time.DayOfWeek.FRIDAY));
                d = mode == -1 ? friday : friday.plusWeeks(1);
            }
            target.setValue(d);
        });
        return b;
    }

    private void batchDelete() {
        List<Long> ids = selectedTaskIds();
        if (!requireSelection(ids)) {
            return;
        }
        if (!Dialogs.confirm("确定删除选中的 " + ids.size() + " 条任务？\n（数据是软删除，库里仍在，可用备份恢复）")) {
            return;
        }
        svc.bulkDelete(ids);
        table.getSelectionModel().clearSelection();
        reloadFolders();
        reload();
        java.util.List<Long> backup = new java.util.ArrayList<>(ids);
        showUndo("已删除 " + ids.size() + " 条任务（20 秒内可撤销）", () -> {
            int ok = 0;
            for (long id : backup) {
                try {
                    if (svc.restoreTask(id)) {
                        ok++;
                    }
                } catch (RuntimeException ignored) {
                    // 单条恢复失败不影响其它条
                }
            }
            reloadFolders();
            reload();
            // 撤销条挂着的这 20 秒里，用户完全可能去回收站把其中几条彻底删了，
            // 这时候不能还报“恢复了 N 条”糊弄人
            summary.setText(ok == backup.size()
                    ? "已撤销删除，恢复 " + ok + " 条任务"
                    : "已撤销：恢复 " + ok + " 条，另有 " + (backup.size() - ok)
                            + " 条已不存在（可能被彻底删除了）");
        });
    }

    // ---------------- 统计 ----------------

    private void showStats() {
        // 用“列表实际生效的筛选”，而不是控件当前值：改了条件但没点查询时，统计和列表必须是一套口径
        Dialogs.stats(svc, lastReloadFilter == null ? currentFilter() : lastReloadFilter);
    }

    // ---------------- 快捷键 ----------------

    /** 台账是高频工具，常用的动作用键盘能直接到。 */
    public void bindShortcuts(javafx.scene.Scene scene) {
        var acc = scene.getAccelerators();
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.N, javafx.scene.input.KeyCombination.CONTROL_DOWN),
                this::newTaskAction);
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.E, javafx.scene.input.KeyCombination.CONTROL_DOWN),
                this::exportTasks);
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.T, javafx.scene.input.KeyCombination.CONTROL_DOWN),
                this::showStats);
        // Ctrl+F 聚焦的是顶栏全局搜索（跨任务组搜），列表里的“任务名称”只是当前页过滤；
        // 想在当前页里过滤，直接在列表上方那个输入框打字就行。
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.F, javafx.scene.input.KeyCombination.CONTROL_DOWN),
                () -> {
                    globalSearch.requestFocus();
                    globalSearch.selectAll();
                });
        acc.put(new javafx.scene.input.KeyCodeCombination(javafx.scene.input.KeyCode.F5),
                this::refreshCurrent);
        // Ctrl+B：列表 / 看板来回切
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.B, javafx.scene.input.KeyCombination.CONTROL_DOWN),
                this::toggleBoardMode);
        // Ctrl+Shift+A：速记一条（任何页面都能按）
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.A,
                javafx.scene.input.KeyCombination.CONTROL_DOWN,
                javafx.scene.input.KeyCombination.SHIFT_DOWN),
                this::quickAddAction);
        // Ctrl+D：把选中的任务直接标完成（键盘党的主路径，比右键菜单快）
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.D, javafx.scene.input.KeyCombination.CONTROL_DOWN),
                () -> {
                    List<Model.Task> picked = new java.util.ArrayList<>(
                            table.getSelectionModel().getSelectedItems());
                    for (Model.Task t : picked) {
                        if (!Statuses.CANCELED.equals(t.status())) {
                            toggleDone(t);
                        }
                    }
                });
        // Ctrl+1：开工第一件事——看今天该干什么
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.DIGIT1, javafx.scene.input.KeyCombination.CONTROL_DOWN),
                () -> Dialogs.todayFocus(svc, this::openDetail));
        // Ctrl+Shift+S：把选中任务推到下一个状态（只列当前状态真能走的动作）
        acc.put(new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.S,
                javafx.scene.input.KeyCombination.CONTROL_DOWN,
                javafx.scene.input.KeyCombination.SHIFT_DOWN),
                this::statusPalette);

        // 窄窗口里顶栏放不下搜索框（会压到居中标题上）：小于 900px 先收起，Ctrl+F 仍能直接搜
        scene.widthProperty().addListener((o, a, b) -> applyCompact(b.doubleValue()));
        applyCompact(scene.getWidth());
    }

    /** 窗口窄时收掉顶栏搜索框和页脚提醒块，把位置让给标题和摘要。 */
    private void applyCompact(double width) {
        if (width <= 0) {
            return;
        }
        lastWidth = width;
        boolean wide = width >= 900;
        setShown(globalSearch, wide);
        setShown(lateChip, wide && hasLate);
        setShown(todayChip, wide && hasToday);
        setShown(progressChip, wide && hasProgress);
        setShown(backupChip, wide && backupStale);
        // 窄窗口收起两列：每列都有最小可读宽度，比把十列全压成省略号强
        if (narrowHidden == wide && !narrowCols.isEmpty()) {
            narrowHidden = !wide;
            rebuildTaskColumns();
        }
        // 窄窗口：常见的几列给足最小宽度，宁可从标题列里挤
        for (java.util.Map.Entry<TableColumn<Model.Task, String>, Double> e : minCols.entrySet()) {
            e.getKey().setMinWidth(wide ? 48 : e.getValue());
        }
        // 稍窄（1000~1150）时，各列的最小宽度累加会超过表格宽度，列就被挤到表外去（右侧内容看不到）。
        // 这时统一把最小宽度压到 72，交给 CONSTRAINED 策略按权重分，宁可列窄一点也别横向溢出。
        if (width < 1150 && table != null) {
            for (TableColumn<Model.Task, ?> c : table.getColumns()) {
                if (c.getMinWidth() > 72) {
                    c.setMinWidth(72);
                }
            }
            fitColumns();
        }
        // 列名也有长短两版：窗口不够宽时“优先级”缩成“优先”，别显示成“优…”或“…”
        Label priHead = headerLabels.get("priority");
        if (priHead != null) {
            priHead.setText(width >= 1150 ? "优先级" : "优先");
        }
        if (Boolean.getBoolean("taskflow.debug.cols") && table != null) {
            StringBuilder sb = new StringBuilder("[Cols] w=" + (int) width);
            for (TableColumn<Model.Task, ?> c : table.getColumns()) {
                sb.append(" | ").append(c.getText()).append("=").append((int) c.getWidth());
            }
            System.out.println(sb);
        }

        // 任务组页：窄窗口收起三列 + 常看列保最小宽度
        if (folderNarrowHidden == wide && !folderNarrowCols.isEmpty()) {
            folderNarrowHidden = !wide;
            rebuildFolderColumns();
        }
        for (java.util.Map.Entry<TableColumn<Model.Folder, String>, Double> e
                : folderMinCols.entrySet()) {
            e.getKey().setMinWidth(wide ? 48 : e.getValue());
        }
        fitFolderColumns();
    }

    /** 任务页的分页条（表格自带 14px 内缩，这里对齐）。 */    private HBox taskPager() {
        HBox bar = pagerBar(taskPageSize, taskPrev, taskPageInfo, taskNext, taskPageTotal);
        VBox.setMargin(bar, new Insets(0, 14, 0, 14));
        return bar;
    }

    /** 分页条里的「每页 N 条」下拉：宽度随字号一起放大。 */
    private static void applyPagerWidth(ComboBox<Integer> size) {
        if (size == null) {
            return;
        }
        double w = Math.round(72 * Theme.scale());
        size.setPrefWidth(w);
        size.setMinWidth(w);
        size.setMaxWidth(w);
    }

    /** 分页条：每页 N 条 + 上一页 / 第 x/y 页 / 下一页 + 共 N 条。 */
    private static HBox pagerBar(ComboBox<Integer> size, Button prev, Label info,
                                 Button next, Label total) {
        // 宽度跟着字号放大：写死 72 时，字号调到 1.15 倍「10」就被挤成「...」，
        // 1.3 倍直接看不见数字（实测截图确认过）
        applyPagerWidth(size);
        prev.getStyleClass().add("btn-ghost");
        prev.setMinWidth(Region.USE_PREF_SIZE);
        next.getStyleClass().add("btn-ghost");
        next.setMinWidth(Region.USE_PREF_SIZE);
        info.getStyleClass().add("muted");
        total.getStyleClass().add("muted");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bar = new HBox(6, new Label("每页"), size, new Label("条"), spacer, prev, info, next, total);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(4, 0, 2, 0));
        return bar;
    }

    /** 绑定两页的分页控件（每页条数 / 上一页 / 下一页）。 */
    private void setupPagerBindings() {
        // 每页条数记在本地偏好里：上次挑 50 条看全量，下次打开还是 50
        taskPageSize.getItems().setAll(10, 20, 50);
        taskPageSize.setValue(allowedPageSize(prefs.getInt("page.task", 10)));
        taskPageSize.valueProperty().addListener((o, a, b) -> {
            taskPageIndex = 0;
            applyTaskPage();
            if (b != null) {
                prefs.putInt("page.task", b);
            }
        });
        taskPrev.setOnAction(e -> {
            taskPageIndex--;
            applyTaskPage();
        });
        taskNext.setOnAction(e -> {
            taskPageIndex++;
            applyTaskPage();
        });

        folderPageSize.getItems().setAll(10, 20, 50);
        folderPageSize.setValue(allowedPageSize(prefs.getInt("page.folder", 10)));
        folderPageSize.valueProperty().addListener((o, a, b) -> {
            folderPageIndex = 0;
            applyFolderPage();
            if (b != null) {
                prefs.putInt("page.folder", b);
            }
        });
        folderPrev.setOnAction(e -> {
            folderPageIndex--;
            applyFolderPage();
        });
        folderNext.setOnAction(e -> {
            folderPageIndex++;
            applyFolderPage();
        });
    }

    /** 每页条数只认 10/20/50，配置文件被改坏时不至于把表格撑爆。 */
    private static int allowedPageSize(int v) {
        return v == 20 || v == 50 ? v : 10;
    }

    /** 排序键白名单，和 TaskDao.orderClause 保持一致；配置里写了别的就当没写。 */
    private static final java.util.Set<String> SORT_KEYS = java.util.Set.of(
            "created", "plan", "status", "priority", "owner", "requester",
            "folder", "project", "category", "updated");

    /** 每页条数完全按下拉值切页；表格高度不够时内部滚动，不再偷偷减页。 */
    private void applyTaskPage() {
        if (table == null) {
            return;
        }
        int size = Math.max(1, taskPageSize.getValue() == null ? 10 : taskPageSize.getValue());
        applyPage(taskAll, table, size);
        if (taskTableFit != null) {
            taskTableFit.run();
        }
    }

    private Runnable folderTableFit;

    private void applyFolderPage() {
        if (folderTable == null) {
            return;
        }
        int size = Math.max(1, folderPageSize.getValue() == null ? 10 : folderPageSize.getValue());
        applyPageOf(folderAll, folderTable, size);
        if (folderTableFit != null) {
            folderTableFit.run();
        }
    }

    private <T> void applyPage(java.util.List<T> all, TableView<T> view, int size) {
        int pages = Math.max(1, (all.size() + size - 1) / size);
        taskPageIndex = Math.min(Math.max(taskPageIndex, 0), pages - 1);
        int from = taskPageIndex * size;
        int to = Math.min(from + size, all.size());
        view.setItems(javafx.collections.FXCollections.observableArrayList(
                from >= to ? java.util.List.<T>of() : all.subList(from, to)));
        // 每页条数可能多于可见行数（表格内部滚动），翻页后回到本页第一行
        view.scrollTo(0);
        taskPageInfo.setText("第 " + (taskPageIndex + 1) + " / " + pages + " 页");
        taskPageTotal.setText("共 " + all.size() + " 条");
        taskPrev.setDisable(taskPageIndex <= 0);
        taskNext.setDisable(taskPageIndex >= pages - 1);
    }

    /**
     * 表格高度按整行算（表头 + 每行），多出来的高度交给页面上的空白块。
     * 这样底部永远不会有被裁掉一半的那一行。行高随字号缩放，所以不再写死 34。
     */
    private void fitTableHeight(TableView<?> view, int size) {
        // 表头实测 35.2px，每行 34px（基准字号）；只取整行，不留零头，否则底部会切出半行
        double h = headH + rowH * size;
        view.setPrefHeight(h);
        view.setMaxHeight(h);
    }

    private <T> void applyPageOf(java.util.List<T> all, TableView<T> view, int size) {
        int pages = Math.max(1, (all.size() + size - 1) / size);
        folderPageIndex = Math.min(Math.max(folderPageIndex, 0), pages - 1);
        int from = folderPageIndex * size;
        int to = Math.min(from + size, all.size());
        view.setItems(javafx.collections.FXCollections.observableArrayList(
                from >= to ? java.util.List.<T>of() : all.subList(from, to)));
        view.scrollTo(0);
        folderPageInfo.setText("第 " + (folderPageIndex + 1) + " / " + pages + " 页");
        folderPageTotal.setText("共 " + all.size() + " 条");
        folderPrev.setDisable(folderPageIndex <= 0);
        folderNext.setDisable(folderPageIndex >= pages - 1);
    }

    /** 撤销条：平时隐藏（不占高度），删完任务才亮出来。 */
    private void buildUndoBar() {
        if (!undoBar.getChildren().isEmpty()) {
            return;
        }
        undoText.getStyleClass().add("undo-text");
        javafx.scene.control.Button undo = new javafx.scene.control.Button("撤销");
        undo.getStyleClass().add("btn-ghost");
        undo.setMinWidth(Region.USE_PREF_SIZE);
        undo.setOnAction(e -> {
            Runnable action = undoAction;
            hideUndo();
            if (action != null) {
                action.run();
            }
        });
        javafx.scene.control.Button close = new javafx.scene.control.Button("✕");
        close.getStyleClass().add("btn-ghost");
        close.setMinWidth(26);
        close.setPrefWidth(26);
        close.setStyle("-fx-padding: 0;");
        close.setOnAction(e -> hideUndo());
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        undoBar.getChildren().addAll(undoText, sp, undo, close);
        undoBar.setAlignment(Pos.CENTER_LEFT);
        undoBar.getStyleClass().add("undo-bar");
        setShown(undoBar, false);
    }

    private Runnable undoAction;

    /** 显示撤销条：20 秒后自动收起。 */
    public void showUndo(String text, Runnable action) {
        buildUndoBar();
        undoAction = action;
        undoText.setText(text);
        setShown(undoBar, true);
        if (undoTimeout != null) {
            undoTimeout.stop();
        }
        undoTimeout = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(20));
        undoTimeout.setOnFinished(e -> hideUndo());
        undoTimeout.play();
    }

    private void hideUndo() {
        if (undoTimeout != null) {
            undoTimeout.stop();
        }
        undoAction = null;
        setShown(undoBar, false);
    }

    private Node footBar() {
        buildUndoBar();
        Label tip = new Label("双击任意一行查看详情、流转记录与经验备忘");
        tip.getStyleClass().add("muted");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Region spacer2 = new Region();
        HBox.setHgrow(spacer2, Priority.ALWAYS);

        // 逾期 / 今日到期做成可点的短标签：看到数字就能一键筛出来，不用自己再挑日期
        lateChip.getStyleClass().addAll("chip", "chip-late");
        lateChip.setOnAction(e -> {
            showTaskPage();
            onlyOverdue.setSelected(true);
            showDone.setSelected(false);
            applyQuery();
        });
        todayChip.getStyleClass().addAll("chip", "chip-today");
        todayChip.setOnAction(e -> {
            showTaskPage();
            onlyOverdue.setSelected(false);
            showDone.setSelected(false);
            dateFrom.setText(java.time.LocalDate.now().toString());
            dateTo.setText(java.time.LocalDate.now().toString());
            applyQuery();
        });
        setShown(lateChip, false);
        setShown(todayChip, false);
        // 备份提醒：单机台账最怕的就是硬盘一坏全没了。
        // 超过一周没备份就在页脚亮一个黄块，点一下直接“备份”，不用去菜单里翻。
        backupChip = new javafx.scene.control.Button();
        backupChip.getStyleClass().addAll("chip", "chip-backup");
        backupChip.setOnAction(e -> {
            // 点提示直接落到「设置 → 备份」：路径、定时、立刻备份都在那一页
            if (settingsPage != null) {
                showSettingsPage();
                settingsPage.selectKind(7);
            } else if (backupMenu != null) {
                backupMenu.show(backupChip, javafx.geometry.Side.TOP, 0, -4);
            }
        });
        setShown(backupChip, false);
        // 整体完成度：不用点统计也能看到“这摊活干到哪儿了”
        progressChip.getStyleClass().addAll("chip", "chip-progress");
        progressChip.setOnAction(e -> showStats());
        setShown(progressChip, false);
        // 启动耗时：自用工具的仪表。默认不占位，收到 Main 的数据才亮。
        bootChip = new Label();
        bootChip.setStyle("-fx-text-fill: #9ca3af; -fx-font-size: 11px;");
        bootChip.setVisible(false);
        bootChip.setManaged(false);
        HBox chips = new HBox(6, bootChip, progressChip, lateChip, todayChip, backupChip);
        chips.setAlignment(Pos.CENTER_LEFT);

        HBox bar = new HBox(8, tip, spacer, chips, spacer2, summary);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("foot-bar");
        return bar;
    }

    /** 页脚亮出这次启动花了多久，鼠标停上去看分段（骨架 / 开库 / 建窗 / 首帧）。 */
    public void showBootCost() {
        if (bootChip == null) {
            return;
        }
        String text = com.taskflow.Main.bootCostText();
        if (text.isEmpty()) {
            return;
        }
        String detail = com.taskflow.Main.bootCostDetail();
        bootChip.setText(text);
        bootChip.setManaged(true);
        bootChip.setVisible(true);
        javafx.scene.control.Tooltip.install(bootChip,
                new javafx.scene.control.Tooltip(detail.isEmpty() ? text : detail));
    }

    /**
     * 看板某一列只画了前 24 条：点「看全部」就切到列表，并把状态筛选套成这一列。
     * 不这么做的话，看板等于把第 25 条以后的任务藏起来了，用户只能自己去下拉里找。
     */
    private void showAllOfStatus(String statusCode) {
        if (statusCode == null || statusCode.isBlank()) {
            return;
        }
        showTaskPage();
        // 看板里点「看全部」当然是要看列表：不切视图的话点了跟没点一样
        if (boardMode) {
            toggleBoardMode();
        }
        int idx = statusCodes.indexOf(statusCode);
        if (idx < 0) {
            return; // 字典里没有的老状态：至少已经切到列表，用搜索还能找到
        }
        statusFilter.getSelectionModel().select(idx);
        if (onlyOverdue != null) {
            onlyOverdue.setSelected(false);
        }
        if (showDone != null) {
            // 点到「已完成」那一列时，得把「显示已完成」勾上，否则筛出来是空的
            showDone.setSelected(Statuses.DONE.equals(statusCode));
        }
        applyQuery();
    }

    /**
     * 整体完成度：取消的不计入，已完成 ÷（全部 - 已取消）。
     * 口径故意只算“有意义的活”，被取消的任务不该拉低进度。
     */
    private void refreshProgressChip() {        if (progressChip == null) {
            return;
        }
        int total = 0;
        int done = 0;
        for (Model.Task t : svc.tasks("")) {
            if (Statuses.CANCELED.equals(t.status())) {
                continue;
            }
            total++;
            if (Statuses.DONE.equals(t.status())) {
                done++;
            }
        }
        hasProgress = total > 0;
        if (!hasProgress) {
            progressChip.setText("暂无任务");
            return;
        }
        int pct = (int) Math.round(done * 100.0 / total);
        progressChip.setText("完成 " + pct + "%");
        progressChip.setTooltip(new javafx.scene.control.Tooltip(
                "已完成 " + done + " / " + total + " 条（不含已取消），点开看统计"));
    }

    /** 备份健康度：没备份过 / 超过 7 天 / 定时备份被关掉 → 亮出来提醒。 */    private void refreshBackupChip() {
        if (backupChip == null) {
            return;
        }
        java.time.LocalDateTime last = svc.lastBackupAt();
        boolean scheduled = false;
        try {
            scheduled = com.taskflow.core.BackupOpts.scheduleEnabled();
        } catch (RuntimeException ignore) {
            scheduled = true; // 读不到配置就当开着，别乱报
        }
        String text;
        if (last == null) {
            backupStale = true;
            text = "还没有备份";
        } else {
            long days = java.time.temporal.ChronoUnit.DAYS.between(
                    last.toLocalDate(), java.time.LocalDate.now());
            // 每天启动会兜底自动备份一次，所以只有“真的很久没备份”才值得打扰
            backupStale = days >= 7;
            text = days <= 0 ? "今天已备份" : "上次备份 " + days + " 天前";
        }
        if (backupStale) {
            text = text + (scheduled ? "，点这里备份" : "，且定时备份没开，点这里设置");
        }
        backupChip.setText(text);
        javafx.scene.control.Tooltip.install(backupChip, new javafx.scene.control.Tooltip(
                (last == null ? "还没有任何备份，建议马上备份一次（数据库 + 附件一起打包）"
                        : "最近一次备份：" + last.toString().replace('T', ' '))
                        + (scheduled ? "；定时备份：已开启" : "；定时备份：未开启")));
        setShown(backupChip, (lastWidth <= 0 || lastWidth >= 900) && backupStale);
    }

    /** 页脚正中的 QQ 标识已经移除（技术支持挪到「关于我们」里），这里不再生成节点。 */
    private void buildTable() {
        // 空表时给第一次用的人一条明确的下一步，而不是冷冰冰一句“没有符合条件的任务”；
        // 卡片自带三个入口（新建任务 / 新建任务组 / 从 Excel 导入），空库时直接能用
        table.setPlaceholder(emptyStateNode());
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        // 多选：Ctrl+点击逐条选，Shift+点击Range，供“批量”菜单使用
        table.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        // 键盘只保留“回车看详情”。空格原来会直接把选中行标完成（行直接从列表里消失），
        // 和“空格=勾选”的通用直觉冲突太强，已去掉；要标完成用右键菜单 / Ctrl+D / 详情里的流转。
        table.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                // 回车 = 打开当前行详情，和双击一致
                Model.Task sel = table.getSelectionModel().getSelectedItem();
                if (sel != null) {
                    openDetail(sel);
                    e.consume();
                }
            } else if (e.getCode() == javafx.scene.input.KeyCode.DELETE
                    && !table.getSelectionModel().getSelectedItems().isEmpty()) {
                batchDelete();
                e.consume();
            }
        });
        // 固定行高，底部只会出现完整行，不会露出被切一半的那一行
        table.setFixedCellSize(rowH);
        table.setRowFactory(tv -> {
            TableRow<Model.Task> row = new TableRow<>() {
                @Override
                protected void updateItem(Model.Task t, boolean empty) {
                    super.updateItem(t, empty);
                    getStyleClass().remove("row-overdue");
                    if (!empty && t != null && t.overdue()) {
                        getStyleClass().add("row-overdue");
                    }
                }
            };
            row.setOnMouseClicked(e -> {
                // 双击进详情（查看）；编辑、删除、标记都在右键菜单里
                if (e.getButton() == javafx.scene.input.MouseButton.PRIMARY
                        && e.getClickCount() == 2
                        && row.getItem() != null) {
                    openDetail(row.getItem());
                }
            });
            row.itemProperty().addListener((o, a, t) ->
                    row.setContextMenu(t == null ? null : taskMenu(row)));
            attachDropTarget(row);
            return row;
        });

        // 把文件拖到行上直接挂附件：整行高亮，松手即挂

        // 键盘党：选中一行直接回车进详情，不用换手去双击
        table.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                Model.Task t = table.getSelectionModel().getSelectedItem();
                if (t != null) {
                    openDetail(t);
                    e.consume();
                }
                return;
            }
            // 只有表格拿到焦点时这些键才生效，输入框里按 Delete 不会被当成删任务
            if (e.getCode() == javafx.scene.input.KeyCode.DELETE
                    || e.getCode() == javafx.scene.input.KeyCode.BACK_SPACE) {
                java.util.List<Model.Task> sel =
                        new java.util.ArrayList<>(table.getSelectionModel().getSelectedItems());
                if (sel.isEmpty()) {
                    return;
                }
                if (sel.size() == 1) {
                    deleteTask(sel.get(0));
                } else if (Dialogs.confirm("确认删除选中的 " + sel.size() + " 条任务？\n"
                        + "删除后进入「回收站」，可恢复。")) {
                    try {
                        for (Model.Task t : sel) {
                            svc.deleteTask(t.id());
                        }
                        reload();
                    } catch (com.taskflow.core.DomainException ex) {
                        Dialogs.error(ex.getMessage());
                    }
                }
                e.consume();
                return;
            }
            if (e.getCode() == javafx.scene.input.KeyCode.D
                    && e.isControlDown()) {
                Model.Task t = table.getSelectionModel().getSelectedItem();
                if (t != null) {
                    duplicateTask(t);
                    e.consume();
                }
            }
        });

        // 行首不放“点一下就完成”的勾选框：那个位置太容易被当成“选中/多选”，
        // 手一抖点下去任务就从列表里消失（因为已完成默认不显示），还以为数据丢了。
        // 标记完成走右键菜单 / Ctrl+D / 详情里的流转，单击只选行，双击进详情。
        TableColumn<Model.Task, String> pri = col(terms.priority(), 66, Model.Task::priority);
        pri.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(svc.dictName(TaskService.DICT_PRIORITY, v, v));
                    setStyle("-fx-text-fill: " + svc.priorityColor(v) + "; -fx-font-weight: bold;");
                }
            }
        });

        TableColumn<Model.Task, String> title = col(terms.task() + "名称", 260, Model.Task::title);
        title.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                javafx.scene.control.Tooltip.install(this, empty || v == null
                        ? null : new javafx.scene.control.Tooltip(v));
            }
        });

        TableColumn<Model.Task, String> status = col(terms.status(), 84, Model.Task::status);        status.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || v == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(svc.statusName(v));
                    setStyle("-fx-text-fill: " + svc.statusColor(v) + "; -fx-font-weight: bold;");
                    // 状态码不认识时（手工改库、旧版本写入），显示名就是原码本身，
                    // 列宽放不下会被截成“不存在的…”，鼠标停留能看到完整原值。
                    javafx.scene.control.Tooltip.install(this,
                            new javafx.scene.control.Tooltip(svc.statusName(v) + "\n状态码：" + v));
                }
            }
        });

        TableColumn<Model.Task, String> folder = col(terms.folder(), 110, t -> blankTo(t.folderName()));
        folder.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                setStyle(empty || v == null || "-".equals(v) ? "" : "-fx-text-fill: " + Theme.ink("#5b6472") + ";");
                Model.Task t = empty ? null : getTableRow() == null ? null : getTableRow().getItem();
                String tip = v;
                if (t != null && t.projectName() != null && !t.projectName().isBlank()) {
                    tip = v + "\n所属项目：" + t.projectName();
                }
                javafx.scene.control.Tooltip.install(this, empty || v == null
                        ? null : new javafx.scene.control.Tooltip(tip));
            }
        });

        // 负责人：台账最关键的一列，谁在做一眼能看到；空值显示 -
        TableColumn<Model.Task, String> owner = col(terms.owner(), 80, t -> blankTo(t.owner()));
        owner.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                setStyle(empty || v == null || "-".equals(v)
                        ? "-fx-text-fill: " + Theme.ink("#9aa3af") + ";"
                        : "-fx-text-fill: " + Theme.ink("#1f2937") + ";");
            }
        });

        TableColumn<Model.Task, String> req = col(terms.requester(), 88, t -> blankTo(t.requester()));
        TableColumn<Model.Task, String> plan = col(terms.plan(), 104, this::planText);

        // 逾期：日期标红 + 第二行“逾期 N 天”，不用再去别处对照今天
        // 顺带兜脏数据：计划完成日如果是「2026-13-45」这种非法值（手工改库 / 导入错数据 / 旧版本写坏），
        // 原样显示会让人以为是程序算错了，这里标红加感叹号，鼠标停留能看到原值。
        plan.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                Model.Task t = empty ? null : (getTableRow() == null ? null : getTableRow().getItem());
                if (empty || v == null || t == null) {
                    setGraphic(null);
                    setText(null);
                    javafx.scene.control.Tooltip.install(this, null);
                    return;
                }
                boolean bad = !"-".equals(v) && !looksLikeDate(v);
                Label d = new Label(bad ? "⚠ " + v : v);
                d.setStyle("-fx-font-size: 12px;");
                VBox box = new VBox(0, d);
                if (bad) {
                    d.setStyle("-fx-font-size: 12px; -fx-text-fill: "
                            + Theme.ink("#c0392b") + "; -fx-font-weight: bold;");
                    javafx.scene.control.Tooltip.install(this,
                            new javafx.scene.control.Tooltip("计划完成日不是有效日期：" + v
                                    + "\n可能被手工改库或导入错数据。双击打开详情重选日期即可修正。"));
                } else {
                    javafx.scene.control.Tooltip.install(this, null);
                }
                if (t.overdue()) {
                    long days = daysLate(t.planEnd());
                    d.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#d92d20") + "; -fx-font-weight: bold;");
                    Label o = new Label("逾期 " + days + " 天");
                    o.setStyle("-fx-font-size: 10px; -fx-text-fill: " + Theme.ink("#d92d20") + ";");
                    box.getChildren().add(o);
                }
                setText(null);
                setGraphic(box);
            }
        });

        // 检查清单进度：2/5 一眼看出这条还剩几步；没有清单显示 -
        TableColumn<Model.Task, String> checkCol = col("清单", 62, t -> {
            int[] p = checkProgress.get(t.id());
            return p == null || p[0] == 0 ? "-" : p[1] + "/" + p[0];
        });
        checkCol.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                javafx.scene.control.Tooltip.install(this, empty || v == null || "-".equals(v)
                        ? null : new javafx.scene.control.Tooltip("检查清单进度（已完成 / 总数），详情里可勾选"));
                if (empty || v == null || "-".equals(v)) {
                    setStyle("-fx-text-fill: " + Theme.ink("#98a2b3") + ";");
                } else {
                    String[] parts = v.split("/");
                    boolean allDone = parts.length == 2 && parts[0].equals(parts[1]);
                    setStyle(allDone
                            ? "-fx-text-fill: " + Theme.ink("#067647") + "; -fx-font-weight: bold;"
                            : "-fx-text-fill: " + Theme.ink("#475467") + ";");
                }
            }
        });

        // 附件：有几个附件直接标在行上，不用点开详情猜
        TableColumn<Model.Task, String> attCol = col("附件", 54, t -> {
            List<String> names = attachNames.get(t.id());
            return names == null || names.isEmpty() ? "-" : String.valueOf(names.size());
        });
        attCol.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                Model.Task t = empty ? null : (getTableRow() == null ? null : getTableRow().getItem());
                List<String> names = t == null ? null : attachNames.get(t.id());
                javafx.scene.control.Tooltip.install(this, names == null || names.isEmpty()
                        ? null : new javafx.scene.control.Tooltip(String.join("\n", names)));
                setStyle(empty || "-".equals(v)
                        ? "-fx-text-fill: " + Theme.ink("#98a2b3") + ";"
                        : "-fx-text-fill: " + Theme.ink("#2f6fed") + "; -fx-font-weight: bold;");
            }
        });

        // 创建时间做成独立列，排序就挂在这一列和历史“计划完成”列的表头上
        TableColumn<Model.Task, String> created = col("创建时间", 96,
                t -> t.createdAt() == null || t.createdAt().length() < 10
                        ? "-" : t.createdAt().substring(0, 10));
        // 列头都能点：状态/优先级/任务组/负责人是最常用来排序归堆的四个
        sortableHeader(pri, "priority", 62);
        sortableHeader(folder, "folder", 84);
        sortableHeader(status, "status", 68);
        sortableHeader(owner, "owner", 66);
        sortableHeader(plan, "plan");
        sortableHeader(created, "created");

        // 返工次数和未关闭问题合成一列，800 宽的窗口下省出一整列宽度给任务名称
        TableColumn<Model.Task, String> reworkIssues = col("返工/问题", 76, t -> {
            String r = t.reworkCount() == 0 ? "-" : String.valueOf(t.reworkCount());
            String i = t.openIssues() == 0 ? "-" : String.valueOf(t.openIssues());
            return "-".equals(r) && "-".equals(i) ? "-" : r + " / " + i;
        });
        reworkIssues.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                setStyle(empty || "-".equals(v) ? "" : "-fx-text-fill: " + Theme.ink("#e5484d") + "; -fx-font-weight: bold;");
            }
        });

        folderCol = folder;

        registerTaskColumn("pri", pri);
        registerTaskColumn("title", title);
        registerTaskColumn("folder", folder);
        registerTaskColumn("status", status);
        registerTaskColumn("owner", owner);
        registerTaskColumn("req", req);
        registerTaskColumn("plan", plan);
        registerTaskColumn("check", checkCol);
        registerTaskColumn("att", attCol);
        registerTaskColumn("created", created);
        registerTaskColumn("rework", reworkIssues);
        loadColumnPrefs();
        rebuildTaskColumns();
        // 窄窗口要临时收起“创建时间/返工问题”两列，否则每列都被压成两三个字
        narrowCols.add(created);
        narrowCols.add(reworkIssues);
        narrowCols.add(attCol);
        // 这几列是台账最常看的，窄窗口下也保住够显示完整列名的最小宽度
        // （“负责人/发布人”五个字比“状态”宽，分开给值，别用一刀切）
        minCols.put(pri, 58.0);
        minCols.put(status, 66.0);
        minCols.put(owner, 76.0);
        minCols.put(req, 76.0);

        // 列宽权重：按列身份记，而不是按“第几列”记。
        // 这样隐藏“任务组”列时，宽度会自动摊给其它列，不会因为下标错位把标题挤没。
        colWeight.put(pri, 0.062);
        colWeight.put(title, 0.205);
        colWeight.put(folder, 0.110);
        colWeight.put(status, 0.082);
        colWeight.put(owner, 0.080);
        colWeight.put(req, 0.072);
        colWeight.put(plan, 0.120);
        colWeight.put(checkCol, 0.045);
        colWeight.put(attCol, 0.040);
        colWeight.put(created, 0.100);
        colWeight.put(reworkIssues, 0.120);

        // 列宽按表格实际宽度等比分配，窗口拉大铺满、缩小时不出现横向滚动条。
        // 用监听手算而不是内置 CONSTRAINED 策略，是因为内置策略在窄窗口下不会真正压缩列。
        table.widthProperty().addListener((o, a, b) -> fitColumns());
    }

    /** 把任务标完成/撤销完成（右键菜单、Ctrl+D 用）：走 markStatus，写流转记录、联动任务组阶段。 */
    private void toggleDone(Model.Task t) {
        try {
            if (Statuses.DONE.equals(t.status())) {
                svc.markStatus(t.id(), Statuses.TODO, "列表取消完成");
            } else {
                svc.markStatus(t.id(), Statuses.DONE, "列表标记完成");
            }
        } catch (RuntimeException ex) {
            Dialogs.error(ex.getMessage());
        }
        reloadFolders();
        reload();
    }

    /** 清单进度（任务 id → {总数, 完成数}）与附件名，每次 reload 重算。 */
    private Map<Long, int[]> checkProgress = new java.util.HashMap<>();
    private Map<Long, List<String>> attachNames = new java.util.HashMap<>();

    /** 每列的宽度权重，键是列本身。 */    private final java.util.Map<TableColumn<Model.Task, ?>, Double> colWeight =
            new java.util.IdentityHashMap<>();

    // ---------------- 列显隐（右键表头） ----------------
    // 台账每人的关注点不同（有人不看返工/问题，有人不看创建时间），
    // 与其猜，不如把开关交给用户：右键表头勾选，关掉的列记进 ui-prefs，重启还在。

    private final java.util.Map<String, TableColumn<Model.Task, ?>> taskColMap =
            new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> taskColLabels = new java.util.HashMap<>();
    private final java.util.Map<String, TableColumn<Model.Folder, ?>> folderColMap =
            new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> folderColLabels = new java.util.HashMap<>();
    private final java.util.Set<String> hiddenTaskCols = new java.util.LinkedHashSet<>();
    private final java.util.Set<String> hiddenFolderCols = new java.util.LinkedHashSet<>();

    private void loadColumnPrefs() {
        hiddenTaskCols.clear();
        hiddenTaskCols.addAll(splitPref(prefs.get("cols.task.hidden", "")));
        hiddenFolderCols.clear();
        hiddenFolderCols.addAll(splitPref(prefs.get("cols.folder.hidden", "")));
    }

    private static java.util.List<String> splitPref(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String s : raw.split(",")) {
            if (!s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }

    private void registerTaskColumn(String key, TableColumn<Model.Task, ?> c) {
        taskColMap.put(key, c);
        taskColLabels.put(key, c.getText());
    }

    private void registerFolderColumn(String key, TableColumn<Model.Folder, String> c) {
        folderColMap.put(key, c);
        folderColLabels.put(key, c.getText());
    }

    /** 按「列登记顺序 + 用户隐藏项 + 窄窗隐藏项」重建列，顺序永远稳定。 */
    private void rebuildTaskColumns() {
        if (taskColMap.isEmpty() || table == null) {
            return;
        }
        java.util.List<TableColumn<Model.Task, ?>> want = new java.util.ArrayList<>();
        for (var e : taskColMap.entrySet()) {
            String key = e.getKey();
            if (hiddenTaskCols.contains(key)) {
                continue;
            }
            if (narrowHidden && narrowCols.contains(e.getValue())) {
                continue;
            }
            // 已经筛到某一个任务组时，“任务组”列没有信息量，让宽度给任务名称
            if ("folder".equals(key) && currentFolderId != 0) {
                continue;
            }
            want.add(e.getValue());
        }
        if (!want.equals(new java.util.ArrayList<>(table.getColumns()))) {
            table.getColumns().setAll(want);
        }
        // 排序挂在被隐藏的列上时，箭头会一起消失、用户看不到按什么排的：
        // 自动挪到还看得见的一列（优先“计划完成”，其次“创建时间”）。
        boolean sortMoved = false;
        if (hiddenTaskCols.contains(sortOrder)) {
            for (String fallback : new String[]{"plan", "created", "status", "pri"}) {
                if (!hiddenTaskCols.contains(fallback)) {
                    sortOrder = fallback;
                    prefs.put("sort.order", sortOrder);
                    prefs.putBool("sort.asc", sortAsc);
                    applySortArrows();
                    sortMoved = true;
                    break;
                }
            }
        }
        fitColumns();
        // 构造期还没查过数据（lastReloadFilter 为空），此时不用重查；运行时改列才需要按新排序列重排
        if (sortMoved && lastReloadFilter != null) {
            reload();
        }
    }

    private void rebuildFolderColumns() {
        if (folderColMap.isEmpty() || folderTable == null) {
            return;
        }
        java.util.List<TableColumn<Model.Folder, ?>> want = new java.util.ArrayList<>();
        for (var e : folderColMap.entrySet()) {
            String key = e.getKey();
            if (hiddenFolderCols.contains(key)) {
                continue;
            }
            if (folderNarrowHidden && folderNarrowCols.contains(e.getValue())) {
                continue;
            }
            want.add(e.getValue());
        }
        if (!want.equals(new java.util.ArrayList<>(folderTable.getColumns()))) {
            folderTable.getColumns().setAll(want);
        }
        fitFolderColumns();
    }

    private javafx.scene.control.ContextMenu columnMenu(boolean forTasks) {
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        if (forTasks) {
            for (var e : taskColMap.entrySet()) {
                String key = e.getKey();
                if ("title".equals(key)) {
                    continue; // 任务名称是主键级信息，不给关
                }
                javafx.scene.control.CheckMenuItem item =
                        new javafx.scene.control.CheckMenuItem(taskColLabels.get(key));
                item.setSelected(!hiddenTaskCols.contains(key));
                item.setOnAction(a -> {
                    if (item.isSelected()) {
                        hiddenTaskCols.remove(key);
                    } else {
                        hiddenTaskCols.add(key);
                    }
                    prefs.put("cols.task.hidden", String.join(",", hiddenTaskCols));
                    rebuildTaskColumns();
                });
                menu.getItems().add(item);
            }
            javafx.scene.control.MenuItem reset = new javafx.scene.control.MenuItem("显示全部列");
            reset.setOnAction(a -> {
                hiddenTaskCols.clear();
                prefs.put("cols.task.hidden", "");
                rebuildTaskColumns();
            });
            menu.getItems().addAll(new javafx.scene.control.SeparatorMenuItem(), reset);
        } else {
            for (var e : folderColMap.entrySet()) {
                String key = e.getKey();
                if ("name".equals(key)) {
                    continue;
                }
                javafx.scene.control.CheckMenuItem item =
                        new javafx.scene.control.CheckMenuItem(folderColLabels.get(key));
                item.setSelected(!hiddenFolderCols.contains(key));
                item.setOnAction(a -> {
                    if (item.isSelected()) {
                        hiddenFolderCols.remove(key);
                    } else {
                        hiddenFolderCols.add(key);
                    }
                    prefs.put("cols.folder.hidden", String.join(",", hiddenFolderCols));
                    rebuildFolderColumns();
                });
                menu.getItems().add(item);
            }
            javafx.scene.control.MenuItem reset = new javafx.scene.control.MenuItem("显示全部列");
            reset.setOnAction(a -> {
                hiddenFolderCols.clear();
                prefs.put("cols.folder.hidden", "");
                rebuildFolderColumns();
            });
            menu.getItems().addAll(new javafx.scene.control.SeparatorMenuItem(), reset);
        }
        return menu;
    }

    private TableColumn<Model.Task, String> folderCol;

    /** 选中具体任务组时，"任务组"列没有信息量，隐藏它把宽度让给任务名称。 */
    private void syncFolderColumn() {
        // 表格列还没建好时（构造期筛选栏先触发了一次 reload）不要动列
        if (folderCol == null || table.getColumns().size() < 2) {
            return;
        }
        if (taskColMap.isEmpty()) {
            return;
        }
        rebuildTaskColumns();
    }

    private boolean fitting;

    private void fitColumns() {
        if (fitting) {
            return;
        }
        double width = table.getWidth();
        // 容器已经变宽、表格还没来得及被拉宽时（Pane 每轮布局都会把 table 缩回列宽之和），
        // 按容器宽度算，否则列宽总和会被锁死在旧值上，右侧留一条白边再也补不回来。
        if (tableHost != null && tableHost.getWidth() > width) {
            width = tableHost.getWidth();
        }
        if (width <= 80) {
            return;
        }
        double usable = width - 22; // 扣掉表格竖向滚动条与边框，留一点余量避免出横向滚动条
        List<TableColumn<Model.Task, ?>> cols = table.getColumns();
        double sum = 0;
        for (TableColumn<Model.Task, ?> c : cols) {
            sum += colWeight.getOrDefault(c, 0.1);
        }
        if (sum <= 0) {
            return;
        }
        fitting = true;
        try {
            for (TableColumn<Model.Task, ?> c : cols) {
                c.setPrefWidth(Math.max(48, usable * colWeight.getOrDefault(c, 0.1) / sum));
            }
        } finally {
            fitting = false;
        }
    }

    // ---------------- 排序（挂在表头上） ----------------

    private String sortOrder = "created";
    private boolean sortAsc = false;

    private static final class SortHeader {
        final String order;
        final Label up;
        final Label down;

        SortHeader(String order, Label up, Label down) {
            this.order = order;
            this.up = up;
            this.down = down;
        }
    }

    private final java.util.List<SortHeader> sortHeaders = new java.util.ArrayList<>();

    /**
     * 把一列做成可排序：列名后面挂两个箭头（▲▼），点列头切换升降序。
     * 排序仍交给 SQL 做（order/asc 传给 TaskDao.Filter），所以筛选、分页结果一致。
     */
    private void sortableHeader(TableColumn<Model.Task, String> column, String order) {
        sortableHeader(column, order, 92);
    }

    /** minWidth 给窄列用：箭头要占位，但别把 66px 的优先级列硬撑到 92。 */
    private void sortableHeader(TableColumn<Model.Task, String> column, String order, double minWidth) {
        Label up = new Label("▲");
        Label down = new Label("▼");
        for (Label a : new Label[]{up, down}) {
            a.setStyle("-fx-font-size: 10px; -fx-padding: 0;");
            a.setMinWidth(10);
            a.setPrefWidth(10);
        }
        HBox arrows = new HBox(0, up, down);
        arrows.setAlignment(Pos.CENTER_RIGHT);
        // 没排到这列时不显示箭头：整列表头都挂小三角会看起来像一排灰点
        arrows.setMinWidth(0);
        arrows.setPrefWidth(0);
        final String label = column.getText();
        Label nameLabel = new Label(label);
        nameLabel.getStyleClass().add("th-label");
        // 给列名留一条底线宽度：列被压到 60 多像素时，HBox 会先把标题挤没，
        // 只剩一个“…”挂在表头上（优先级列踩过这个坑）
        nameLabel.setMinWidth(28);
        // 列宽不够时让列名省略，而不是把箭头挤掉
        nameLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(nameLabel, Priority.ALWAYS);
        HBox head = new HBox(4, nameLabel, arrows);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setMinWidth(0);
        head.setMaxWidth(Double.MAX_VALUE);
        // 铺满整个表头单元格：点表头任意位置都能排序，也不用担心箭头被裁掉
        head.prefWidthProperty().bind(column.widthProperty().subtract(6));
        javafx.scene.control.Tooltip.install(head,
                new javafx.scene.control.Tooltip("点击表头切换升序 / 降序"));
        head.setStyle("-fx-cursor: hand;");
        head.setOnContextMenuRequested(ev -> {
            javafx.scene.control.ContextMenu m = columnMenu(true);
            m.show(head, ev.getScreenX(), ev.getScreenY());
            ev.consume();
        });
        head.setOnMouseClicked(e -> {
            if (e.getButton() != javafx.scene.input.MouseButton.PRIMARY) {
                return; // 右键留给“列显隐”菜单，别顺手把排序切了
            }
            if (!order.equals(sortOrder)) {
                sortOrder = order;
                // 时间类默认最新在前，其它（状态/优先级/任务组/负责人）默认正序
                sortAsc = !("created".equals(order) || "updated".equals(order));
            } else {
                sortAsc = !sortAsc;
            }
            applySortArrows();
            prefs.put("sort.order", sortOrder);
            prefs.putBool("sort.asc", sortAsc);
            reload();
            e.consume();
        });
        // 列名放进 graphic（JavaFX 表头的 graphic 默认在文字左边，所以要自己排）
        column.setText("");
        column.setGraphic(head);
        column.setSortable(false);
        column.setMinWidth(minWidth);
        sortHeaders.add(new SortHeader(order, up, down));
        headerLabels.put(order, nameLabel);
        applySortArrows();
    }

    private void applySortArrows() {
        for (SortHeader h : sortHeaders) {
            boolean active = h.order.equals(sortOrder);
            setShown(h.up, active && sortAsc);
            setShown(h.down, active && !sortAsc);
            h.up.setTextFill(Theme.inkColor("#2f6fed"));
            h.down.setTextFill(Theme.inkColor("#2f6fed"));
        }
    }

    /** visible + managed 一起切，隐藏的箭头不占位。 */
    private static void setShown(javafx.scene.Node n, boolean show) {
        if (n == null) {
            return;
        }
        n.setVisible(show);
        n.setManaged(show);
    }

    private TableColumn<Model.Task, String> col(
            String name, double width, java.util.function.Function<Model.Task, String> getter) {
        TableColumn<Model.Task, String> c = new TableColumn<>(name);
        c.setPrefWidth(width);
        c.setSortable(false);
        c.setCellValueFactory(d ->
                new javafx.beans.property.SimpleStringProperty(getter.apply(d.getValue())));
        return c;
    }

    // ---------------- 查询 ----------------

    /** 「我的 / 我发布的」：按人员名单 0 号位（就是自己）的名字筛负责人 / 发布人，不再要求先填「我的名字」。 */
    private Button quickScope(String text, boolean byOwner) {
        Button b = new Button(text);
        b.getStyleClass().add("btn-ghost");
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setOnAction(e -> applyMyScope(byOwner));
        return b;
    }

    /** 「我的 / 我发布的」真正的筛选动作：负责人 / 发布人填成自己的名字（0 号位）。 */
    private void applyMyScope(boolean byOwner) {
        String me = svc.selfName();
        if (byOwner) {
            ownerField.setText(me);
        } else {
            requesterField.setText(me);
        }
        applyQuery();
    }

    /** 仅自动化预览用：直接按「我的」/「我发布的」筛一次（验证不弹窗、能查到自己）。 */
    public void previewMyScope(boolean byOwner) {
        applyMyScope(byOwner);
    }

    private TaskDao.Filter currentFilter() {
        // 下拉框改成“点查询才生效”，所以查询时先把当前选择同步成内部状态
        int si = statusFilter.getSelectionModel().getSelectedIndex();
        currentStatus = si > 0 && si < statusCodes.size() ? statusCodes.get(si) : ALL;
        int fi = folderFilter.getSelectionModel().getSelectedIndex();
        currentFolderId = fi > 0 && fi < folderIdsInFilter.size() ? folderIdsInFilter.get(fi) : 0;

        String order = sortOrder;
        boolean asc = sortAsc;

        // 搜索框里的字段语法：owner:张三 status:测试中 group:批次A cat:需求 branch:feature/x
        String keyword = searchField.getText() == null ? "" : searchField.getText().trim();
        String owner = ownerField.getText();
        String requester = requesterField.getText();
        String status = currentStatus;
        long folderId = currentFolderId;
        String category = currentCategoryCode();
        String branch = currentBranchCode();
        if (keyword.indexOf(':') > 0) {
            StringBuilder rest = new StringBuilder();
            for (String tok : keyword.split("\\s+")) {
                int c = tok.indexOf(':');
                if (c <= 0 || c == tok.length() - 1) {
                    rest.append(tok).append(' ');
                    continue;
                }
                String k = tok.substring(0, c).toLowerCase(java.util.Locale.ROOT);
                String v = tok.substring(c + 1);
                switch (k) {
                    case "owner", "负责人" -> owner = v;
                    case "req", "requester", "发布人", "提报人" -> requester = v;
                    case "status", "状态" -> {
                        String code = statusCodeByName(v);
                        if (code == null) {
                            rest.append(tok).append(' ');
                        } else {
                            status = code;
                        }
                    }
                    case "group", "folder", "组", "任务组" -> {
                        long id = folderIdByName(v);
                        if (id <= 0) {
                            rest.append(tok).append(' ');
                        } else {
                            folderId = id;
                        }
                    }
                    case "cat", "category", "类别" -> {
                        String code = dictCodeByName(TaskService.DICT_CATEGORY, v);
                        if (code == null) {
                            rest.append(tok).append(' ');
                        } else {
                            category = code;
                        }
                    }
                    case "branch", "tag", "分支", "标签" -> branch = v;
                    default -> rest.append(tok).append(' ');
                }
            }
            keyword = rest.toString().trim();
        }

        // 有搜索词就不要再按“隐藏已完成”过滤：用户是拿着名字来找那条任务的，
        // 它恰好已经完成，列表却空了，只会让人以为数据没了。状态筛选仍是显式条件，照旧生效。
        searchActive = !keyword.isEmpty();
        return new TaskDao.Filter(
                keyword,
                requester,
                dateOrEmpty(dateFrom),
                dateOrEmpty(dateTo),
                status,
                folderId,
                showDone.isSelected() || searchActive || (queryTouched && status.isBlank()),
                order,
                asc,
                category,
                branch,
                onlyOverdue.isSelected(),
                true,
                owner);
    }

    /** 状态名（或码）反查状态码，找不到返回 null。 */
    private String statusCodeByName(String name) {
        for (Model.DictItem it : svc.dict(TaskService.DICT_TASK_STATUS)) {
            if (it.code().equalsIgnoreCase(name) || it.name().equalsIgnoreCase(name)) {
                return it.code();
            }
        }
        for (String code : Statuses.BOARD) {
            if (code.equalsIgnoreCase(name) || svc.statusName(code).equalsIgnoreCase(name)) {
                return code;
            }
        }
        if (Statuses.BLOCKED.equalsIgnoreCase(name) || svc.statusName(Statuses.BLOCKED).equalsIgnoreCase(name)) {
            return Statuses.BLOCKED;
        }
        if (Statuses.CANCELED.equalsIgnoreCase(name) || svc.statusName(Statuses.CANCELED).equalsIgnoreCase(name)) {
            return Statuses.CANCELED;
        }
        // 老用户记的是改名前的说法，搜索框里还得认
        switch (name) {
            case "开发中": return Statuses.DEV;
            case "自测中": return Statuses.SELF_TEST;
            case "待提测": return Statuses.WAIT_SUBMIT;
            case "待提交": return Statuses.WAIT_SUBMIT;
            case "测试中": return Statuses.TESTING;
            case "修复中": return Statuses.FIXING;
            case "待验收": return Statuses.WAIT_ACCEPT;
            default: return null;
        }
    }

    /** 字典名反查码值（类别下拉用的就是码）。 */
    private String dictCodeByName(String kind, String name) {
        for (Model.DictItem it : svc.dict(kind)) {
            if (it.name().equalsIgnoreCase(name) || it.code().equalsIgnoreCase(name)) {
                return it.code();
            }
        }
        return null;
    }

    /** 任务组名反查 id（找不到返回 0）。 */
    private long folderIdByName(String name) {
        for (Model.Folder f : svc.folders()) {
            if (f.name().equalsIgnoreCase(name)) {
                return f.id();
            }
        }
        return 0;
    }

    /** 分支下拉：第一项“全部”，其余按名称显示、按名称取值（分支在任务里存的就是名字）。 */
    private void fillBranchFilter() {
        String keep = branchFilter.getValue();
        List<String> names = new java.util.ArrayList<>();
        names.add("全部");
        branchCodes.clear();
        branchCodes.add("");
        for (Model.DictItem it : svc.dict(TaskService.DICT_BRANCH)) {
            names.add(it.name());
            branchCodes.add(it.name());
        }
        branchFilter.getItems().setAll(names);
        branchFilter.setValue(keep != null && names.contains(keep) ? keep : "全部");
    }

    private String currentBranchCode() {
        String v = branchFilter.getValue();
        return v == null || v.isBlank() || "全部".equals(v) ? "" : v;
    }

    /** 查询按钮 / 输入框回车：先去掉首尾空格并回写，再重新查。 */
    private void applyQuery() {
        queryTouched = true;
        trimTaskInputs();
        markInvalid(dateFrom);
        markInvalid(dateTo);
        selectedId = null;
        taskPageIndex = 0;
        reload();
        saveViewState();
    }

    /**
     * 记住当前视图（筛选 + 排序）。台账每天打开就要用，一重启回到“全部”等于每天重挑一遍。
     */
    private void saveViewState() {
        prefs.putBool("view.saved", true);
        prefs.put("view.keyword", searchField.getText());
        prefs.put("view.requester", requesterField.getText());
        prefs.put("view.owner", ownerField.getText());
        prefs.put("view.branch", branchFilter.getValue());
        prefs.put("view.category", categoryFilter.getValue());
        prefs.put("view.from", dateFrom.getText());
        prefs.put("view.to", dateTo.getText());
        prefs.put("view.status", currentStatus);
        prefs.put("view.folder", String.valueOf(currentFolderId));
        prefs.putBool("view.overdue", onlyOverdue.isSelected());
        prefs.putBool("view.noplan", noPlanOnly.isSelected());
        prefs.putBool("view.done", showDone.isSelected());
        prefs.put("view.order", sortOrder);
        prefs.putBool("view.asc", sortAsc);
    }

    /** 启动时还原上次的视图；没存过就保持默认的“全部”。 */
    private void restoreViewState() {
        if (!prefs.getBool("view.saved", false)) {
            return;
        }
        searchField.setText(prefs.get("view.keyword", ""));
        requesterField.setText(prefs.get("view.requester", ""));
        ownerField.setText(prefs.get("view.owner", ""));
        dateFrom.setText(prefs.get("view.from", ""));
        dateTo.setText(prefs.get("view.to", ""));
        pickCombo(branchFilter, prefs.get("view.branch", ""));
        pickCombo(categoryFilter, prefs.get("view.category", ""));

        String st = prefs.get("view.status", ALL);
        for (int i = 0; i < statusCodes.size() && i < statusFilter.getItems().size(); i++) {
            if (statusCodes.get(i).equals(st)) {
                statusFilter.getSelectionModel().select(i);
                break;
            }
        }
        long fid;
        try {
            fid = Long.parseLong(prefs.get("view.folder", "0"));
        } catch (NumberFormatException e) {
            fid = 0;
        }
        for (int i = 0; i < folderIdsInFilter.size() && i < folderFilter.getItems().size(); i++) {
            if (folderIdsInFilter.get(i) == fid) {
                folderFilter.getSelectionModel().select(i);
                break;
            }
        }
        onlyOverdue.setSelected(prefs.getBool("view.overdue", false));
        noPlanOnly.setSelected(prefs.getBool("view.noplan", false));
        showDone.setSelected(prefs.getBool("view.done", false));
        String order = prefs.get("view.order", "created");
        if (order != null && !order.isBlank()) {
            sortOrder = order;
            sortAsc = prefs.getBool("view.asc", false);
        }
        taskPageIndex = 0;
        reload();
    }

    private static void pickCombo(javafx.scene.control.ComboBox<String> cb, String value) {
        if (value == null || value.isBlank()) {
            if (!cb.getItems().isEmpty()) {
                cb.getSelectionModel().select(0);
            }
            return;
        }
        if (cb.getItems().contains(value)) {
            cb.setValue(value);
        }
    }

    /** 所有输入框提交前去掉前后空格，并写回控件（看得见，不会影响后续输入）。 */
    private void trimTaskInputs() {
        for (TextField f : new TextField[]{searchField, requesterField, ownerField, dateFrom, dateTo}) {
            String t = f.getText();
            if (t != null && !t.equals(t.trim())) {
                f.setText(t.trim());
            }
        }
    }

    private void clearTaskFilters() {
        suppressReload = true;
        try {
            searchField.clear();
            requesterField.clear();
            ownerField.clear();
            dateFrom.clear();
            dateTo.clear();
            showDone.setSelected(false);
            onlyOverdue.setSelected(false);
            noPlanOnly.setSelected(false);
            queryTouched = false;
            branchFilter.getSelectionModel().selectFirst();
            sortOrder = "created";
            sortAsc = false;
            applySortArrows();
            categoryFilter.getSelectionModel().selectFirst();
            statusFilter.getSelectionModel().selectFirst();
            folderFilter.getSelectionModel().selectFirst();
            currentStatus = ALL;
            currentFolderId = 0;
            selectedId = null;
        } finally {
            suppressReload = false;
        }
        taskPageIndex = 0;
        reload();
    }

    /** 类别下拉：第一项是"全部"（空 code），其余按名称显示、按 code 筛选。 */
    private boolean fillingCategory;

    private void fillCategoryFilter() {
        if (fillingCategory) {
            return;
        }
        fillingCategory = true;
        try {
            String keep = categoryFilter.getValue();
            List<String> names = new java.util.ArrayList<>();
            names.add("全部");
            for (Model.DictItem it : svc.dict(TaskService.DICT_CATEGORY)) {
                names.add(it.name());
            }
            categoryFilter.getItems().setAll(names);
            categoryFilter.setValue(keep != null && names.contains(keep) ? keep : "全部");
        } finally {
            fillingCategory = false;
        }
    }

    private String currentCategoryCode() {
        String v = categoryFilter.getValue();
        if (v == null || v.isBlank() || "全部".equals(v)) {
            return "";
        }
        for (Model.DictItem it : svc.dict(TaskService.DICT_CATEGORY)) {
            if (it.name().equals(v)) {
                return it.code();
            }
        }
        return "";
    }

    /** 当前选中的任务组，用于新建任务时预填属性。 */
    private Model.Folder currentFolder() {
        if (currentFolderId <= 0) {
            return null;
        }
        return svc.folder(currentFolderId);
    }

    /** 重新查询列表，并刷新筛选下拉里的实时数量。 */
    public void reload() {
        TaskDao.Filter f = currentFilter();
        lastReloadFilter = f;

        // 在详情里勾清单、改字段都会回来触发一次 reload，而 applyPage 会把表格滚回页首。
        // 先把当前关注的那一行记下来，刷完再滚回去，不然关掉详情就找不到刚看的那条了。
        int anchor = -1;
        if (table != null && selectedId != null) {
            List<Model.Task> shown = table.getItems();
            for (int i = 0; i < shown.size(); i++) {
                if (shown.get(i).id() == selectedId) {
                    anchor = i;
                    break;
                }
            }
        }

        // 数据一变，桌面组件上的清单也跟着变，不用等它自己那 60 秒
        if (widget != null) {
            widget.refreshIfShowing();
        }

        List<Model.Folder> folders = svc.folders();
        Map<String, Integer> counts = svc.statusCounts(f);
        fillFilters(folders);
        syncFolderColumn();

        List<Model.Task> list = svc.tasks(f);
        // 未排期在内存里再筛一遍：分页本来也是内存分页，没必要为它改 SQL 过滤链
        if (noPlanOnly.isSelected()) {
            List<Model.Task> onlyNoPlan = new java.util.ArrayList<>();
            for (Model.Task t : list) {
                if (t.planEnd() == null || t.planEnd().isBlank()) {
                    onlyNoPlan.add(t);
                }
            }
            list = onlyNoPlan;
        }
        taskAll.setAll(list);
        // 清单进度与附件数一次性算好，行列渲染只查内存
        checkProgress = svc.checkProgress();
        attachNames = svc.attachmentNames(TaskService.OWNER_TASK);
        applyTaskPage();
        // 空表提示按“库里有没有数据”分开：筛不出来就给一句话，真没建过才给引导卡
        if (list.isEmpty()) {
            applyEmptyListPlaceholder();
        }
        // 清单进度这类“先算好再显示”的列不挂在任务对象上，换了数据也不会自动重绘，
        // 显式刷一次，免得详情里勾完清单回来列表还写着旧进度
        if (table != null) {
            table.refresh();
        }
        if (boardMode && boardView != null) {
            boardView.setBadges(checkProgress, attachNames);
            boardView.render(list);
        }

        String scope = currentStatus.isBlank() ? "全部" : svc.statusName(currentStatus);
        String folderScope = currentFolderId > 0
                ? "「" + blankTo(currentFolder() == null ? null : currentFolder().name()) + "」· "
                : "";
        String hidden = "";
        if (!showDone.isSelected() && !searchActive && currentStatus.isBlank()) {
            int done = counts.getOrDefault(Statuses.DONE, 0);
            if (done > 0) {
                hidden = "（另有已完成 " + done + " 条未显示）";
            }
        }
        int late = 0;
        for (Model.Task t : list) {
            if (t.overdue()) {
                late++;
            }
        }
        summary.setText(folderScope + scope + (noPlanOnly.isSelected() ? " · 未排期" : "")
                + " · " + list.size() + " 条"
                + (late > 0 ? " · 逾期 " + late + " 条" : "") + hidden);

        // 状态栏两个快捷块用全库口径（不受当前筛选影响），点一下才去筛
        int allLate = svc.overdueCount();
        hasLate = allLate > 0;
        lateChip.setText("逾期 " + allLate + " 条");
        int due = svc.dueTodayCount();
        hasToday = due > 0;
        todayChip.setText("今日到期 " + due + " 条");
        refreshProgressChip();
        refreshBackupChip();
        // 显不显示还要看窗口宽度：窄窗口里这两个块会被挤成“逾…”不如不显示
        applyCompact(lastWidth > 0 ? lastWidth : Double.MAX_VALUE);

        if (selectedId != null) {
            for (Model.Task t : list) {
                if (t.id() == selectedId) {
                    table.getSelectionModel().select(t);
                    break;
                }
            }
        }
        // 回到刚才那一行附近：往上留一行，能看出上下文
        if (anchor > 0 && anchor < table.getItems().size()) {
            table.scrollTo(Math.max(0, anchor - 1));
        }
    }

    /**
     * 状态 / 任务组两个下拉的选项（不带条数），并尽量保留当前选中项。
     * 选项都由字典生成，设置里增删改名后这里跟着变。
     * 重建选项会触发 value 变化，用 fillingFilters 挡住。
     */
    private void fillFilters(List<Model.Folder> folders) {
        if (fillingFilters) {
            return;
        }
        fillingFilters = true;
        try {
            int keepStatus = Math.max(0, statusFilter.getSelectionModel().getSelectedIndex());
            List<String> statusItems = new java.util.ArrayList<>();
            statusCodes.clear();
            statusCodes.add("");
            statusItems.add("全部");
            for (Model.DictItem it : svc.dict(TaskService.DICT_TASK_STATUS)) {
                statusCodes.add(it.code());
                statusItems.add(it.name());
            }
            statusFilter.getItems().setAll(statusItems);
            statusFilter.getSelectionModel().select(keepStatus < statusItems.size() ? keepStatus : 0);

            int keepFolder = Math.max(0, folderFilter.getSelectionModel().getSelectedIndex());
            List<String> folderItems = new java.util.ArrayList<>();
            folderIdsInFilter.clear();
            folderIdsInFilter.add(0L);
            folderItems.add("全部");
            for (Model.Folder fd : folders) {
                folderIdsInFilter.add(fd.id());
                folderItems.add(fd.name());
            }
            folderFilter.getItems().setAll(folderItems);
            folderFilter.getSelectionModel().select(keepFolder < folderItems.size() ? keepFolder : 0);
        } finally {
            fillingFilters = false;
        }
    }

    /** 启动时选中第一行，方便直接双击。 */
    /** 选中某个任务组（0 = 全部任务组）。给截图验证与外部入口复用。 */
    public void selectFolder(long folderId) {
        this.currentFolderId = folderId;
        this.selectedId = null;
        if (folderId > 0) {
            fillFilters(svc.folders());
            for (int i = 1; i < folderIdsInFilter.size(); i++) {
                if (folderIdsInFilter.get(i) == folderId) {
                    fillingFilters = true;
                    try {
                        folderFilter.getSelectionModel().select(i);
                    } finally {
                        fillingFilters = false;
                    }
                    break;
                }
            }
        }
        taskPageIndex = 0;
        reload();
    }

    /** 自动化预览用：直接跳到任务列表的第 N 页（从 0 开始）。 */
    public void setTaskPageIndex(int idx) {
        taskPageIndex = Math.max(idx, 0);
        applyTaskPage();
    }

    /** 自动化预览用：改每页条数。 */
    public void setTaskPageSize(int size) {
        taskPageSize.setValue(size);
    }

    /** 自动化预览用：把表格滚到第 N 行，用来截“滚到底”的画面。 */
    public void scrollTasksTo(int rowIdx) {
        table.scrollTo(Math.max(0, Math.min(rowIdx, table.getItems().size() - 1)));
    }

    /** 自动化预览用：按当前筛选打开统计弹窗。 */
    public void previewStats() {
        Dialogs.stats(svc, lastReloadFilter == null ? currentFilter() : lastReloadFilter);
    }

    /** 自动化预览用：打开指定任务组详情。 */
    public void previewFolderView(long folderId) {
        Model.Folder f = svc.folder(folderId);
        if (f != null) {
            Dialogs.viewFolder(svc, f);
        }
    }

    /** 自动化预览用：切到回收站页；可选选到「已删除任务组」页签。 */
    public void previewRecycle() {
        showRecyclePage();
        if ("folders".equals(System.getProperty("taskflow.preview.recycle.tab"))
                && recyclePage != null) {
            recyclePage.selectFolderTab();
        }
    }

    /** 自动化预览用：走一遍「备份还原 ▸ 备份」的确认框（配 -Dtaskflow.screenshot.confirm）。 */
    public void previewBackupNow() {
        settingsPage.backupNowDialog();
    }

    public void selectFirst() {
        if (!table.getItems().isEmpty()) {
            table.getSelectionModel().selectFirst();
        }
    }

    private void openDetail(Model.Task t) {
        selectedId = t.id();
        // 把当前页顺序传进去，详情弹窗里可以按 ‹ / › 或左右方向键连续看
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (Model.Task it : table.getItems()) {
            ids.add(it.id());
        }
        if (!ids.contains(t.id())) {
            ids.add(t.id());
        }
        TaskDetailDialog.open(getScene() == null ? null : getScene().getWindow(), svc, t.id(), ids,
                this::reload, true);
    }

    /**
     * 把文件拖到某一行上，直接挂成这条任务的附件。
     *
     * <p>原来只有进详情才能拖附件，但“这张截图该挂到哪条任务”这件事，
     * 在列表上看着做比打开每一条去拖顺手得多。拖过时整行高亮，松手即挂。
     */
    private void attachDropTarget(javafx.scene.control.TableRow<Model.Task> row) {
        row.setOnDragOver(e -> {
            if (row.getItem() != null && e.getDragboard().hasFiles()) {
                e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
                if (!row.getStyleClass().contains("row-drop")) {
                    row.getStyleClass().add("row-drop");
                }
                e.consume();
            }
        });
        row.setOnDragExited(e -> row.getStyleClass().remove("row-drop"));
        row.setOnDragDropped(e -> {
            row.getStyleClass().remove("row-drop");
            Model.Task t = row.getItem();
            javafx.scene.input.Dragboard db = e.getDragboard();
            if (t == null || !db.hasFiles()) {
                return;
            }
            int ok = 0;
            String firstError = null;
            for (java.io.File f : db.getFiles()) {
                try {
                    svc.addAttachment(TaskService.OWNER_TASK, t.id(), f.toPath());
                    ok++;
                } catch (Exception ex) {
                    if (firstError == null) {
                        firstError = f.getName() + "：" + ex.getMessage();
                    }
                }
            }
            e.setDropCompleted(ok > 0);
            if (ok > 0) {
                reload();
                Dialogs.info("已给「" + t.title() + "」挂上 " + ok + " 个附件"
                        + (firstError == null ? "。" : ("。\n有文件没挂上 —— " + firstError)));
            } else if (firstError != null) {
                Dialogs.info("附件没挂上：" + firstError);
            }
            e.consume();
        });
    }

    /** 任务组行同样支持拖文件挂附件：组里常挂需求文档、验收单、合同扫描件。 */
    private void attachDropTargetFolder(javafx.scene.control.TableRow<Model.Folder> row) {
        row.setOnDragOver(e -> {
            if (row.getItem() != null && e.getDragboard().hasFiles()) {
                e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
                if (!row.getStyleClass().contains("row-drop")) {
                    row.getStyleClass().add("row-drop");
                }
                e.consume();
            }
        });
        row.setOnDragExited(e -> row.getStyleClass().remove("row-drop"));
        row.setOnDragDropped(e -> {
            row.getStyleClass().remove("row-drop");
            Model.Folder f = row.getItem();
            javafx.scene.input.Dragboard db = e.getDragboard();
            if (f == null || !db.hasFiles()) {
                return;
            }
            int ok = 0;
            String firstError = null;
            for (java.io.File file : db.getFiles()) {
                try {
                    svc.addAttachment(TaskService.OWNER_FOLDER, f.id(), file.toPath());
                    ok++;
                } catch (Exception ex) {
                    if (firstError == null) {
                        firstError = file.getName() + "：" + ex.getMessage();
                    }
                }
            }
            e.setDropCompleted(ok > 0);
            if (ok > 0) {
                reloadFolders();
                Dialogs.info("已给「" + f.name() + "」挂上 " + ok + " 个附件"
                        + (firstError == null ? "。" : ("。\n有文件没挂上 —— " + firstError)));
            } else if (firstError != null) {
                Dialogs.info("附件没挂上：" + firstError);
            }
            e.consume();
        });
    }

    // ---------------- 星标 ----------------

    private static final String KEY_STARS = "star.ids";

    private void loadStarred() {
        starredIds.clear();
        String raw = prefs.get(KEY_STARS, "");
        if (raw == null || raw.isBlank()) {
            return;
        }
        for (String s : raw.split(",")) {
            String v = s.trim();
            if (v.isEmpty()) {
                continue;
            }
            try {
                starredIds.add(Long.parseLong(v));
            } catch (NumberFormatException ignore) {
                // 偏好文件里偶尔有脏数据，跳过就行，不影响启动
            }
        }
    }

    private void saveStarred() {
        StringBuilder sb = new StringBuilder();
        for (Long id : starredIds) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        prefs.put(KEY_STARS, sb.toString());
    }

    private void toggleStar(Model.Task t) {
        if (starredIds.contains(t.id())) {
            starredIds.remove(t.id());
        } else {
            starredIds.add(t.id());
        }
        saveStarred();
    }

    /** 任务行右键菜单：查看 / 编辑 / 删除 / 标记（标记就是设置里的任务状态下拉）。 */
    private ContextMenu taskMenu(TableRow<Model.Task> row) {
        Model.Task t = row.getItem();
        ContextMenu menu = new ContextMenu();

        MenuItem view = new MenuItem("查看");
        view.setOnAction(e -> openDetail(t));

        MenuItem edit = new MenuItem("编辑");
        edit.setOnAction(e -> {
            if (Dialogs.editTask(svc, t)) {
                reload();
            }
        });

        MenuItem copy = new MenuItem("复制任务");
        copy.setOnAction(e -> duplicateTask(t));

        MenuItem star = new MenuItem(starredIds.contains(t.id()) ? "★ 取消星标" : "☆ 标星关注");
        star.setOnAction(e -> {
            toggleStar(t);
            reload();
            summary.setText(starredIds.contains(t.id())
                    ? "已标星「" + t.title() + "」，可从 顶栏 统计 → ★ 星标任务 集中查看"
                    : "已取消星标「" + t.title() + "」");
        });

        // 快捷改期：逾期一天时最常见的动作就是“往后挪一天”，走编辑弹窗改一个日期太重
        javafx.scene.control.Menu reschedule = new javafx.scene.control.Menu("快捷改期");
        java.time.LocalDate today0 = java.time.LocalDate.now();
        java.time.LocalDate thisFriday = today0.with(
                java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.FRIDAY));
        java.time.LocalDate nextMonday = today0.with(
                java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY));
        java.util.LinkedHashMap<String, java.time.LocalDate> picks = new java.util.LinkedHashMap<>();
        picks.put("明天到期", today0.plusDays(1));
        picks.put("后天到期", today0.plusDays(2));
        picks.put("顺延 3 天", today0.plusDays(3));
        picks.put("本周五到期", thisFriday);
        picks.put("下周一到期", nextMonday);
        picks.forEach((label, day) -> {
            MenuItem mi = new MenuItem(label + "（" + day + "）");
            mi.setOnAction(ev -> {
                try {
                    svc.bulkSetPlanEnd(java.util.List.of(t.id()), day.toString());
                    reload();
                    summary.setText("「" + t.title() + "」的计划完成日改为 " + day);
                } catch (com.taskflow.core.DomainException ex) {
                    Dialogs.error(ex.getMessage());
                }
            });
            reschedule.getItems().add(mi);
        });
        boolean closed = "DONE".equals(t.status()) || "CANCELED".equals(t.status());
        reschedule.setDisable(closed);

        // 循环任务：周会、月报、季度复盘这类固定重复的事，完成时自动生成下一次
        javafx.scene.control.Menu recur = new javafx.scene.control.Menu("重复");
        String curRule = svc.recurRule(t.id());
        javafx.scene.control.ToggleGroup rg = new javafx.scene.control.ToggleGroup();
        for (String r : TaskService.RECUR_RULES) {
            boolean cur = (curRule == null || curRule.isBlank())
                    ? TaskService.RECUR_NONE.equals(r)
                    : r.equalsIgnoreCase(curRule.trim());
            javafx.scene.control.RadioMenuItem ri =
                    new javafx.scene.control.RadioMenuItem(TaskService.recurLabel(r));
            ri.setToggleGroup(rg);
            ri.setSelected(cur);
            ri.setOnAction(ev -> {
                svc.setRecur(t.id(), r);
                reload();
                summary.setText(TaskService.RECUR_NONE.equals(r)
                        ? "「" + t.title() + "」已取消重复"
                        : "「" + t.title() + "」设为" + TaskService.recurLabel(r) + "重复，完成后自动生成下一次");
            });
            recur.getItems().add(ri);
        }

        MenuItem del = new MenuItem("删除");
        del.setOnAction(e -> deleteTask(t));

        // 手滑点错状态是高频事故：状态日志里就有上一条，直接回退，不用自己回忆该退回哪儿
        String prev = previousStatus(t.id());
        MenuItem undo = new MenuItem(prev == null
                ? "回退到上一状态（无记录）"
                : "回退到上一状态：" + svc.statusName(prev));
        undo.setDisable(prev == null);
        undo.setOnAction(e -> {
            if (!Dialogs.confirm("把「" + t.title() + "」从 " + svc.statusName(t.status())
                    + " 退回 " + svc.statusName(prev) + "？\n会在流转记录里留一条“回退”备注。")) {
                return;
            }
            try {
                svc.markStatus(t.id(), prev, "回退到上一状态");
                reload();
            } catch (com.taskflow.core.DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });

        // 状态也平铺成一层：任务状态多，一级菜单里直接看到当前状态并一键切换，
        // 比“标记 ▸”悬停展开少一次操作，也不会因为移开鼠标把菜单点丢。
        menu.getItems().addAll(view, edit, copy, star, reschedule, recur, undo, del,
                new javafx.scene.control.SeparatorMenuItem());
        for (Model.DictItem it : svc.dict(TaskService.DICT_TASK_STATUS)) {
            boolean cur = it.code().equals(t.status());
            MenuItem mi = new MenuItem((cur ? "✓ " : "") + "标记为" + it.name());
            mi.setOnAction(e -> markTask(t, it.code()));
            if (cur) {
                mi.setDisable(true);
            }
            menu.getItems().add(mi);
        }
        return menu;
    }

    /** 自动化预览用：返回任务列表第一行的右键菜单（不弹出）。 */
    public ContextMenu demoTaskMenu() {
        for (Node n : table.lookupAll(".table-row-cell")) {
            if (n instanceof TableRow<?> r && !r.isEmpty()) {
                @SuppressWarnings("unchecked")
                TableRow<Model.Task> tr = (TableRow<Model.Task>) r;
                return taskMenu(tr);
            }
        }
        return null;
    }

    /** 自动化预览用：把第一行的右键菜单真的弹出来（配合 -Dtaskflow.screenshot.taskMenu）。 */
    public void previewTaskMenu() {
        showTaskPage();
        table.applyCss();
        table.layout();
        ContextMenu m = demoTaskMenu();
        if (m == null) {
            System.out.println("[Preview] 没找到任务行，右键菜单无法演示");
            javafx.application.Platform.exit();
            return;
        }
        javafx.geometry.Bounds b = table.localToScreen(table.getBoundsInLocal());
        double x = b == null ? 300 : b.getMinX() + 120;
        double y = b == null ? 240 : b.getMinY() + 120;
        m.show(table, x, y);
        // 菜单在独立 popup 里，scene 快照抓不到，只能整屏截
        Screenshot.captureScreen(System.getProperty("taskflow.screenshot.taskMenu"), 900);
    }

    /** 自动化预览用：选中前几条任务后弹出「批量改优先级」。 */
    public void previewBatchPriority() {
        showTaskPage();
        table.getSelectionModel().clearSelection();
        for (int i = 0; i < Math.min(3, table.getItems().size()); i++) {
            table.getSelectionModel().select(i);
        }
        batchPriority();
    }

    /** 自动化预览用：返回设置页表格第一行的右键菜单（不弹出）。 */
    public ContextMenu demoSettingsMenu() {
        return settingsPage == null ? null : settingsPage.demoRowMenu();
    }

    /** 这条任务最近一次状态变化前的状态；没有记录返回 null。 */
    private String previousStatus(long taskId) {
        java.util.List<Model.StatusLog> logs = svc.history(taskId);
        if (logs.isEmpty()) {
            return null;
        }
        Model.StatusLog last = logs.get(0); // DAO 按 id 倒序，第一条就是最近一次变化
        String from = last.fromStatus();
        if (from == null || from.isBlank() || from.equals(last.toStatus())) {
            return null;
        }
        return from;
    }

    private void markTask(Model.Task t, String status) {
        if (status.equals(t.status())) {
            return;
        }
        try {
            String rule = svc.recurRule(t.id());
            svc.markStatus(t.id(), status, null);
            reload();
            // 循环任务完成时会自动生成下一次，这里顺口告诉一声，不然用户不知道多了条
            if (com.taskflow.core.Statuses.DONE.equals(status) && rule != null
                    && !rule.isBlank() && !TaskService.RECUR_NONE.equalsIgnoreCase(rule.trim())) {
                summary.setText("已完成「" + t.title() + "」，并按" + TaskService.recurLabel(rule)
                        + "自动生成了下一次");
            }
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    private void duplicateTask(Model.Task t) {
        try {
            long newId = svc.duplicateTask(t.id());
            reload();
            summary.setText("已复制为新任务（状态：待开始），可在列表中编辑：#" + newId);
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    private void deleteTask(Model.Task t) {
        if (!Dialogs.confirm("确认删除任务「" + t.title() + "」？\n"
                + "删除后进入「回收站」，可恢复；流转记录、问题与附件都会保留。")) {
            return;
        }
        try {
            svc.deleteTask(t.id());
            reload();
        } catch (com.taskflow.core.DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    // ---------------- 小工具 ----------------

    private String dateOrEmpty(TextField f) {
        String s = f.getText() == null ? "" : f.getText().trim();
        return s.matches("\\d{4}-\\d{2}-\\d{2}") ? s : "";
    }

    private void markInvalid(TextField f) {
        String s = f.getText() == null ? "" : f.getText().trim();
        boolean bad = !s.isEmpty() && !s.matches("\\d{4}-\\d{2}-\\d{2}");
        f.setStyle(bad ? "-fx-border-color: #e5484d; -fx-border-radius: 6;" : "");
    }

    /** 是不是能当日期用的字符串（列表里给脏数据打标用，只认前 10 位）。 */
    private static boolean looksLikeDate(String v) {
        if (v == null || v.length() < 10) {
            return false;
        }
        try {
            java.time.LocalDate.parse(v.substring(0, 10));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String planText(Model.Task t) {
        String d = t.planEnd();
        if (d == null || d.isBlank()) {
            return "-";
        }
        return d.length() >= 10 ? d.substring(0, 10) : d;
    }

    /** 逾期天数：计划完成日到今天的天数差（非日期格式返回 0）。 */
    private static long daysLate(String planEnd) {
        try {
            java.time.LocalDate d = java.time.LocalDate.parse(planEnd.substring(0, 10));
            return Math.max(0, java.time.temporal.ChronoUnit.DAYS.between(d, java.time.LocalDate.now()));
        } catch (Exception e) {
            return 0;
        }
    }

    private String blankTo(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }
}












