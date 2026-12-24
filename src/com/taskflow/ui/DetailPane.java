package com.taskflow.ui;

import com.taskflow.core.DomainException;
import com.taskflow.core.Model;
import com.taskflow.core.Statuses;
import com.taskflow.core.Times;
import com.taskflow.service.TaskService;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/** 右侧任务详情：流转按钮、字段、提测轮次与问题、状态历史、技术笔记。 */
public final class DetailPane extends ScrollPane {

    private final TaskService svc;
    private final Runnable onChanged;
    /** 只通知外面（主列表）刷新，不重建详情自身：勾清单这种小动作不该整页闪一下。 */
    private final Runnable notifyOnly;
    /** 添加完子步骤要重建清单块，重建后把光标还给输入框，好接着敲下一条。 */
    private boolean focusChecksAfterShow;
    /** 「提测与问题」整块，供「未关闭问题 N」点进去时定位。 */
    private Node roundsSection;
    /** 「状态历史」整块，供「返工 N 次」点进去时定位。 */
    private Node historySection;
    /** 问题 id → 展开/收起它的处理记录，自动化验证要从外面点这一下。 */
    private final java.util.Map<Long, Runnable> reopenToggles = new java.util.HashMap<>();
    private final VBox body = new VBox(14);

    public DetailPane(TaskService svc, Runnable onChanged) {
        this(svc, onChanged, onChanged);
    }

    public DetailPane(TaskService svc, Runnable onChanged, Runnable notifyOnly) {
        this.svc = svc;
        this.onChanged = onChanged;
        this.notifyOnly = notifyOnly;
        setPrefWidth(700);
        setMinWidth(360);
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        setStyle("-fx-background-color: #ffffff; -fx-background: #ffffff;");
        body.getStyleClass().add("detail-pane");
        setContent(body);
        clear();
    }

    public void clear() {
        VBox placeholder = new VBox(muted("未选择任务"));
        placeholder.setAlignment(Pos.CENTER);
        placeholder.setMinHeight(520);
        body.getChildren().setAll(placeholder);
    }

    public void show(long id) {
        Model.Task t = svc.task(id);
        if (t == null) {
            clear();
            return;
        }
        List<Node> nodes = new ArrayList<>();
        roundsSection = null;
        historySection = null;
        reopenToggles.clear();
        nodes.add(header(t));
        nodes.add(actionRow(t));
        nodes.add(fields(t));
        nodes.add(section("检查清单", checksBlock(t)));
        Node rounds = section("提交与问题", roundsBlock(t));
        roundsSection = rounds;
        nodes.add(rounds);
        nodes.add(section("附件", Dialogs.attachmentsView(svc, TaskService.OWNER_TASK, t.id())));
        Node hist = section("状态历史", historyBlock(t));
        historySection = hist;
        nodes.add(hist);
        nodes.add(section("经验与备忘", notesBlock(t)));
        body.getChildren().setAll(nodes);
    }

    // ---------------- 头部与操作 ----------------

    private Node header(Model.Task t) {
        Label statusBadge = new Label(svc.statusName(t.status()));
        statusBadge.getStyleClass().add("badge");
        statusBadge.setStyle("-fx-background-color: " + svc.statusColor(t.status()) + ";");

        Label priBadge = new Label(svc.dictName(com.taskflow.service.TaskService.DICT_PRIORITY,
                t.priority(), t.priority()));
        priBadge.getStyleClass().add("badge");
        priBadge.setStyle("-fx-background-color: " + svc.priorityColor(t.priority()) + ";");

        HBox badges = new HBox(8, statusBadge, priBadge);
        badges.setAlignment(Pos.CENTER_LEFT);

        Button edit = new Button("编辑");
        edit.getStyleClass().add("btn-ghost");
        edit.setOnAction(e -> {
            if (Dialogs.editTask(svc, svc.task(t.id()))) {
                onChanged.run();
            }
        });

        // 复制任务：常用动作（同一件事换个时间/负责人再做一次），不用再回列表右键
        Button copy = new Button("复制");
        copy.getStyleClass().add("btn-ghost");
        copy.setOnAction(e -> {
            try {
                long newId = svc.duplicateTask(t.id());
                Dialogs.info("已复制为新任务 #" + newId + "（状态：待开始，可在列表里编辑）");
                onChanged.run();
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });

        Button del = new Button("删除");
        del.getStyleClass().add("btn-ghost");
        del.setOnAction(e -> {
            if (Dialogs.confirm("确认删除该任务？")) {
                svc.deleteTask(t.id());
                onChanged.run();
            }
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8, badges, spacer, copy, edit, del);
        top.setAlignment(Pos.CENTER_LEFT);

        Label title = new Label(t.title());
        title.getStyleClass().add("detail-title");
        title.setWrapText(true);

        Label sub = new Label(t.folderName() + "  ·  #" + t.id());
        sub.getStyleClass().add("muted");

        return new VBox(8, top, title, sub);
    }

    private Node actionRow(Model.Task t) {
        List<Model.Transition> actions = svc.stateMachine().actionsOf(t.status());
        if (actions.isEmpty()) {
            return muted("终态，无可用操作");
        }
        // 按钮上写清「点了会到哪」：只写「测试通过」时，用户得点完才知道落到「待验收」。
        // 退回/终止类走红字，和往前走区分开 —— 「验收通过」和「验收不通过」并排时太容易手滑。
        FlowPane pane = new FlowPane(8, 8);
        boolean anyRemark = false;
        for (Model.Transition tr : actions) {
            boolean back = Statuses.isSetback(t.status(), tr.to(), tr.needRemark());
            boolean stop = Statuses.BLOCKED.equals(tr.to()) || Statuses.CANCELED.equals(tr.to());
            String text = tr.label().contains("→")
                    ? tr.label()
                    : tr.label() + " → " + svc.statusName(tr.to());
            if (tr.needRemark()) {
                text = text + " *";
                anyRemark = true;
            }
            Button b = new Button(text);
            b.getStyleClass().add(back || stop ? "btn-ghost" : "btn-primary");
            if (back || stop) {
                b.setStyle("-fx-text-fill: " + Theme.ink("#B42318") + ";");
            }
            StringBuilder tip = new StringBuilder();
            tip.append(back ? "退回「" : "转到「").append(svc.statusName(tr.to())).append("」");
            if (tr.needRemark()) {
                tip.append("\n执行前需要填写原因");
            }
            javafx.scene.control.Tooltip.install(b, new javafx.scene.control.Tooltip(tip.toString()));
            b.setOnAction(e -> runTransition(t, tr));
            pane.getChildren().add(b);
        }
        if (!anyRemark) {
            return pane;
        }
        Label hint = new Label("带 * 的操作执行前需要填写原因");
        hint.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#8B95A5") + ";");
        return new VBox(6, pane, hint);
    }

    private void runTransition(Model.Task t, Model.Transition tr) {
        // 要不要填原因交给 Service 判断，缺原因会抛 NeedRemarkException 由这里引导补填。
        // 这里原先自己预判了「完成且还有开放问题」，和流转面板的判断重复且不一致。
        if (Dialogs.runTransition(svc, t.id(), tr.action(), tr.label())) {
            onChanged.run();
        }
    }

    // ---------------- 字段 ----------------

    private Node fields(Model.Task t) {
        GridPane g = new GridPane();
        g.setHgap(16);
        g.setVgap(6);
        int r = 0;
        r = addField(g, r, "任务组", blankTo(t.folderName()));
        r = addField(g, r, "所属项目", blankTo(t.projectName()));
        r = addField(g, r, "任务类别", svc.categoryName(t.category()));
        r = addField(g, r, "发布人", blankTo(t.requester()));
        r = addField(g, r, "安排时间", blankTo(t.scheduledAt()));
        r = addField(g, r, "地点", blankTo(t.place()));
        r = addField(g, r, "负责人", blankTo(t.owner()));
        // 计划区间：有开始日就画一条进度示意，只有完成日就退化成一行日期
        r = addFieldNode(g, r, "计划区间", planSpanBar(t.planStart(), t.planEnd()));
        String remindAt = svc.remindAt(t.id());
        if (remindAt != null && !remindAt.isBlank()) {
            r = addField(g, r, "提醒", remindAt);
        }
        r = addField(g, r, "标签", blankTo(t.branchName()));
        r = addField(g, r, "返工次数", reworkValue(t));
        r = addField(g, r, "未关闭问题", openIssuesValue(t));
        addField(g, r, "创建时间", Times.display(t.createdAt()));

        if (t.description() != null && !t.description().isBlank()) {
            Label d = new Label(t.description());
            d.setWrapText(true);
            d.getStyleClass().add("field-value");
            d.setMaxWidth(Double.MAX_VALUE);
            return new VBox(10, g, new VBox(3, smallLabel("描述"), d));
        }
        return g;
    }

    private int addField(GridPane g, int row, String key, String value) {
        Label k = new Label(key);
        k.getStyleClass().add("field-label");
        Label v = new Label(value);
        v.getStyleClass().add("field-value");
        g.add(k, 0, row);
        g.add(v, 1, row);
        return row + 1;
    }

    private int addField(GridPane g, int row, String key, javafx.scene.Node value) {
        Label k = new Label(key);
        k.getStyleClass().add("field-label");
        g.add(k, 0, row);
        g.add(value, 1, row);
        return row + 1;
    }

    /**
     * 「未关闭问题」这一格：有就直接写数字，有未关闭的就做成可点的入口。
     * 原来只是个数字，看着像"有问题"却点不进去，用户还得自己往下滚到「提测与问题」里一条条找。
     */
    private javafx.scene.Node openIssuesValue(Model.Task t) {
        int n = t.openIssues();
        if (n <= 0) {
            Label zero = new Label("0");
            zero.getStyleClass().add("field-value");
            return zero;
        }
        javafx.scene.control.Hyperlink link =
                new javafx.scene.control.Hyperlink(n + " 个未关闭 · 去处理");
        link.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.ink("#D92D20")
                + "; -fx-padding: 0; -fx-border-color: transparent;");
        link.setOnAction(e -> focusOpenIssues());
        return link;
    }

    /** 「返工次数」：返工过才有入口，点进去看是哪几次被打回修复中。 */
    private javafx.scene.Node reworkValue(Model.Task t) {
        int n = t.reworkCount();
        if (n <= 0) {
            Label zero = new Label("0");
            zero.getStyleClass().add("field-value");
            return zero;
        }
        javafx.scene.control.Hyperlink link =
                new javafx.scene.control.Hyperlink(n + " 次 · 看是哪几次");
        link.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.ink("#B42318")
                + "; -fx-padding: 0; -fx-border-color: transparent;");
        link.setOnAction(e -> focusRework());
        return link;
    }

    /**
     * 滚到「状态历史」，把「→ 修复中」那几行闪一下。
     * 返工次数就是进入修复中的次数（Service 里 increaseRework 与状态流转同事务），
     * 所以历史里这几条就是它的出处，别的都不用查。
     */
    public void focusRework() {
        reveal(historySection, ".history-rework");
    }

    /** 滚到「提测与问题」，并让未关闭的问题闪一下底色，免得滚过去还得自己找是哪条。 */
    public void focusOpenIssues() {
        reveal(roundsSection, ".issue-open");
    }

    /** 只滚到「提测与问题」，不染色（用来看提测轮次本身）。 */
    public void focusRounds() {
        reveal(roundsSection, null);
    }

    /**
     * 把某一块滚进视口，并给它下面带标记的行闪一层底色。
     * 计数（未关闭问题 / 返工次数）原来只是个数字，看着有情况却点不进去，
     * 用户得自己往下滚、自己在一堆记录里认哪几条算数。
     */
    private void reveal(Node section, String markedClass) {
        if (section == null) {
            return;
        }
        // 等布局算完再量位置：刚切任务时这一块可能还没参与排版
        javafx.application.Platform.runLater(() -> {
            Node content = getContent();
            if (content == null) {
                return;
            }
            double y = section.localToScene(0, 0).getY()
                    - content.localToScene(0, 0).getY();
            // 留 8px 抬头，正好顶到视口边缘时标题看着像被切掉
            y = Math.max(0, y - 8);
            double span = content.getBoundsInLocal().getHeight()
                    - getViewportBounds().getHeight();
            if (span > 0) {
                setVvalue(Math.max(0, Math.min(1, y / span)));
            }
            if (markedClass == null || markedClass.isBlank()) {
                return;
            }
            for (Node row : section.lookupAll(markedClass)) {
                row.setStyle("-fx-background-color: " + Theme.ink("#FFE8D6")
                        + "; -fx-background-radius: 5; -fx-padding: 2 4 2 2;");
                javafx.animation.PauseTransition back =
                        new javafx.animation.PauseTransition(javafx.util.Duration.seconds(2.2));
                back.setOnFinished(ev -> row.setStyle(""));
                back.play();
            }
        });
    }

    /** 任意节点当值放进去（用于计划区间示意条这类非纯文本字段）。 */
    private int addFieldNode(GridPane g, int row, String key, javafx.scene.Node value) {
        Label k = new Label(key);
        k.getStyleClass().add("field-label");
        g.add(k, 0, row);
        g.add(value, 1, row);
        return row + 1;
    }

    /**
     * 计划区间示意：一条 220px 的细条，把今天标在“开始～完成”之间的位置上。
     * 详情页只写两个日期时，看不出“是刚开始还是一直在拖”，加一条就能一眼看出。
     */
    private javafx.scene.Node planSpanBar(String planStart, String planEnd) {
        String s = planStart == null ? "" : planStart.trim();
        String e = planEnd == null ? "" : planEnd.trim();
        if (s.length() < 10 || e.length() < 10) {
            return new Label(e.isEmpty() ? "未排期" : e);
        }
        java.time.LocalDate ds;
        java.time.LocalDate de;
        try {
            ds = java.time.LocalDate.parse(s.substring(0, 10));
            de = java.time.LocalDate.parse(e.substring(0, 10));
        } catch (RuntimeException ex) {
            return new Label(s + " ~ " + e);
        }
        if (de.isBefore(ds)) {
            java.time.LocalDate tmp = ds;
            ds = de;
            de = tmp;
        }
        long total = Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(ds, de) + 1);
        long passed = java.time.temporal.ChronoUnit.DAYS.between(ds, java.time.LocalDate.now()) + 1;
        double ratio = Math.max(0, Math.min(1, passed / (double) total));

        double w = 220;
        javafx.scene.layout.StackPane track = new javafx.scene.layout.StackPane();
        track.setPrefSize(w, 10);
        track.setMaxWidth(w);
        track.setStyle("-fx-background-color: " + Theme.ink("#E5E7EB")
                + "; -fx-background-radius: 5;");

        javafx.scene.layout.Region fill = new javafx.scene.layout.Region();
        fill.setPrefHeight(10);
        fill.setMaxHeight(10);
        fill.setPrefWidth(w * ratio);
        String color = java.time.LocalDate.now().isAfter(de) ? "#D92D20" : "#2F6FED";
        fill.setStyle("-fx-background-color: " + color + "; -fx-background-radius: 5;");
        javafx.scene.layout.StackPane.setAlignment(fill, javafx.geometry.Pos.CENTER_LEFT);
        track.getChildren().add(fill);

        String tail = java.time.LocalDate.now().isAfter(de)
                ? "已逾期 " + java.time.temporal.ChronoUnit.DAYS.between(de, java.time.LocalDate.now()) + " 天"
                : "还剩 " + java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), de) + " 天";
        Label txt = new Label(s + " ~ " + e + "（" + total + " 天，" + tail + "）");
        txt.getStyleClass().add("field-value");
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(4, txt, track);
        return box;
    }

    // ---------------- 检查清单 ----------------

    /**
     * 一条任务常要拆成“改接口 / 补测试 / 更新文档”这种几步。
     * 写成描述里的文字没法勾，所以做成子项：勾了就打勾，列表里能看到 2/5。
     */
    private Node checksBlock(Model.Task t) {
        VBox box = new VBox(8);
        List<Model.Check> items = svc.checks(t.id());

        // 进度行常驻，勾一下只改字，不重建整块——重建会把滚动位置和光标一起丢掉
        Label prog = new Label();
        prog.setManaged(false);
        prog.setVisible(false);
        Runnable refreshProg = () -> {
            List<Model.Check> now = svc.checks(t.id());
            if (now.isEmpty()) {
                prog.setManaged(false);
                prog.setVisible(false);
                return;
            }
            int d = 0;
            for (Model.Check c : now) {
                if (c.done()) {
                    d++;
                }
            }
            prog.setText(d + "/" + now.size() + " 已完成"
                    + (d == now.size() ? "（全部完成）" : ""));
            prog.getStyleClass().removeAll("ok", "muted");
            prog.getStyleClass().add(d == now.size() ? "ok" : "muted");
            prog.setManaged(true);
            prog.setVisible(true);
        };
        refreshProg.run();
        box.getChildren().add(prog);

        String doneStyle = "-fx-text-fill: " + Theme.ink("#98a2b3") + "; -fx-strikethrough: true;";
        for (Model.Check c : items) {
            javafx.scene.control.CheckBox cb = new javafx.scene.control.CheckBox(c.title());
            cb.setSelected(c.done());
            cb.setWrapText(true);
            cb.setMaxWidth(Double.MAX_VALUE);
            if (c.done()) {
                cb.setStyle(doneStyle);
            }
            cb.setOnAction(e -> {
                boolean on = cb.isSelected();
                svc.setCheckDone(c.id(), on);
                cb.setStyle(on ? doneStyle : "");
                refreshProg.run();
                // 只让主列表重算“清单”列，详情本身不重排，勾选时条目就不会上下乱跳
                notifyOnly.run();
            });

            Button del = new Button("×");
            del.getStyleClass().add("btn-ghost");
            del.setStyle("-fx-padding: 0 6 0 6; -fx-text-fill: " + Theme.ink("#98a2b3") + ";");
            del.setTooltip(new javafx.scene.control.Tooltip("删除这一项"));
            del.setOnAction(e -> {
                svc.deleteCheck(c.id());
                onChanged.run();
            });

            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox row = new HBox(6, cb, sp, del);
            row.setAlignment(Pos.CENTER_LEFT);
            box.getChildren().add(row);
        }

        if (items.isEmpty()) {
            box.getChildren().add(muted("还没有子步骤。把这件事拆成几条，做一条勾一条。"));
        }

        javafx.scene.control.TextField input = new javafx.scene.control.TextField();
        input.setPromptText("加一条子步骤，回车即可添加");
        HBox.setHgrow(input, Priority.ALWAYS);
        Button add = new Button("添加");
        add.getStyleClass().add("btn-ghost");
        Runnable submit = () -> {
            String v = input.getText();
            if (v == null || v.isBlank()) {
                return;
            }
            try {
                svc.addCheck(t.id(), v);
                input.clear();
                // 重建清单块后把光标还给输入框：拆步骤时常常一口气敲三四条
                focusChecksAfterShow = true;
                onChanged.run();
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        };
        input.setOnAction(e -> submit.run());
        add.setOnAction(e -> submit.run());
        HBox addRow = new HBox(6, input, add);
        addRow.setAlignment(Pos.CENTER_LEFT);
        box.getChildren().add(addRow);
        if (focusChecksAfterShow) {
            focusChecksAfterShow = false;
            javafx.application.Platform.runLater(input::requestFocus);
        }
        return box;
    }

    // ---------------- 提测与问题 ----------------

    /**
     * 这一轮「谁测的、在哪测的」。
     *
     * <p>两个字段一直在库里躺着，接口也读出来了，就是没有一个能填的入口，28 条轮次全空。
     * 出了问题只有"哪一轮没过"，追不到人和环境——补上。
     */
    private javafx.scene.Node roundTesterRow(Model.Round round) {
        String tester = round.tester() == null ? "" : round.tester().trim();
        String env = round.env() == null ? "" : round.env().trim();
        String text;
        if (tester.isEmpty() && env.isEmpty()) {
            text = "处理人 / 场景未填写";
        } else {
            text = "处理人 " + (tester.isEmpty() ? "—" : tester)
                    + " · 场景 " + (env.isEmpty() ? "—" : env);
        }
        Label lbl = new Label(text);
        lbl.getStyleClass().add("muted");
        lbl.setStyle("-fx-font-size: 11px;");
        javafx.scene.control.Hyperlink edit = new javafx.scene.control.Hyperlink(
                tester.isEmpty() && env.isEmpty() ? "填写" : "改");
        edit.setStyle("-fx-font-size: 11px; -fx-padding: 0; -fx-border-color: transparent;");
        edit.setOnAction(e -> editRoundTester(round));
        HBox row = new HBox(6, lbl, edit);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private void editRoundTester(Model.Round round) {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d =
                Dialogs.attach(new javafx.scene.control.Dialog<>());
        d.setTitle("第 " + round.roundNo() + " 轮：谁处理的、在哪儿办的");
        d.setHeaderText("记下来出问题能追到人和场景；不填也不影响流转。");
        javafx.scene.control.TextField tester = new javafx.scene.control.TextField(
                round.tester() == null ? "" : round.tester());
        tester.setPromptText("处理人，例如 张三");
        tester.setPrefWidth(220);
        javafx.scene.control.TextField env = new javafx.scene.control.TextField(
                round.env() == null ? "" : round.env());
        env.setPromptText("场景，例如 现场 / 线上 / 我这台机器");
        env.setPrefWidth(220);
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        addField(g, 0, "处理人", tester);
        addField(g, 1, "场景", env);
        d.getDialogPane().setContent(g);
        javafx.scene.control.ButtonType ok = new javafx.scene.control.ButtonType(
                "保存", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok,
                javafx.scene.control.ButtonType.CANCEL);
        javafx.application.Platform.runLater(tester::requestFocus);
        if (d.showAndWait().orElse(null) != ok) {
            return;
        }
        try {
            svc.setRoundTester(round.id(), tester.getText(), env.getText());
            onChanged.run();
        } catch (DomainException ex) {
            Dialogs.error(ex.getMessage());
        }
    }

    private Node roundsBlock(Model.Task t) {
        List<Model.Round> rounds = svc.rounds(t.id());
        List<Model.Issue> issues = svc.issues(t.id());
        VBox box = new VBox(8);

        if (rounds.isEmpty()) {
            box.getChildren().add(muted("还没有提交记录，状态到「待提交」并提交后自动生成"));
        }

        for (Model.Round round : rounds) {
            VBox card = new VBox(6);
            card.getStyleClass().add("round-box");
            Label head = new Label("第 " + round.roundNo() + " 轮 · " + Times.display(round.submittedAt())
                    + " · " + resultText(round.result(), t.status()));
            head.setStyle("-fx-font-weight: bold; -fx-font-size: 12.5px;");

            // 结果现在会随流转自动落（测试通过=通过、不通过=不通过），
            // 只剩「部分通过」这种判定机器做不了，给个手工入口
            MenuButton fixResult = new MenuButton("改结果");
            fixResult.getStyleClass().add("btn-ghost");
            fixResult.setStyle("-fx-font-size: 11px;");
            for (String[] pair : new String[][]{{"PASS", "通过"}, {"PARTIAL", "部分通过"},
                    {"FAIL", "不通过"}, {"ABORTED", "未完成（中止）"}, {"PENDING", "改回检查中"}}) {
                MenuItem mi = new MenuItem(pair[1]);
                mi.setOnAction(e -> {
                    svc.setRoundResult(round.id(), pair[0]);
                    onChanged.run();
                });
                fixResult.getItems().add(mi);
            }
            Region headSpacer = new Region();
            HBox.setHgrow(headSpacer, Priority.ALWAYS);
            HBox headRow = new HBox(8, head, headSpacer, fixResult);
            headRow.setAlignment(Pos.CENTER_LEFT);
            card.getChildren().add(headRow);

            int count = 0;
            card.getChildren().add(roundTesterRow(round));
            for (Model.Issue i : issues) {
                if (i.roundId() == round.id()) {
                    card.getChildren().add(issueRow(i, t.id()));
                    count++;
                }
            }
            if (count == 0) {
                card.getChildren().add(muted("本轮无问题记录"));
            }
            box.getChildren().add(card);
        }

        List<Model.Issue> orphans = new ArrayList<>();
        for (Model.Issue i : issues) {
            if (i.roundId() == 0) {
                orphans.add(i);
            }
        }
        if (!orphans.isEmpty()) {
            VBox card = new VBox(6);
            card.getStyleClass().add("round-box");
            card.getChildren().add(smallLabel("未关联轮次"));
            for (Model.Issue i : orphans) {
                card.getChildren().add(issueRow(i, t.id()));
            }
            box.getChildren().add(card);
        }

        long latestRoundId = rounds.isEmpty() ? 0 : rounds.get(0).id();
        Button add = new Button("+ 记录问题");
        add.getStyleClass().add("btn-ghost");
        add.setOnAction(e -> Dialogs.addIssue(svc, t.id(), latestRoundId, onChanged));
        box.getChildren().add(add);
        return box;
    }

    private Node issueRow(Model.Issue issue, long taskId) {
        Label sev = new Label(Statuses.severityLabel(issue.severity()));
        sev.getStyleClass().add("badge");
        sev.setStyle("-fx-background-color: " + Statuses.severityColor(issue.severity()) + ";");

        Label title = new Label(issue.title());
        title.setWrapText(true);
        title.setMaxWidth(260);
        title.setStyle("-fx-font-size: 12.5px;");

        Label status = new Label(Statuses.issueStatusLabel(issue.status()));
        status.getStyleClass().add("muted");

        MenuButton menu = new MenuButton("处理");
        menu.getStyleClass().add("btn-ghost");
        menu.getItems().addAll(
                moveItem("开始处理", issue, taskId, "FIXING"),
                moveItem("处理完成", issue, taskId, "FIXED"),
                moveItem("待复查", issue, taskId, "WAIT_RETEST"),
                moveItem("关闭", issue, taskId, "CLOSED"),
                moveItem("复查不通过·重开", issue, taskId, "REOPENED"),
                moveItem("不处理", issue, taskId, "WONTFIX"));

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox row = new HBox(6, sev, title, status, spacer, menu);
        row.setAlignment(Pos.CENTER_LEFT);
        // 打上标记，供「未关闭问题 N」跳过来时高亮定位
        if (!"CLOSED".equals(issue.status()) && !"WONTFIX".equals(issue.status())) {
            row.getStyleClass().add("issue-open");
        }

        if (issue.reopenCount() > 0) {
            // 重开次数是可点的：点开就地摊开这条问题的处理记录，不弹窗打断上下文
            Label rc = new Label("重开 " + issue.reopenCount() + " 次 ▾");
            rc.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.ink("#B42318")
                    + "; -fx-cursor: hand;");
            row.getChildren().add(3, rc);

            VBox detail = new VBox(2);
            detail.setVisible(false);
            detail.setManaged(false);
            Runnable toggle = () -> {
                boolean show = !detail.isVisible();
                if (show && detail.getChildren().isEmpty()) {
                    fillIssueLogs(detail, issue.id());
                }
                detail.setVisible(show);
                detail.setManaged(show);
                rc.setText("重开 " + issue.reopenCount() + (show ? " 次 ▴" : " 次 ▾"));
            };
            reopenToggles.put(issue.id(), toggle);
            rc.setOnMouseClicked(ev -> toggle.run());
            return new VBox(4, row, detail);
        }
        return row;
    }

    /** 展开某条问题的处理记录（自动化验证用，返回 false 表示这条问题没有重开过）。 */
    public boolean toggleReopen(long issueId) {
        Runnable r = reopenToggles.get(issueId);
        if (r == null) {
            return false;
        }
        r.run();
        return true;
    }

    /** 一条问题的处理记录：什么状态到什么状态、谁为什么推的。 */
    private void fillIssueLogs(VBox box, long issueId) {
        List<Model.IssueLog> logs = svc.issueLogs(issueId);
        if (logs.isEmpty()) {
            box.getChildren().add(muted("没有处理记录"));
            return;
        }
        for (Model.IssueLog l : logs) {
            String remark = l.remark() == null || l.remark().isBlank() ? "" : "  ·  " + l.remark();
            Label line = new Label(Times.display(l.occurredAt()) + "   "
                    + Statuses.issueStatusLabel(l.fromStatus()) + " → "
                    + Statuses.issueStatusLabel(l.toStatus()) + remark);
            line.setWrapText(true);
            line.setMaxWidth(Double.MAX_VALUE);
            line.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.ink("#5B6472") + ";");
            line.setPadding(new javafx.geometry.Insets(0, 0, 0, 22));
            box.getChildren().add(line);
        }
    }

    private MenuItem moveItem(String text, Model.Issue issue, long taskId, String to) {
        MenuItem item = new MenuItem(text);
        item.setOnAction(e -> {
            String remark = null;
            if ("REOPENED".equals(to)) {
                remark = Dialogs.askRemark("重开问题", "说明复查时出现的新情况");
                if (remark == null) {
                    return;
                }
            }
            try {
                svc.moveIssue(issue.id(), taskId, issue.status(), to, remark);
                onChanged.run();
            } catch (DomainException ex) {
                Dialogs.error(ex.getMessage());
            }
        });
        return item;
    }

    // ---------------- 状态历史 ----------------

    private Node historyBlock(Model.Task t) {
        VBox box = new VBox(5);
        List<Model.StatusLog> logs = svc.history(t.id());
        if (logs.isEmpty()) {
            box.getChildren().add(muted("暂无记录"));
        }
        for (Model.StatusLog log : logs) {
            VBox item = new VBox(2);
            item.getStyleClass().add("timeline-item");
            // 打回修复中的那几次标出来，「返工 N 次」点过来就闪这几行
            if (Statuses.FIXING.equals(log.toStatus())) {
                item.getStyleClass().add("history-rework");
            }
            Label head = new Label(svc.statusName(log.fromStatus()) + " → " + svc.statusName(log.toStatus()));
            head.setStyle("-fx-font-size: 12.5px;");
            String tail = Times.display(log.occurredAt())
                    + (log.remark() == null || log.remark().isBlank() ? "" : " · " + log.remark());
            Label sub = new Label(tail);
            sub.getStyleClass().add("muted");
            sub.setWrapText(true);
            sub.setMaxWidth(Double.MAX_VALUE);
            item.getChildren().addAll(head, sub);
            box.getChildren().add(item);
        }
        return box;
    }

    // ---------------- 技术笔记 ----------------

    private Node notesBlock(Model.Task t) {
        VBox box = new VBox(8);
        List<Model.Note> notes = svc.notes(t.id());
        if (notes.isEmpty()) {
            box.getChildren().add(muted("还没有记录，遇到卡点随手记一条"));
        }
        for (Model.Note n : notes) {
            VBox card = new VBox(4);
            card.getStyleClass().add("round-box");
            String head = (n.category().isBlank() ? "" : "[" + n.category() + "] ") + n.title();
            Label title = new Label(head);
            title.setWrapText(true);
            title.setMaxWidth(Double.MAX_VALUE);
            title.setStyle("-fx-font-weight: bold; -fx-font-size: 12.5px;");
            card.getChildren().add(title);
            if (!n.symptom().isBlank()) {
                card.getChildren().add(noteLine("现象", n.symptom()));
            }
            if (!n.solution().isBlank()) {
                card.getChildren().add(noteLine("解决", n.solution()));
            }
            String meta = "记录于 " + Times.display(n.createdAt())
                    + (n.timeCostMin() > 0 ? " · 耗时 " + n.timeCostMin() + " 分钟" : "");
            card.getChildren().add(muted(meta));
            box.getChildren().add(card);
        }
        Button add = new Button("+ 记录技术难点");
        add.getStyleClass().add("btn-ghost");
        add.setOnAction(e -> Dialogs.addNote(svc, t.id(), onChanged));
        box.getChildren().add(add);
        return box;
    }

    private Node noteLine(String key, String value) {
        Label v = new Label(value);
        v.setWrapText(true);
        v.setMaxWidth(Double.MAX_VALUE);
        v.getStyleClass().add("field-value");
        return new VBox(1, smallLabel(key), v);
    }

    // ---------------- 小工具 ----------------

    private Node section(String title, Node content) {
        Label h = new Label(title);
        h.setStyle("-fx-font-weight: bold; -fx-font-size: 13px; -fx-text-fill: " + Theme.ink("#374151") + ";");
        return new VBox(8, h, content);
    }

    private Label smallLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("field-label");
        return l;
    }

    private Label muted(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted");
        l.setWrapText(true);
        l.setMaxWidth(Double.MAX_VALUE);
        return l;
    }

    private String blankTo(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }

    private String resultText(String result, String taskStatus) {
        if (result == null) {
            return "-";
        }
        switch (result) {
            case "PENDING":
                // 任务都过了测试阶段，这一轮却还挂着待定 —— 说明那一轮没记结果（老数据都是这样），
                // 直接显示「测试中」是在骗人
                return Statuses.TESTING.equals(taskStatus) ? "检查中" : "结果未记录";
            case "PASS": return "通过";
            case "FAIL": return "不通过";
            case "PARTIAL": return "部分通过";
            case "ABORTED": return "未完成（流转中止）";
            default: return result;
        }
    }
}

