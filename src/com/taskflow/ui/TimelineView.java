package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.core.Statuses;
import com.taskflow.service.TaskService;

/**
 * 时间线（甘特式）：按计划日把任务铺在一条横向时间轴上。
 *
 * <p>日历回答“这一天有什么”，时间线回答“这条任务从几号拖到几号、这周叠了几条”。
 * 刻意只做最朴素的一版：按周刻度、只画有计划日的未完成任务、逾期标红。
 * 不做小时级、不做拖拽改期——那两件事的收益在这个单人台账里撑不起复杂度。
 *
 * <p>样式上按“看得准”来排：月份带 + 周刻度 + 周列底纹组成网格，一条竖线标出今天，
 * 组头单独成条并带逾期数。早期版本把条直接铺在白底上，14 周一眼看过去分不清哪周是哪周。
 */
public final class TimelineView {

    /** 左侧任务名列宽：标题能放下一句话，日期还能右对齐。 */
    private static final double NAME_W = 268;
    private static final double WEEK_W = 84;
    /** 每条任务行、每个组头行的高度：条 22 + 上下各 2 的空隙。 */
    private static final double ROW_H = 27;
    private static final double GROUP_H = 25;
    private static final double HEAD_H = 27;
    private static final double MONTH_H = 20;

    private int weeks = 14;
    /** 只看未来 4 周：远期任务一多，14 周会被拉得很空。 */
    private boolean nearOnly = false;

    private final TaskService svc;
    private final java.util.function.Consumer<Model.Task> onOpen;
    /** 本周该交：点开直接进今日待办，不再在这里另算一套口径。 */
    private final Runnable onToday;
    private final javafx.scene.control.ScrollPane scroll = new javafx.scene.control.ScrollPane();
    private final javafx.scene.layout.VBox root = new javafx.scene.layout.VBox(10);

    public TimelineView(TaskService svc, java.util.function.Consumer<Model.Task> onOpen,
                        Runnable onToday) {
        this.svc = svc;
        this.onOpen = onOpen;
        this.onToday = onToday;
        this.prefs = UiPrefs.load(svc.dataDir());
        // 折叠状态和“只看 4 周”都记进 ui-prefs：重启后不该又全展开
        String saved = prefs.get("timeline.collapsed", "");
        if (!saved.isBlank()) {
            for (String g : saved.split("\\|")) {
                if (!g.isBlank()) {
                    collapsed.add(g);
                }
            }
        }
        this.nearOnly = Boolean.getBoolean("taskflow.preview.timelineNear")
                || prefs.getBool("timeline.near", false);
        root.setPadding(new javafx.geometry.Insets(16, 18, 18, 18));
        scroll.setContent(root);
        scroll.setFitToWidth(false);
        scroll.setFitToHeight(true);
        scroll.setStyle("-fx-background-color: transparent;");
        scroll.getStyleClass().add("timeline-scroll");
        build();
    }

    /** 收起来的任务组（只记名字，重建视图不丢）。 */
    private final java.util.Set<String> collapsed = new java.util.HashSet<>();
    private final UiPrefs prefs;

    public javafx.scene.Node node() {
        return scroll;
    }

    public void refresh() {
        build();
    }

    /** 一行要画什么：组头，或者一条任务。列表先算完再画，列底纹才知道要铺多少行。 */
    private record Line(String group, Model.Task task, boolean header, int groupCount,
                        int groupLate) {
    }

    private void build() {
        root.getChildren().clear();

        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate monday = today.with(
                java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        weeks = nearOnly ? 4 : 14;
        // 全部模式往前留两周，方便看刚过去的收尾情况；只看未来就从本周一算起
        java.time.LocalDate base = nearOnly ? monday : monday.minusWeeks(2);
        double weekW = nearOnly ? 200 : WEEK_W;

        java.util.List<Model.Task> tasks = new java.util.ArrayList<>();
        for (Model.Task t : svc.tasks("")) {
            if (Statuses.DONE.equals(t.status()) || Statuses.CANCELED.equals(t.status())) {
                continue;
            }
            if (t.planEnd() == null || t.planEnd().trim().length() < 10) {
                continue; // 没计划日的没法上时间轴
            }
            tasks.add(t);
        }
        tasks.sort(java.util.Comparator
                .comparing((Model.Task t) -> t.folderName() == null || t.folderName().isBlank()
                        ? "\uffff" : t.folderName())
                .thenComparing(t -> t.planEnd() == null ? "" : t.planEnd()));

        // 只渲染落在当前窗口里的任务：否则 4 周视图会留下一堆“有组头没任务”的空组
        java.util.List<Model.Task> hits = new java.util.ArrayList<>();
        for (Model.Task t : tasks) {
            java.time.LocalDate end = parse(t.planEnd());
            if (end == null) {
                continue;
            }
            java.time.LocalDate st = parse(t.planStart());
            if (st == null || st.isAfter(end)) {
                st = end;
            }
            if (weekIndex(base, end) < 0 || weekIndex(base, st) > weeks - 1) {
                continue;
            }
            hits.add(t);
        }

        int noPlan = 0;
        for (Model.Task t : svc.tasks("")) {
            if (Statuses.DONE.equals(t.status()) || Statuses.CANCELED.equals(t.status())) {
                continue;
            }
            if (t.planEnd() == null || t.planEnd().trim().length() < 10) {
                noPlan++;
            }
        }

        long weekLate = 0;
        long weekCount = 0;
        for (Model.Task t : tasks) {
            java.time.LocalDate d = parse(t.planEnd());
            if (d != null && !d.isBefore(monday) && d.isBefore(monday.plusDays(7))) {
                weekCount++;
                if (t.overdue()) {
                    weekLate++;
                }
            }
        }

        // ---------- 顶部：标题 + 口径 + 控件 ----------
        javafx.scene.control.Label title = new javafx.scene.control.Label(
                "时间线 · " + (nearOnly ? "未来 4 周" : "近 14 周"));
        title.setStyle("-fx-font-size: 15.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.ink("#111827") + ";");

        StringBuilder subText = new StringBuilder();
        subText.append("共 ").append(tasks.size()).append(" 条有排期，当前窗口内 ")
                .append(hits.size()).append(" 条");
        if (noPlan > 0) {
            subText.append("；另有 ").append(noPlan).append(" 条没填计划完成日，排不上轴");
        }
        javafx.scene.control.Label sub = new javafx.scene.control.Label(subText.toString());
        sub.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.ink("#5B6472") + ";");

        javafx.scene.layout.VBox titleBox = new javafx.scene.layout.VBox(3, title, sub);
        titleBox.setAlignment(javafx.geometry.Pos.CENTER_LEFT);

        javafx.scene.control.CheckBox near = new javafx.scene.control.CheckBox("只看未来 4 周");
        near.setSelected(nearOnly);
        near.setOnAction(e -> {
            nearOnly = near.isSelected();
            prefs.putBool("timeline.near", nearOnly);
            build();
        });

        javafx.scene.control.Button weekBtn = new javafx.scene.control.Button(
                weekLate > 0 ? "本周该交 " + weekCount + " 条（逾期 " + weekLate + "）"
                        : "本周该交 " + weekCount + " 条");
        weekBtn.getStyleClass().add("btn-ghost");
        weekBtn.setDisable(weekCount == 0);
        javafx.scene.control.Tooltip.install(weekBtn,
                new javafx.scene.control.Tooltip("打开今日待办：逾期 / 今天 / 本周还要交，一份口径"));
        weekBtn.setOnAction(e -> {
            if (onToday != null) {
                onToday.run();
            }
        });

        javafx.scene.layout.Region spacer = new javafx.scene.layout.Region();
        javafx.scene.layout.HBox.setHgrow(spacer, javafx.scene.layout.Priority.ALWAYS);
        javafx.scene.layout.HBox tools = new javafx.scene.layout.HBox(12, titleBox, spacer, near, weekBtn);
        tools.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        tools.setPadding(new javafx.geometry.Insets(0, 0, 2, 0));

        // ---------- 先排好要画的行 ----------
        java.util.List<Line> lines = new java.util.ArrayList<>();
        String lastGroup = null;
        int rest = 80;
        for (Model.Task t : hits) {
            String group = groupName(t);
            if (!group.equals(lastGroup)) {
                lastGroup = group;
                int cnt = 0;
                int late = 0;
                for (Model.Task x : hits) {
                    if (groupName(x).equals(group)) {
                        cnt++;
                        if (x.overdue()) {
                            late++;
                        }
                    }
                }
                lines.add(new Line(group, null, true, cnt, late));
            }
            if (collapsed.contains(group)) {
                continue; // 组收起来了，只留组头
            }
            if (rest <= 0) {
                break;
            }
            lines.add(new Line(group, t, false, 0, 0));
            rest--;
        }

        // ---------- 网格 ----------
        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(0);
        grid.setVgap(0);
        grid.getColumnConstraints().add(new javafx.scene.layout.ColumnConstraints(NAME_W));
        for (int i = 0; i < weeks; i++) {
            grid.getColumnConstraints().add(new javafx.scene.layout.ColumnConstraints(weekW));
        }

        String lineColor = Theme.surface("#E8EDF3");
        String headBg = Theme.surface("#F8FAFC");
        String cellBg = Theme.surface("#FFFFFF");
        String cellBgAlt = Theme.surface("#F8FAFC");

        // 第 0 行：月份带（同月合并，一眼能定位到哪个月）
        java.time.format.DateTimeFormatter fmt = java.time.format.DateTimeFormatter.ofPattern("MM/dd");
        // 第一列：月份行写「任务」，周行只留底纹把分隔线接上。
        // （试过让「任务」跨两行居中，GridPane 里 rowSpan 的 Label 会被压成省略号，不值当）
        javafx.scene.control.Label corner = new javafx.scene.control.Label("任务");
        corner.setMaxWidth(Double.MAX_VALUE);
        corner.setMinHeight(MONTH_H);
        corner.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        corner.setStyle("-fx-font-size: 11.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.ink("#374151") + "; -fx-padding: 0 0 0 10;"
                + " -fx-background-color: " + headBg + ";");
        grid.add(corner, 0, 0);

        int c = 1;
        while (c <= weeks) {
            java.time.LocalDate mon = base.plusWeeks(c - 1);
            java.time.YearMonth ym = java.time.YearMonth.from(mon);
            int span = 1;
            while (c + span <= weeks
                    && java.time.YearMonth.from(base.plusWeeks(c - 1 + span)).equals(ym)) {
                span++;
            }
            javafx.scene.control.Label ml = new javafx.scene.control.Label(
                    ym.getYear() + " 年 " + ym.getMonthValue() + " 月");
            ml.setMaxWidth(Double.MAX_VALUE);
            ml.setMinHeight(MONTH_H);
            ml.setAlignment(javafx.geometry.Pos.CENTER);
            ml.setStyle("-fx-font-size: 10.5px; -fx-text-fill: " + Theme.ink("#6B7280") + ";"
                    + "; -fx-border-color: transparent transparent transparent " + lineColor + ";");
            grid.add(ml, c, 0);
            javafx.scene.layout.GridPane.setColumnSpan(ml, span);
            c += span;
        }

        // 第 1 行：周刻度（本周加底色 + 蓝字，底边一条线把表头和内容分开）
        javafx.scene.control.Label head0 = new javafx.scene.control.Label("");
        head0.setMaxWidth(Double.MAX_VALUE);
        head0.setMinHeight(HEAD_H);
        head0.setStyle("-fx-background-color: " + headBg + ";"
                + " -fx-border-color: transparent transparent " + lineColor + " transparent;");
        grid.add(head0, 0, 1);

        for (int i = 0; i < weeks; i++) {
            java.time.LocalDate mon = base.plusWeeks(i);
            boolean thisWeek = !today.isBefore(mon) && today.isBefore(mon.plusWeeks(1));
            javafx.scene.control.Label l = new javafx.scene.control.Label(
                    thisWeek ? "本周 " + mon.format(fmt) : mon.format(fmt));
            l.setMaxWidth(Double.MAX_VALUE);
            l.setMinHeight(HEAD_H);
            l.setAlignment(javafx.geometry.Pos.CENTER);
            l.setStyle("-fx-font-size: 11px; -fx-padding: 0;"
                    + "-fx-font-weight: " + (thisWeek ? "bold" : "normal") + ";"
                    + "-fx-text-fill: " + Theme.ink(thisWeek ? "#2F6FED" : "#8B95A5") + ";"
                    + "-fx-background-color: " + Theme.surface(thisWeek ? "#EEF3FF" : "#F8FAFC") + ";"
                    + "-fx-border-color: transparent transparent " + lineColor + " " + lineColor + ";");
            grid.add(l, i + 1, 1);
        }

        // 列底纹：每列一个 Region 跨全部数据行，隔列浅灰 + 左侧一条竖线。
        // 先加底纹再加内容，GridPane 后加的盖在上面。
        int dataRows = Math.max(1, lines.size());
        for (int i = 0; i < weeks; i++) {
            javafx.scene.layout.Region band = new javafx.scene.layout.Region();
            band.setMinHeight(0);
            band.setStyle("-fx-background-color: " + (i % 2 == 1 ? cellBgAlt : cellBg) + ";"
                    + " -fx-border-color: transparent transparent transparent " + lineColor + ";");
            grid.add(band, i + 1, 2);
            javafx.scene.layout.GridPane.setRowSpan(band, dataRows);
        }

        // ---------- 数据行 ----------
        int row = 2;
        for (int li = 0; li < lines.size(); li++) {
            Line ln = lines.get(li);
            if (ln.header()) {
                boolean folded = collapsed.contains(ln.group());
                javafx.scene.layout.Region pip = new javafx.scene.layout.Region();
                pip.setPrefSize(3, 13);
                pip.setMinSize(3, 13);
                pip.setMaxSize(3, 13);
                pip.setStyle("-fx-background-color: " + Theme.ink(ln.groupLate() > 0 ? "#D92D20" : "#98A2B3")
                        + "; -fx-background-radius: 2;");

                javafx.scene.control.Label gh = new javafx.scene.control.Label(
                        (folded ? "▸ " : "▾ ") + ln.group());
                gh.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: "
                        + Theme.ink("#374151") + ";");

                javafx.scene.control.Label cnt = new javafx.scene.control.Label(ln.groupCount() + " 条");
                cnt.setStyle("-fx-font-size: 10.5px; -fx-text-fill: " + Theme.ink("#8B95A5") + ";");

                javafx.scene.layout.HBox ghBox = new javafx.scene.layout.HBox(8, pip, gh, cnt);
                ghBox.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
                if (ln.groupLate() > 0) {
                    javafx.scene.control.Label lateTag = new javafx.scene.control.Label(
                            "逾期 " + ln.groupLate());
                    lateTag.setStyle("-fx-font-size: 10.5px; -fx-font-weight: bold; -fx-text-fill: "
                            + Theme.ink("#D92D20") + "; -fx-padding: 0 6 0 6;"
                            + "-fx-background-color: " + Theme.surface("#FFFFFF") + ";"
                            + "-fx-background-radius: 8;");
                    ghBox.getChildren().add(lateTag);
                }
                ghBox.setMinHeight(GROUP_H);
                ghBox.setMaxWidth(Double.MAX_VALUE);
                ghBox.setPadding(new javafx.geometry.Insets(0, 8, 0, 8));
                String bg = Theme.surface("#EEF2F7");
                ghBox.setStyle("-fx-background-color: " + bg + ";"
                        + " -fx-background-radius: 6;");
                final String gname = ln.group();
                ghBox.setStyle(ghBox.getStyle() + "-fx-cursor: hand;");
                ghBox.setOnMouseClicked(ev -> {
                    if (collapsed.contains(gname)) {
                        collapsed.remove(gname);
                    } else {
                        collapsed.add(gname);
                    }
                    prefs.put("timeline.collapsed", String.join("|", collapsed));
                    build();
                });
                grid.add(ghBox, 0, row);
                javafx.scene.layout.GridPane.setColumnSpan(ghBox, weeks + 1);
                row++;
                continue;
            }

            Model.Task t = ln.task();
            java.time.LocalDate end = parse(t.planEnd());
            if (end == null) {
                continue;
            }
            java.time.LocalDate start = parse(t.planStart());
            if (start == null || start.isAfter(end)) {
                start = end; // 只填了截止日就画一格
            }
            int s = weekIndex(base, start);
            int e = weekIndex(base, end);
            if (e < 0 || s > weeks - 1) {
                continue; // 整段都在时间窗之外
            }
            s = Math.max(0, s);
            e = Math.min(weeks - 1, e);

            long lateDays = t.overdue()
                    ? java.time.temporal.ChronoUnit.DAYS.between(end, today) : 0;

            // 左列：状态点 + 标题 + 右对齐日期（日期只留 MM-dd，年份在表头已经够用了）
            javafx.scene.layout.Region dot = new javafx.scene.layout.Region();
            dot.setPrefSize(7, 7);
            dot.setMinSize(7, 7);
            dot.setMaxSize(7, 7);
            dot.setStyle("-fx-background-color: " + Theme.ink(statusColor(t.status()))
                    + "; -fx-background-radius: 4;");

            javafx.scene.control.Label name = new javafx.scene.control.Label(t.title());
            name.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.ink("#111827") + ";");
            name.setMaxWidth(NAME_W - 96);
            name.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
            name.setTooltip(new javafx.scene.control.Tooltip(
                    t.title() + "\n" + svc.statusName(t.status())
                            + (t.owner() == null || t.owner().isBlank() ? "" : " · " + t.owner())));

            javafx.scene.layout.Region sp = new javafx.scene.layout.Region();
            javafx.scene.layout.HBox.setHgrow(sp, javafx.scene.layout.Priority.ALWAYS);

            javafx.scene.control.Label when = new javafx.scene.control.Label(
                    fmt.format(end) + (t.overdue() ? " 逾期" : ""));
            when.setMinWidth(56);
            when.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
            when.setStyle("-fx-font-size: 10.5px; " + (t.overdue() ? "-fx-font-weight: bold;" : "")
                    + "-fx-text-fill: " + Theme.ink(t.overdue() ? "#D92D20" : "#8B95A5") + ";");
            when.setTooltip(new javafx.scene.control.Tooltip(
                    "计划完成 " + t.planEnd() + (t.overdue() ? "（已逾期 " + lateDays + " 天）" : "")));

            javafx.scene.layout.HBox left = new javafx.scene.layout.HBox(7, dot, name, sp, when);
            left.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            left.setPrefWidth(NAME_W);
            left.setMinWidth(NAME_W);
            left.setMaxWidth(NAME_W);
            left.setMinHeight(ROW_H);
            left.setPadding(new javafx.geometry.Insets(0, 8, 0, 10));
            left.setStyle("-fx-border-color: transparent " + lineColor + " transparent transparent;");
            grid.add(left, 0, row);

            // 任务条：白色状态名压在状态色上；跨周时补一句逾期天数
            String color = t.overdue() ? "#D92D20" : statusColor(t.status());
            javafx.scene.layout.StackPane bar = new javafx.scene.layout.StackPane();
            bar.setMaxWidth(Double.MAX_VALUE);
            bar.setMinHeight(22);
            bar.setPrefHeight(22);
            bar.setMaxHeight(22);
            bar.setStyle("-fx-background-color: " + Theme.ink(color) + ";"
                    + " -fx-background-radius: 5;");
            String barText = svc.statusName(t.status());
            if (t.overdue() && e > s) {
                barText += " · 逾期 " + lateDays + " 天";
            }
            javafx.scene.control.Label barLabel = new javafx.scene.control.Label(barText);
            // 左对齐：甘特条的文字习惯贴着起点，居中在宽格里看着像浮着
            barLabel.setStyle("-fx-font-size: 11px; -fx-text-fill: white; -fx-padding: 0 6 0 8;");
            barLabel.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
            javafx.scene.layout.StackPane.setAlignment(barLabel, javafx.geometry.Pos.CENTER_LEFT);
            bar.getChildren().add(barLabel);
            bar.setOnMouseClicked(ev -> {
                if (ev.getClickCount() == 2) {
                    onOpen.accept(t);
                }
            });
            javafx.scene.control.Tooltip.install(bar, new javafx.scene.control.Tooltip(
                    t.title() + "\n" + svc.statusName(t.status())
                            + "（" + (t.planStart() == null || t.planStart().isBlank()
                            ? "未填开始" : t.planStart()) + " ~ " + t.planEnd() + "）"
                            + (t.overdue() ? "\n已逾期 " + lateDays + " 天" : "")));

            // 条不贴列线：左右各留 2，跨列时看起来才像“占了这几周”而不是糊成一片
            javafx.scene.layout.StackPane cell = new javafx.scene.layout.StackPane(bar);
            cell.setPadding(new javafx.geometry.Insets(2, 2, 2, 2));
            cell.setMinHeight(ROW_H);
            grid.add(cell, s + 1, row);
            javafx.scene.layout.GridPane.setColumnSpan(cell, e - s + 1);
            row++;
        }

        // ---------- 今天竖线 ----------
        javafx.scene.layout.StackPane holder = new javafx.scene.layout.StackPane(grid);
        javafx.scene.layout.StackPane.setAlignment(grid, javafx.geometry.Pos.TOP_LEFT);
        int todayWeek = weekIndex(base, today);
        if (todayWeek >= 0 && todayWeek < weeks) {
            java.time.LocalDate weekMon = base.plusWeeks(todayWeek);
            double frac = java.time.temporal.ChronoUnit.DAYS.between(weekMon, today) / 7.0;
            javafx.scene.layout.Region tl = new javafx.scene.layout.Region();
            tl.setPrefWidth(2);
            tl.setMinWidth(2);
            tl.setMaxWidth(2);
            tl.setStyle("-fx-background-color: " + Theme.ink("#2F6FED") + "; -fx-opacity: 0.32;");
            tl.prefHeightProperty().bind(grid.heightProperty());
            javafx.scene.layout.StackPane.setAlignment(tl, javafx.geometry.Pos.TOP_LEFT);
            tl.setTranslateX(NAME_W + (todayWeek + frac) * weekW);
            holder.getChildren().add(tl);
        }

        // ---------- 卡片 ----------
        javafx.scene.layout.VBox card = new javafx.scene.layout.VBox(0, holder);
        card.getStyleClass().add("tl-card");
        card.setMaxWidth(javafx.scene.layout.Region.USE_PREF_SIZE);

        root.getChildren().addAll(tools, card);

        // ---------- 图例 ----------
        // 条上的颜色是状态色，8 种状态很难靠记忆对上号，尤其紫色是「自测中」这种。
        // 只列当前窗口真正出现过的状态，别把 8 个全铺上去占地方。
        java.util.LinkedHashMap<String, String> legend = new java.util.LinkedHashMap<>();
        boolean anyLate = false;
        for (Model.Task t : hits) {
            legend.putIfAbsent(t.status(), svc.statusName(t.status()));
            anyLate |= t.overdue();
        }
        if (!legend.isEmpty()) {
            javafx.scene.layout.FlowPane legendBox = new javafx.scene.layout.FlowPane(16, 6);
            if (anyLate) {
                legendBox.getChildren().add(legendItem("#D92D20", "已逾期"));
            }
            for (java.util.Map.Entry<String, String> le : legend.entrySet()) {
                legendBox.getChildren().add(legendItem(statusColor(le.getKey()), le.getValue()));
            }
            root.getChildren().add(legendBox);
        }

        if (!hits.isEmpty() && lines.isEmpty()) {
            javafx.scene.control.Label empty = new javafx.scene.control.Label(
                    "这些任务都被折叠了：点组名展开。");
            empty.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.ink("#8B95A5") + ";");
            root.getChildren().add(empty);
        }
        if (tasks.isEmpty()) {
            javafx.scene.control.Label empty = new javafx.scene.control.Label(
                    "还排不了时间线：给任务填上「计划完成日」（编辑任务里填），这里就会长出一条。");
            empty.setStyle("-fx-font-size: 13px; -fx-text-fill: " + Theme.ink("#8B95A5") + ";");
            root.getChildren().add(empty);
        }
    }

    /** 图例一项：一个色点 + 状态名。 */
    private static javafx.scene.Node legendItem(String color, String text) {
        javafx.scene.layout.Region d = new javafx.scene.layout.Region();
        d.setPrefSize(8, 8);
        d.setMinSize(8, 8);
        d.setMaxSize(8, 8);
        d.setStyle("-fx-background-color: " + Theme.ink(color) + "; -fx-background-radius: 4;");
        javafx.scene.control.Label l = new javafx.scene.control.Label(text);
        l.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#5B6472") + ";");
        javafx.scene.layout.HBox h = new javafx.scene.layout.HBox(5, d, l);
        h.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        return h;
    }

    private static String groupName(Model.Task t) {        return t.folderName() == null || t.folderName().isBlank() ? "未归组" : t.folderName();
    }

    private static int weekIndex(java.time.LocalDate base, java.time.LocalDate d) {
        return (int) java.time.temporal.ChronoUnit.WEEKS.between(base, d);
    }

    private static java.time.LocalDate parse(String raw) {
        if (raw == null || raw.trim().length() < 10) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(raw.trim().substring(0, 10));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String statusColor(String status) {
        String c = Statuses.color(status);
        return c == null || c.isBlank() ? "#2F6FED" : c;
    }
}
