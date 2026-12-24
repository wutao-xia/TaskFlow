package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.core.Statuses;
import com.taskflow.service.TaskService;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 看板视图：一列一个状态，卡片拖到别的列就改状态。
 * 列按「设置 → 任务状态」里的字典生成，自定义状态也能直接出现在看板上；
 * 列表页的筛选条件同样生效（传进来的就是当前过滤结果）。
 */
final class BoardView {

    /** 单列最宽 / 最窄，窗口宽了就摊开，窄了就横向滚动。 */
    private static final double COL_MIN = 196;
    private static final double COL_MAX = 268;
    private static final int COL_CAP_DEFAULT = 24;
    /**
     * 单列最多画多少张卡。可在「设置 → 行为」里改（默认 24）。
     *
     * <p>一张卡要十来毫秒，一列 60 张就得等两秒多才出完，而看板本来是概览，
     * 滚三屏还看不到头的列用户也不会真去滚——那时候该加筛选了。但这是用户自己的机器、
     * 自己的习惯，所以给个旋钮，别写死：要 60 就把 60 还给他。
     */
    private int cap = COL_CAP_DEFAULT;
    /** 首帧每列先建几张：一屏大概就这么多，其余分帧补。 */
    private static final int FIRST_CELLS = 12;
    /** 每帧往一列里补几张。1 张：一张卡在已布局的场景里要十来毫秒，按张切才能守住帧率。 */
    private static final int CHUNK = 1;
    private static final double CARD_TITLE_W = 168;

    private final TaskService svc;
    private final Terms terms;
    private final Consumer<Model.Task> onOpen;
    private final Runnable onChanged;
    /** 列只画了前 N 条时，点「看全部」跳到列表并按这一列的状态筛。 */
    private final Consumer<String> onShowAll;

    private final ScrollPane scroll = new ScrollPane();
    private final HBox cols = new HBox(10);
    private final Label empty = new Label();

    private Map<Long, int[]> checkProgress = Map.of();
    private Map<Long, List<String>> attachNames = Map.of();

    // ── 分帧补卡：首帧只画看得见的，剩下的每帧补几张，界面不冻结 ──
    private int generation = 0;
    private final java.util.ArrayDeque<Runnable> pending = new java.util.ArrayDeque<>();
    private boolean pumping = false;
    // 用 AnimationTimer 而不是自己重启 PauseTransition：一帧一批，天然跟着屏幕刷新走，
    // 也不会出现「在 onFinished 里 playFromStart」这种边界情况导致补卡链断掉。
    private final javafx.animation.AnimationTimer tick = new javafx.animation.AnimationTimer() {
        @Override
        public void handle(long now) {
            step();
        }
    };

    BoardView(TaskService svc, Terms terms, Consumer<Model.Task> onOpen, Runnable onChanged,
              Consumer<String> onShowAll) {
        this.svc = svc;
        this.terms = terms;
        this.onOpen = onOpen;
        this.onChanged = onChanged;
        this.onShowAll = onShowAll;
        cols.setPadding(new Insets(12, 12, 12, 12));
        cols.setAlignment(Pos.TOP_LEFT);
        cols.setFillHeight(true);

        empty.getStyleClass().add("muted");
        empty.setText("当前筛选下没有" + terms.task());

        scroll.setContent(cols);
        scroll.setFitToHeight(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scroll.getStyleClass().add("kb-scroll");
    }

    /** 单列最多画几张卡：设置里改了下次重画就生效。 */
    void setCap(int n) {
        this.cap = Math.max(6, Math.min(200, n));
    }

    int cap() {
        return cap;
    }

    Node node() {
        return scroll;
    }

    /** 滚到最底部。自动化截图用：验证「只画前 N 条 · 其余看列表」这行提示确实接在卡片后面。 */
    void scrollToBottom() {
        // 内容高度是补卡过程中长出来的：先按最新高度量一遍再设 vvalue，
        // 并在下一帧（视口尺寸已定）再设一次，否则会被夹在旧的最大值上，看着像没滚到底
        cols.applyCss();
        cols.layout();
        scroll.applyCss();
        scroll.layout();
        scroll.setVvalue(1.0);
        javafx.application.Platform.runLater(() -> {
            scroll.applyCss();
            scroll.layout();
            scroll.setVvalue(1.0);
        });
    }

    /** 清单进度与附件数：列表那边算好了直接给，避免看板再查一遍库。 */
    void setBadges(Map<Long, int[]> checkProgress, Map<Long, List<String>> attachNames) {
        this.checkProgress = checkProgress == null ? Map.of() : checkProgress;
        this.attachNames = attachNames == null ? Map.of() : attachNames;
    }

    /** 用当前筛选结果重画整个看板。 */
    void render(List<Model.Task> tasks) {
        cols.getChildren().clear();
        // 新的一轮渲染：上一轮没补完的卡片全部作废（数据可能已经变了，继续补会补出旧内容）
        generation++;
        pending.clear();
        final int gen = generation;
        if (tasks == null || tasks.isEmpty()) {
            VBox box = new VBox(empty);
            box.setPadding(new Insets(24));
            cols.getChildren().add(box);
            return;
        }
        List<Model.DictItem> dict = svc.dict(TaskService.DICT_TASK_STATUS);
        List<Col> columns = new ArrayList<>();
        if (dict == null || dict.isEmpty()) {
            for (String code : Statuses.BOARD) {
                columns.add(new Col(code, Statuses.label(code), Statuses.color(code)));
            }
        } else {
            for (Model.DictItem it : dict) {
                columns.add(new Col(it.code(), it.name(), it.color()));
            }
        }
        // 字典里没有、但数据里存在的状态（改过字典的老数据）也补一列，别让任务在看板上凭空消失
        for (Model.Task t : tasks) {
            boolean known = false;
            for (Col c : columns) {
                if (c.code.equals(t.status())) {
                    known = true;
                    break;
                }
            }
            if (!known) {
                columns.add(new Col(t.status(), svc.statusName(t.status()),
                        Statuses.color(t.status())));
            }
        }

        for (Col c : columns) {
            VBox boxes = new VBox(8);
            boxes.setPadding(new Insets(8));
            boxes.setFillWidth(true);
            // 一列里上千条任务时没必要全画出来：一屏就看得到十几张卡，
            // 多画的既拖慢打开速度，也让人找不到最该先处理的那几张。
            List<Model.Task> mine = new ArrayList<>();
            for (Model.Task t : tasks) {
                if (c.code.equals(t.status())) {
                    mine.add(t);
                }
            }
            int late = 0;
            for (Model.Task t : mine) {
                if (t.overdue()) {
                    late++;
                }
            }
            // 逾期在前、其余按计划完成日升序：列头写着「逾期 N」，卡片得先让人看到逾期的
            mine.sort((x, y) -> {
                int o = Boolean.compare(y.overdue(), x.overdue());
                if (o != 0) {
                    return o;
                }
                String px = x.planEnd() == null || x.planEnd().isBlank() ? "9999-12-31" : x.planEnd();
                String py = y.planEnd() == null || y.planEnd().isBlank() ? "9999-12-31" : y.planEnd();
                int p = px.compareTo(py);
                return p != 0 ? p : Long.compare(x.id(), y.id());
            });
            int count = mine.size();
            int shown = Math.min(count, cap);
            // 首帧每列只建一屏能看到的量，剩下的分帧补：3000 条时 240 张卡一次性建出来要一秒多，
            // 这段时间窗口是空白/卡住的，而用户第一眼其实只看得到十来张。
            int first = Math.min(shown, FIRST_CELLS);
            for (int i = 0; i < first; i++) {
                boxes.getChildren().add(card(mine.get(i)));
            }
            if (count == 0) {
                Label hint = new Label("拖到这里");
                hint.getStyleClass().add("kb-empty");
                VBox holder = new VBox(hint);
                holder.setAlignment(Pos.CENTER);
                holder.setPadding(new Insets(18, 0, 18, 0));
                boxes.getChildren().add(holder);
            } else if (count > shown) {
                // 列头已经写着「396 条」，这里别再重复总数：列宽只有两百出头，
                // 长句子会被裁成「共 396 条，只画前 24 条 · 去 […」，看着像界面坏了
                javafx.scene.control.Hyperlink more = new javafx.scene.control.Hyperlink(
                        "只画前 " + shown + " 条 · 看全部 " + count + " 条");
                more.getStyleClass().add("kb-more");
                more.setWrapText(true);
                // 只放开 maxWidth，让 VBox 自己按列宽 resize；不能绑定 boxes.widthProperty()——
                // 一绑定，每补一张卡都会重算一次宽度，整列跟着重排，补卡速度从每秒六十张掉到三张
                more.setMaxWidth(Double.MAX_VALUE);
                // 点一下就去列表按这一列的状态筛出来，别让用户自己再挑一遍状态
                more.setOnAction(e -> {
                    if (onShowAll != null) {
                        onShowAll.accept(c.code);
                    }
                });
                // 补卡时它得在最后露出来，所以先占位不显示，免得「只画前 24 条」旁边还在长卡片
                more.setVisible(false);
                more.setManaged(false);
                boxes.getChildren().add(more);
                if (shown > first) {
                    pending.add(new Fill(gen, boxes, mine, first, shown, more));
                }
            } else if (shown > first) {
                pending.add(new Fill(gen, boxes, mine, first, shown, null));
            }
            c.build(boxes, count, late);
            cols.getChildren().add(c.wrap);
        }
        pump();
    }

    /** 一列的补卡任务：从 from 补到 end，补完再把「只画了前 N 条」的提示露出来。 */
    private final class Fill implements Runnable {
        final int gen;
        final VBox box;
        final List<Model.Task> src;
        final int end;
        final Node tail;
        int next;

        Fill(int gen, VBox box, List<Model.Task> src, int from, int end, Node tail) {
            this.gen = gen;
            this.box = box;
            this.src = src;
            this.next = from;
            this.end = end;
            this.tail = tail;
        }

        @Override
        public void run() {
            if (gen != generation) {
                return; // 已经开始新一轮渲染，这批卡过期了
            }
            int stop = Math.min(next + CHUNK, end);
            for (int i = next; i < stop; i++) {
                Node n = card(src.get(i));
                if (tail == null) {
                    box.getChildren().add(n);
                } else {
                    // 插在提示文字前面，别让「只画了前 60 条」跑到卡片上面去
                    box.getChildren().add(box.getChildren().size() - 1, n);
                }
            }
            next = stop;
            if (next < end) {
                pending.add(this); // 还没补完，排到队尾，让别的列也轮上
            } else if (tail != null) {
                tail.setManaged(true);
                tail.setVisible(true);
            }
        }
    }

    private void pump() {
        if (pumping) {
            return;
        }
        pumping = true;
        tick.start();
    }

    private void step() {
        // 每帧只花 12ms 补卡：建一张卡连带重排一列要十来毫秒，一帧塞太多会掉到 10fps，
        // 滚动就像卡住。剩下的留给下一帧，反正用户看到的只是底下继续长卡片。
        long deadline = System.nanoTime() + 12_000_000L;
        while (System.nanoTime() < deadline) {
            Runnable r = pending.poll();
            if (r == null) {
                pumping = false;
                tick.stop();
                return;
            }
            r.run();
        }
    }

    /** 一个状态列。 */
    private final class Col {
        final String code;
        final String name;
        final String color;
        final VBox wrap = new VBox(0);

        Col(String code, String name, String color) {
            this.code = code;
            this.name = name == null || name.isBlank() ? svc.statusName(code) : name;
            this.color = color == null || color.isBlank() ? Statuses.color(code) : color;
        }

        void build(VBox boxes, int count, int late) {
            Region dot = new Region();
            dot.setMinSize(8, 8);
            dot.setPrefSize(8, 8);
            dot.setMaxSize(8, 8);
            dot.setStyle("-fx-background-radius: 4; -fx-background-color: " + color + ";");

            Label title = new Label(name);
            title.getStyleClass().add("kb-col-title");
            HBox.setHgrow(title, Priority.ALWAYS);
            title.setMaxWidth(Double.MAX_VALUE);
            // 条数带上「条」字：列头「待开始  逾期 1  20」会被读成「逾期 120」
            Label num = new Label(count + " 条");
            num.getStyleClass().add("kb-col-count");

            Region gap = new Region();
            HBox.setHgrow(gap, Priority.ALWAYS);
            HBox head;
            if (late > 0) {
                // 列头只写着条数时，看不出这一列压了多少已经过期的
                Label lateLbl = new Label("逾期 " + late);
                lateLbl.getStyleClass().add("kb-col-late");
                // 和条数之间留出空隙，否则「逾期 201」和「395 条」会连成「201 395」
                lateLbl.setPadding(new Insets(0, 8, 0, 0));
                head = new HBox(6, dot, title, gap, lateLbl, num);
            } else {
                head = new HBox(6, dot, title, gap, num);
            }
            head.setAlignment(Pos.CENTER_LEFT);
            head.setPadding(new Insets(9, 10, 9, 10));
            head.getStyleClass().add("kb-col-head");
            if (count > cap) {
                // 列头写着全部条数，但图上只画得下前几十张，得有个地方说明白
                javafx.scene.control.Tooltip tip = new javafx.scene.control.Tooltip(
                        "本列共 " + count + " 条，图上按「逾期优先、计划完成日最近优先」画了前 "
                                + cap + " 条；要看全部请切到「列表」或加筛选。");
                tip.setWrapText(true);
                tip.setMaxWidth(280);
                javafx.scene.control.Tooltip.install(head, tip);
            }

            wrap.getStyleClass().add("kb-col");
            wrap.setMinWidth(COL_MIN);
            wrap.setPrefWidth(COL_MIN);
            wrap.setMaxWidth(COL_MAX);
            wrap.getChildren().addAll(head, boxes);
            VBox.setVgrow(boxes, Priority.ALWAYS);

            // 拖拽落点：整列都能接，高亮提示别让用户猜
            wrap.setOnDragOver(e -> {
                if (e.getDragboard().hasString() && e.getDragboard().getString().startsWith("task:")) {
                    e.acceptTransferModes(TransferMode.MOVE);
                    if (!wrap.getStyleClass().contains("kb-col-over")) {
                        wrap.getStyleClass().add("kb-col-over");
                    }
                }
                e.consume();
            });
            wrap.setOnDragExited(e -> wrap.getStyleClass().remove("kb-col-over"));
            wrap.setOnDragDropped(e -> {
                wrap.getStyleClass().remove("kb-col-over");
                Dragboard db = e.getDragboard();
                boolean ok = false;
                if (db.hasString() && db.getString().startsWith("task:")) {
                    long id = parseId(db.getString().substring(5));
                    if (id > 0) {
                        ok = move(id, code);
                    }
                }
                e.setDropCompleted(ok);
                e.consume();
            });
        }
    }

    private static long parseId(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /** 拖拽改状态：走 service 的 markStatus，流转记录、返工次数、任务组阶段都会跟着动。 */
    private boolean move(long taskId, String to) {
        try {
            svc.markStatus(taskId, to, "看板拖拽");
        } catch (RuntimeException ex) {
            Dialogs.error(ex.getMessage());
            return false;
        }
        onChanged.run();
        return true;
    }

    /** 一张任务卡。 */
    private Node card(Model.Task t) {
        Label pri = new Label(blankTo(t.priority(), "P2"));
        pri.getStyleClass().add("kb-pri");

        Label title = new Label(blankTo(t.title(), "未命名"));
        title.getStyleClass().add("kb-card-title");
        title.setWrapText(true);
        title.setMaxWidth(CARD_TITLE_W);

        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox top = new HBox(6, pri, title);
        top.setAlignment(Pos.TOP_LEFT);
        HBox.setHgrow(title, Priority.ALWAYS);

        VBox box = new VBox(6, top);
        // 卡片宽度由列宽决定，标题跟着卡片算，避免文字顶出卡片被裁成“…”或半个字
        title.maxWidthProperty().bind(box.widthProperty().subtract(52));
        box.getStyleClass().add("kb-card");
        if (t.overdue()) {
            box.getStyleClass().add("kb-card-late");
        }
        box.setPadding(new Insets(9, 10, 9, 10));
        box.setMaxWidth(Double.MAX_VALUE);
        // 卡片认得出自己是哪条任务：自动化校验补卡有没有重复、以后排查也好定位
        box.setUserData(t.id());

        List<String> meta = new ArrayList<>();
        if (!blankTo(t.owner(), "").isEmpty()) {
            meta.add(terms.owner() + " " + t.owner());
        }
        if (!blankTo(t.planEnd(), "").isEmpty()) {
            meta.add(t.planEnd());
        }
        if (!meta.isEmpty()) {
            Label line = new Label(String.join(" · ", meta));
            line.getStyleClass().add(t.overdue() ? "kb-card-late-text" : "kb-card-meta");
            box.getChildren().add(line);
        }
        if (!blankTo(t.folderName(), "").isEmpty()) {
            Label f = new Label(t.folderName());
            f.getStyleClass().add("kb-card-meta");
            f.maxWidthProperty().bind(box.widthProperty().subtract(24));
            box.getChildren().add(f);
        }

        // 右下角的小徽标：清单进度、附件数、返工/问题，能落到卡片上的信息就不点进去看
        HBox badges = new HBox(6);
        // 紧急度用徽标表示：日期那一行宽度不够，硬塞文字会被截成“（剩…”
        String dueBadge = dueBadge(t.planEnd());
        if (dueBadge != null) {
            badges.getChildren().add(badge(dueBadge, dueBadgeColor(t.planEnd())));
        }
        int[] cp = checkProgress.get(t.id());
        if (cp != null && cp.length >= 2 && cp[0] > 0) {
            badges.getChildren().add(badge(cp[1] + "/" + cp[0], "#067647"));
        }
        int att = attachNames.getOrDefault(t.id(), List.of()).size();
        if (att > 0) {
            badges.getChildren().add(badge("附件 " + att, "#2f6fed"));
        }
        if (t.reworkCount() > 0) {
            badges.getChildren().add(badge("返工 " + t.reworkCount(), "#b54708"));
        }
        if (t.openIssues() > 0) {
            badges.getChildren().add(badge("问题 " + t.openIssues(), "#b42318"));
        }
        if (!badges.getChildren().isEmpty()) {
            box.getChildren().add(badges);
        }

        box.setOnMouseClicked(e -> {
            if (e.getButton() == javafx.scene.input.MouseButton.PRIMARY) {
                onOpen.accept(t);
            }
        });
        box.setCursor(javafx.scene.Cursor.HAND);
        Tooltip.install(box, new Tooltip("单击看详情；按住拖到别的列＝改状态"));

        box.setOnDragDetected(e -> {
            Dragboard db = box.startDragAndDrop(TransferMode.MOVE);
            ClipboardContent cc = new ClipboardContent();
            cc.putString("task:" + t.id());
            db.setContent(cc);
            box.setOpacity(0.45);
            e.consume();
        });
        box.setOnDragDone(e -> box.setOpacity(1));

        // 右键：不离开看板也能改状态 / 复制
        ContextMenu menu = new ContextMenu();
        MenuItem open = new MenuItem("打开详情");
        open.setOnAction(e -> onOpen.accept(t));
        MenuItem done = new MenuItem(Statuses.DONE.equals(t.status()) ? "取消完成" : "标记完成");
        done.setOnAction(e -> {
            move(t.id(), Statuses.DONE.equals(t.status()) ? Statuses.TODO : Statuses.DONE);
        });
        MenuItem copy = new MenuItem("复制一条");
        copy.setOnAction(e -> {
            try {
                svc.duplicateTask(t.id());
                onChanged.run();
            } catch (RuntimeException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        menu.getItems().addAll(open, done, copy);
        box.setOnContextMenuRequested(e -> menu.show(box, e.getScreenX(), e.getScreenY()));

        return box;
    }

    private Label badge(String text, String color) {
        Label l = new Label(text);
        l.getStyleClass().add("kb-badge");
        l.setStyle("-fx-text-fill: " + color + ";");
        return l;
    }

    private static String blankTo(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s;
    }

    /** 卡片上的紧急度徽标文案：逾期 / 今天 / 3 天内才显示，更远的不干扰视线。 */
    private static String dueBadge(String planEnd) {
        long days = dueDays(planEnd);
        if (days == Long.MIN_VALUE) {
            return null;
        }
        if (days < 0) {
            return "逾期 " + (-days) + " 天";
        }
        if (days == 0) {
            return "今天交";
        }
        return days <= 3 ? "剩 " + days + " 天" : null;
    }

    private static String dueBadgeColor(String planEnd) {
        long days = dueDays(planEnd);
        if (days < 0) {
            return "#b42318";
        }
        return days == 0 ? "#b54708" : "#2f6fed";
    }

    /** 计划日距今天的天数；没填或格式不对返回 Long.MIN_VALUE。 */
    private static long dueDays(String planEnd) {
        String d = planEnd == null ? "" : planEnd.trim();
        if (d.length() < 10) {
            return Long.MIN_VALUE;
        }
        try {
            java.time.LocalDate pd = java.time.LocalDate.parse(d.substring(0, 10));
            return java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), pd);
        } catch (RuntimeException e) {
            return Long.MIN_VALUE;
        }
    }

    /** 自动化截图用：把看板滚到最左。 */
    void resetScroll() {
        scroll.setHvalue(0);
    }

    /** 看板里某状态列的卡片数（自检用）。 */
    int countIn(String status) {
        int n = 0;
        for (Node col : cols.getChildren()) {
            if (!(col instanceof VBox)) {
                continue;
            }
            VBox v = (VBox) col;
            if (v.getChildren().size() < 2) {
                continue;
            }
            Node head = v.getChildren().get(0);
            if (!(head instanceof HBox)) {
                continue;
            }
            String name = null;
            for (Node n2 : ((HBox) head).getChildren()) {
                if (n2 instanceof Label && !"kb-col-count".equals(style(n2))) {
                    name = ((Label) n2).getText();
                }
            }
            if (name != null && name.equals(svc.statusName(status))) {
                VBox boxes = (VBox) v.getChildren().get(1);
                for (Node c : boxes.getChildren()) {
                    if (c instanceof VBox && c.getStyleClass().contains("kb-card")) {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    private static String style(Node n) {
        return n.getStyleClass().isEmpty() ? "" : n.getStyleClass().get(0);
    }

    /** 供自检触发一次拖拽落点（不依赖真实鼠标）。 */
    boolean dropForTest(long taskId, String status) {
        return move(taskId, status);
    }

    /** 截图预览用：清空并重画，避免首帧空白。 */
    void forceLayout() {
        cols.applyCss();
        cols.layout();
    }
}
