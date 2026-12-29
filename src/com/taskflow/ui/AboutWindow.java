package com.taskflow.ui;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 关于：版本号、更新与联网说明、仓库入口，外加一本"功能手册"。
 *
 * <p>功能手册不是写死在代码里的：左边是功能树（组 → 功能），右边显示选中那一条的
 * 入口、截图和说明。内容来自 {@code help/features.md}，优先读数据目录下的同名文件
 * （用户自己改得动），没有就用打进程序里的那份。截图从 {@code about/} 目录取。
 *
 * <p>md 的写法（故意只支持这几条，够用且不会写坏）：
 * <pre>
 * # 分组名
 * ## 功能名
 * 入口：顶栏「任务」
 * ![截图](01-tasks.png)
 * 正文，空行分段
 * </pre>
 */
public final class AboutWindow {

    /** 版本号：只改这里一处 —— 标题栏、关于页、jpackage 的 --app-version、更新检查全从这里取。 */
    public static final String VERSION = "0.0.3";

    /** 开源仓库。 */
    public static final String REPO_URL = "https://github.com/wutao-xia/TaskFlow";

    /** 当前版本的发布日（跟 update.txt 里 v0.0.3 的发布日一致）。 */
    public static final String RELEASE_DATE = "2026-12-29";

    /** Gitee 镜像：还没开通，留空表示占位，开通后把地址填进来即可。 */
    public static final String GITEE_URL = "";

    /** 技术支持。 */
    public static final String SUPPORT_QQ = "441033618";
    public static final String SUPPORT_MAIL = "tao441033618@hotmail.com";

    /** 这个 url 值表示「就地检查更新」，不跳浏览器。 */
    private static final String ACT_CHECK_UPDATE = "update:check";

    /** 新版本发布页：检查更新就跳这里。 */
    public static final String RELEASE_URL = REPO_URL + "/releases";

    private AboutWindow() {
    }

    /** 手册里的一条功能。 */
    private record Doc(String group, String title, String where, String image, String body) {
    }

    public static void open(Window owner) {
        open(owner, null);
    }

    /** 帮助 ▸ 功能介绍：左树右详情的手册。 */
    public static void open(Window owner, Path dataDir) {
        openManual(owner, dataDir);
    }

    public static void openManual(Window owner, Path dataDir) {
        Stage stage = newStage(owner, "功能介绍 · 任务管理系统 V" + VERSION, 1120, 780);

        List<Doc> docs = loadDocs(dataDir);
        BorderPane root = new BorderPane();
        root.getStyleClass().add("page");
        root.setTop(header(docs.size(), dataDir));
        root.setCenter(manual(docs, System.getProperty("taskflow.preview.about.item")));
        root.setBottom(footer());
        show(stage, root);
    }

    /** 帮助 ▸ 关于我们：版本与发布日期、运行环境、仓库地址、技术支持。 */
    public static void openAbout(Window owner, Path dataDir) {
        Stage stage = newStage(owner, "关于我们", 720, 528);

        // 标题区：图标 + 产品名 + 版本行（对照 IDE 的 About 排法：先说清"这是什么、哪个版本"）
        javafx.scene.image.ImageView icon = null;
        try {
            javafx.scene.image.Image img = new javafx.scene.image.Image(
                    AboutWindow.class.getResource("/app-96.png").toExternalForm());
            icon = new javafx.scene.image.ImageView(img);
            icon.setFitWidth(64);
            icon.setFitHeight(64);
            icon.setPreserveRatio(true);
            icon.setSmooth(true);
        } catch (Exception ignored) {
            // 图标取不到就只显示文字，不影响信息
        }
        Label name = new Label("任务管理系统");
        name.setStyle("-fx-font-size: 24px; -fx-font-weight: bold;");
        Label ver = new Label("版本 " + VERSION + "　·　发布于 " + RELEASE_DATE);
        ver.getStyleClass().add("muted");
        Label tag = new Label("单机 · 离线 · 永久免费");
        tag.getStyleClass().add("muted");
        VBox titleBox = new VBox(4, name, ver, tag);
        titleBox.setAlignment(Pos.CENTER_LEFT);
        HBox head = icon == null ? new HBox(titleBox) : new HBox(14, icon, titleBox);
        head.setAlignment(Pos.CENTER_LEFT);

        Label runtime;
        try {
            runtime = new Label(System.getProperty("java.vm.name", "Java") + " "
                    + System.getProperty("java.version", "?") + "  /  JavaFX "
                    + System.getProperty("javafx.version", "21") + "  （随包内置，目标机器无需另装 Java）");
        } catch (Exception e) {
            runtime = new Label("随包内置 OpenJDK 21 + JavaFX 21，目标机器无需另装 Java");
        }
        runtime.getStyleClass().add("muted");
        runtime.setWrapText(true);

        Label env = new Label("Windows 10 / 11（64 位）·  数据存 SQLite 单文件，完全离线；"
                + "换机器把程序目录和数据目录一起拷走即可");
        env.getStyleClass().add("muted");
        env.setWrapText(true);

        Label data = new Label(dataDir == null ? "Documents\\TaskFlow" : dataDir.toString());
        data.getStyleClass().add("muted");
        data.setWrapText(true);

        Hyperlink gh = link("github.com/wutao-xia/TaskFlow", REPO_URL);
        Label gitee = new Label(GITEE_URL.isBlank()
                ? "待开通（占位，开通后这里换成 gitee 镜像地址）" : GITEE_URL);
        gitee.getStyleClass().add("muted");
        HBox ghRow = new HBox(10, gh, new Label("  Gitee："), gitee);
        ghRow.setAlignment(Pos.CENTER_LEFT);

        Hyperlink mail = new Hyperlink(SUPPORT_MAIL);
        mail.setOnAction(e -> openUrl("mailto:" + SUPPORT_MAIL));
        Label qq = new Label("QQ " + SUPPORT_QQ + "　·　邮箱");
        HBox supportRow = new HBox(8, qq, mail);
        supportRow.setAlignment(Pos.CENTER_LEFT);

        Label license = new Label("Apache-2.0：可自由使用、修改、再分发，保留出处与许可声明即可。"
                + "程序内打包的 OpenJDK / JavaFX（GPLv2 + Classpath Exception）、sqlite-jdbc（Apache-2.0）"
                + "等第三方声明见程序目录的 NOTICE.txt 与 LICENSE.txt。");
        license.getStyleClass().add("muted");
        license.setWrapText(true);

        Label note = new Label("任务数据只留在本机，只有「检查更新」和点链接时才联网；"
                + "升级是新版覆盖旧版，数据目录不参与覆盖（更新前还会先备份一份数据库）。");
        note.getStyleClass().add("muted");
        note.setWrapText(true);

        // 用 GridPane 而不是一行行 HBox：栏目名固定一列，内容一列吃满剩余宽度，
        // 长句子才会在卡片右边缘换行，而不是在中间就折掉、右边留一片空白
        javafx.scene.layout.GridPane rows = new javafx.scene.layout.GridPane();
        rows.setHgap(12);
        rows.setVgap(10);
        javafx.scene.layout.ColumnConstraints keyCol = new javafx.scene.layout.ColumnConstraints();
        keyCol.setMinWidth(76);
        keyCol.setPrefWidth(76);
        keyCol.setMaxWidth(76);
        javafx.scene.layout.ColumnConstraints valCol = new javafx.scene.layout.ColumnConstraints();
        valCol.setHgrow(Priority.ALWAYS);
        valCol.setFillWidth(true);
        rows.getColumnConstraints().addAll(keyCol, valCol);
        int r = 0;
        row(rows, r++, "运行环境", env);
        row(rows, r++, "运行时", runtime);
        row(rows, r++, "数据目录", data);
        row(rows, r++, "GitHub", new HBox(gh));
        row(rows, r++, "Gitee", gitee);
        row(rows, r++, "技术支持", supportRow);
        row(rows, r++, "许可", license);

        // 按钮只留两件事：把排查信息拿走、告诉我去哪儿反馈。
        // 检查更新在「帮助 ▸ 检查更新…」里有专门入口，许可全文在 NOTICE/LICENSE.txt 里，
        // 关窗点右上角 × 或按 Esc 都行 —— 都堆在这一行只会让人犹豫点哪个。
        HBox buttons = new HBox(10);
        buttons.setAlignment(Pos.CENTER_LEFT);
        Button diag = new Button("复制诊断信息");
        diag.getStyleClass().add("btn-ghost");
        diag.setTooltip(new javafx.scene.control.Tooltip(
                "把版本、系统、目录、更新日志复制到剪贴板；只有路径和版本，没有任务内容"));
        diag.setOnAction(e -> copyDiagnostics(dataDir));
        Button issue = new Button("问题反馈");
        issue.getStyleClass().add("btn-primary");
        issue.setOnAction(e -> feedbackDialog(dataDir));
        buttons.getChildren().addAll(issue, diag);

        VBox box = new VBox(14, head, new javafx.scene.control.Separator(), rows, note, buttons);
        box.setPadding(new Insets(22, 26, 20, 26));
        box.getStyleClass().add("settings-card");

        ScrollPane sp = new ScrollPane(box);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("edge-to-edge");
        box.maxWidthProperty().bind(sp.widthProperty().subtract(24));
        show(stage, sp);
    }

    /** 关于页一行：左边固定的栏目名，右边内容（可换行、可放链接）。 */
    private static void row(javafx.scene.layout.GridPane g, int row, String key, Node value) {
        Label k = new Label(key);
        k.setStyle("-fx-text-fill: #6b7280;");
        g.add(k, 0, row);
        if (value instanceof Label l) {
            l.setWrapText(true);
            l.setMaxWidth(Double.MAX_VALUE);
        }
        if (value instanceof Region reg) {
            reg.setMaxWidth(Double.MAX_VALUE);
        }
        javafx.scene.layout.GridPane.setHgrow(value, Priority.ALWAYS);
        javafx.scene.layout.GridPane.setFillWidth(value, true);
        g.add(value, 1, row);
    }

    // ---------------- 通用窗体 ----------------

    /** 说明页底部的一个链接按钮；url 留空表示"看功能手册"。 */
    private record Link(String title, String url, Runnable action) {
        Link(String title, String url) {
            this(title, url, null);
        }
    }

    /** 说明类页面：大标题 + 副标题 + 若干段落 + 底部链接按钮。 */
    private static Node page(String title, String subtitle, List<String> paras, List<Link> links) {
        Label t = new Label(title);
        t.setStyle("-fx-font-size: 22px; -fx-font-weight: bold;");
        Label sub = new Label(subtitle);
        sub.getStyleClass().add("muted");
        sub.setWrapText(true);
        VBox box = new VBox(12, t, sub);
        box.setPadding(new Insets(20, 24, 18, 24));
        box.getStyleClass().add("settings-card");
        for (String para : paras) {
            Label l = new Label(para);
            l.setWrapText(true);
            l.setStyle("-fx-line-spacing: 3;");
            box.getChildren().add(l);
        }
        if (!links.isEmpty()) {
            HBox row = new HBox(10);
            row.setAlignment(Pos.CENTER_LEFT);
            for (Link k : links) {
                Button b = new Button(k.title());
                b.getStyleClass().add("btn-ghost");
                b.setOnAction(e -> {
                    if (k.action() != null) {
                        k.action().run();
                    } else if (ACT_CHECK_UPDATE.equals(k.url())) {
                        com.taskflow.update.UpdateUI.checkManually(Dialogs.ownerWindow(), null);
                    } else if (k.url() == null || k.url().isBlank()) {
                        openManual(null, null);
                    } else {
                        openUrl(k.url());
                    }
                });
                row.getChildren().add(b);
            }
            box.getChildren().add(row);
        }
        ScrollPane sp = new ScrollPane(box);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("edge-to-edge");
        box.maxWidthProperty().bind(sp.widthProperty().subtract(30));
        return sp;
    }

    private static Stage newStage(Window owner, String title, double w, double h) {
        Stage stage = new Stage();
        stage.initModality(Modality.NONE);
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.setTitle(title);
        stage.setWidth(w);
        stage.setHeight(h);
        stage.setMinWidth(Math.min(w, 640));
        stage.setMinHeight(Math.min(h, 420));
        return stage;
    }

    private static void show(Stage stage, Node content) {
        Scene scene = new Scene((javafx.scene.Parent) content, stage.getWidth(), stage.getHeight());
        scene.getStylesheets().add(AboutWindow.class.getResource("/app.css").toExternalForm());
        Theme.applyScene(scene);
        // 这类说明窗是独立 Stage，不是 Dialog，Esc 不会自动生效；
        // 看手册时手一直放在 Esc 上，退不出去就得去找右上角的叉，很别扭
        scene.getAccelerators().put(
                new javafx.scene.input.KeyCodeCombination(javafx.scene.input.KeyCode.ESCAPE),
                stage::close);
        stage.setScene(scene);
        stage.show();
        Screenshot.captureWindow(stage, "taskflow.screenshot.about");
    }

    // ---------------- 头部 ----------------

    private static Node header(int docCount, Path dataDir) {
        Label name = new Label("任务管理系统");
        name.setStyle("-fx-font-size: 26px; -fx-font-weight: bold;");
        Label ver = new Label("版本 " + VERSION + "  ·  永久免费  ·  单机本地存储  ·  功能手册 " + docCount + " 条");
        ver.getStyleClass().add("muted");
        Label free = new Label("永久免费：不订阅、不内购、不看广告。升级就是点「检查更新…」把新版覆盖过去，"
                + "数据在你的电脑上（默认 Documents\\TaskFlow），换版本不会动数据。"
                + "手册内容写在 help/features.md，你可以自己改字、换截图。");
        free.getStyleClass().add("muted");
        free.setWrapText(true);

        Hyperlink repo = link("开源仓库", REPO_URL);
        Hyperlink release = new Hyperlink("检查新版本");
        release.setOnAction(e -> com.taskflow.update.UpdateUI.checkManually(
                Dialogs.ownerWindow(), dataDir));
        HBox links = new HBox(16, repo, release);
        links.setAlignment(Pos.CENTER_LEFT);

        VBox box = new VBox(6, name, ver, free, links);
        box.setPadding(new Insets(16, 22, 12, 22));
        box.getStyleClass().add("settings-card");
        return box;
    }

    private static Hyperlink link(String text, String url) {
        Hyperlink h = new Hyperlink(text + " ↗");
        h.setOnAction(e -> openUrl(url));
        return h;
    }

    private static void openUrl(String url) {
        try {
            if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
                return;
            }
        } catch (Exception ignored) {
            // 落到下面的提示
        }
        Dialogs.info("这台机器打不开浏览器，地址是：\n" + url);
    }

    /** 帮助 ▸ 关于我们 ▸ 问题反馈：三条反馈路径。 */
    public static void openFeedback(Path dataDir) {
        feedbackDialog(dataDir);
    }

    /**
     * 问题反馈：不是所有人都有 GitHub 账号，所以给三条路，排在最前的是完全不需要注册的邮箱。
     *
     * <p>「用邮件反馈」会先把诊断信息放进剪贴板，再打开邮件客户端 —— mailto 的正文有长度上限，
     * 直接把 40 行更新日志塞进 URL 会被截断，粘一次反而稳。
     */
    private static void feedbackDialog(Path dataDir) {
        Stage stage = newStage(Dialogs.ownerWindow(), "问题反馈", 660, 470);

        Label t = new Label("问题反馈");
        t.getStyleClass().add("page-title");
        Label sub = new Label("没有 GitHub 账号也能反馈：邮件最快，QQ 也行；GitHub Issue 只是多一个公开可追踪的地方。");
        sub.getStyleClass().add("muted");
        sub.setWrapText(true);

        Label mailTitle = new Label("① 邮箱　" + SUPPORT_MAIL);
        mailTitle.setStyle("-fx-font-weight: bold;");
        Label mailBody = new Label("点「用邮件反馈」：程序先把版本、系统、数据目录、更新日志复制到剪贴板，"
                + "再打开你的邮件客户端。你只要写清三件事 —— 点了什么、期望什么、实际什么，"
                + "然后把剪贴板里的诊断信息粘在末尾发出去。附截图更好，直接拖进邮件。");
        mailBody.getStyleClass().add("muted");
        mailBody.setWrapText(true);

        Label qqTitle = new Label("② QQ　" + SUPPORT_QQ);
        qqTitle.setStyle("-fx-font-weight: bold;");
        Label qqBody = new Label("直接加好友发消息，报错截图发原图（别用压缩过的转发图），能看清那行报错就够定位了。");
        qqBody.getStyleClass().add("muted");
        qqBody.setWrapText(true);

        Label ghTitle = new Label("③ GitHub Issue（需要账号）");
        ghTitle.setStyle("-fx-font-weight: bold;");
        Hyperlink ghIssue = new Hyperlink(REPO_URL + "/issues");
        ghIssue.setOnAction(e -> openUrl(REPO_URL + "/issues"));
        Label ghBody = new Label("有 GitHub 账号的话优先发这里：能贴日志、能追进度，别人遇到同样问题也搜得到。没有账号不用注册也能用上面两种。");
        ghBody.getStyleClass().add("muted");
        ghBody.setWrapText(true);

        VBox body = new VBox(6, mailTitle, mailBody, qqTitle, qqBody, ghTitle, ghBody, ghIssue);
        body.setPadding(new Insets(8, 0, 0, 0));

        Button mail = new Button("用邮件反馈");
        mail.getStyleClass().add("btn-primary");
        mail.setOnAction(e -> {
            copyDiagnosticsQuietly(dataDir);
            String subject = "[TaskFlow " + VERSION + "] 问题反馈";
            String text = "现象（点了什么 / 期望什么 / 实际什么）：\n\n\n"
                    + "复现步骤：\n1. \n2. \n\n"
                    + "版本：" + VERSION + "　系统：" + System.getProperty("os.name", "?")
                    + " " + System.getProperty("os.version", "?") + "\n"
                    + "（诊断信息已复制到剪贴板，按 Ctrl+V 粘到这里）\n";
            openUrl("mailto:" + SUPPORT_MAIL + "?subject=" + enc(subject) + "&body=" + enc(text));
        });
        Button copy = new Button("只复制诊断信息");
        copy.getStyleClass().add("btn-ghost");
        copy.setOnAction(e -> copyDiagnostics(dataDir));
        HBox acts = new HBox(10, mail, copy);
        acts.setAlignment(Pos.CENTER_LEFT);

        Label tip = new Label("按 Esc 或点右上角 × 关闭本页。");
        tip.getStyleClass().add("muted");
        tip.setStyle("-fx-font-size: 11px;");

        VBox box = new VBox(12, t, sub, new javafx.scene.control.Separator(), body, acts, tip);
        box.setPadding(new Insets(20, 24, 18, 24));
        box.getStyleClass().add("settings-card");

        ScrollPane sp = new ScrollPane(box);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        sp.getStyleClass().add("edge-to-edge");
        box.maxWidthProperty().bind(sp.widthProperty().subtract(24));
        show(stage, sp);
        Screenshot.captureWindow(stage, "taskflow.screenshot.feedback");
    }

    /** mailto 参数要按 UTF-8 百分号编码，否则中文标题在部分邮件客户端里会变成乱码。 */
    private static String enc(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** 复制诊断信息但不弹提示（「用邮件反馈」里紧接着要开邮件客户端，多一个提示框反而碍事）。 */
    private static void copyDiagnosticsQuietly(Path dataDir) {
        try {
            javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
            cc.putString(reportText(dataDir));
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(cc);
        } catch (Exception ignored) {
            // 复制不了也不影响发邮件，用户可以把现象说清楚
        }
    }

    /**
     * 把排查要用的东西拼成一段文本塞进剪贴板。
     *
     * <p>用户报故障时最常发生的是"就说一句用不了"，来回问五六轮。这里把版本、系统、
     * 目录、更新日志一次给全，粘贴即可，而且不含任何任务内容（只有路径和版本）。
     */
    private static void copyDiagnostics(Path dataDir) {
        String text = reportText(dataDir);
        try {
            javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
            cc.putString(text);
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(cc);
            Dialogs.info("诊断信息已复制到剪贴板（" + text.length() + " 字）。\n"
                    + "粘到反馈里就行 —— 里面只有版本、路径和更新日志，没有任务内容。");
        } catch (Exception e) {
            Dialogs.info("复制到剪贴板失败，把下面这段发过来也一样：\n\n" + text);
        }
    }

    private static String reportText(Path dataDir) {
        StringBuilder sb = new StringBuilder();
        sb.append("TaskFlow ").append(VERSION).append('\n');
        sb.append("时间: ").append(java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n');
        sb.append("系统: ").append(System.getProperty("os.name", "?")).append(' ')
                .append(System.getProperty("os.version", "?")).append(' ')
                .append(System.getProperty("os.arch", "?")).append('\n');
        sb.append("Java: ").append(System.getProperty("java.version", "?")).append('\n');
        sb.append("程序目录: ").append(String.valueOf(com.taskflow.update.Updater.appDir())).append('\n');
        sb.append("数据目录: ").append(dataDir == null ? "?" : dataDir.toString()).append('\n');
        Path st = com.taskflow.update.UpdateState.stateDir();
        sb.append("状态目录: ").append(st).append('\n');
        sb.append("---- update-state.properties ----\n")
                .append(tailOf(st.resolve("update-state.properties"), 40));
        sb.append("---- update.log（末尾 40 行）----\n")
                .append(tailOf(st.resolve("update.log"), 40));
        return sb.toString();
    }

    private static String tailOf(Path f, int lines) {
        try {
            if (!java.nio.file.Files.isRegularFile(f)) {
                return "（没有这个文件）\n";
            }
            java.util.List<String> all =
                    java.nio.file.Files.readAllLines(f, java.nio.charset.StandardCharsets.UTF_8);
            int from = Math.max(0, all.size() - lines);
            return String.join("\n", all.subList(from, all.size())) + "\n";
        } catch (Exception e) {
            return "（读取失败：" + e.getMessage() + "）\n";
        }
    }

    // ---------------- 手册：左树右详情 ----------------

    private static Node manual(List<Doc> docs, String preselect) {
        TreeItem<String> hiddenRoot = new TreeItem<>("手册");
        Map<String, TreeItem<String>> groups = new LinkedHashMap<>();
        Map<TreeItem<String>, Doc> byNode = new LinkedHashMap<>();

        for (Doc d : docs) {
            TreeItem<String> g = groups.computeIfAbsent(d.group(), k -> {
                TreeItem<String> item = new TreeItem<>(k);
                item.setExpanded(true);
                hiddenRoot.getChildren().add(item);
                return item;
            });
            TreeItem<String> leaf = new TreeItem<>(d.title());
            g.getChildren().add(leaf);
            byNode.put(leaf, d);
        }

        TreeView<String> tree = new TreeView<>(hiddenRoot);
        tree.setShowRoot(false);
        tree.setPrefWidth(250);
        tree.setMinWidth(190);

        ScrollPane detail = new ScrollPane(welcome(docs, byNode.keySet().stream().findFirst().orElse(null), tree));
        detail.setFitToWidth(true);
        detail.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        detail.getStyleClass().add("edge-to-edge");

        tree.getSelectionModel().selectedItemProperty().addListener((obs, o, n) -> {
            Doc d = n == null ? null : byNode.get(n);
            if (d == null) {
                return;
            }
            detail.setContent(article(d));
            detail.setVvalue(0);
        });

        SplitPane sp = new SplitPane(tree, detail);
        sp.setDividerPositions(0.26);
        for (Map.Entry<TreeItem<String>, Doc> e : byNode.entrySet()) {
            if (preselect != null && e.getValue().title().contains(preselect)) {
                TreeItem<String> leaf = e.getKey();
                javafx.application.Platform.runLater(() -> tree.getSelectionModel().select(leaf));
                break;
            }
        }
        return sp;
    }

    private static Node welcome(List<Doc> docs, TreeItem<String> firstLeaf, TreeView<String> tree) {
        Label t = new Label("功能手册");
        t.getStyleClass().add("page-title");
        Label sub = new Label("左边按分组列了 " + docs.size()
                + " 条功能，点一条看它的入口、截图和说明。截图是当前版本的真实界面，点图能放大。"
                + "如果你把 help/features.md 改过，这里显示的就是你改后的版本。");
        sub.getStyleClass().add("muted");
        sub.setWrapText(true);
        VBox box = new VBox(10, t, sub);
        box.setPadding(new Insets(18, 22, 18, 22));
        // 进来先展开第一条，不用手点
        if (firstLeaf != null) {
            javafx.application.Platform.runLater(() -> tree.getSelectionModel().select(firstLeaf));
        }
        return box;
    }

    private static Node article(Doc d) {
        Label title = new Label(d.title());
        title.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");
        title.setWrapText(true);

        VBox box = new VBox(10, title);
        box.setPadding(new Insets(18, 22, 22, 22));

        if (d.where() != null && !d.where().isBlank()) {
            Label where = new Label("入口：" + d.where());
            where.getStyleClass().add("muted");
            where.setWrapText(true);
            box.getChildren().add(where);
        }

        if (d.image() != null && !d.image().isBlank()) {
            Node shot = shot(d.image(), d.title(), 700);
            if (shot != null) {
                box.getChildren().add(shot);
            }
        }

        for (String para : d.body().split("\n\n")) {
            String text = para.trim();
            if (text.isEmpty()) {
                continue;
            }
            Label p = new Label(text);
            p.setWrapText(true);
            p.setStyle("-fx-line-spacing: 3;");
            box.getChildren().add(p);
        }
        return box;
    }

    /** 图片：先找数据目录 help/ 下的同名图，再找程序里打包的 about/。 */
    private static Node shot(String file, String title, int width) {
        java.net.URL url = imageUrl(file);
        if (url == null) {
            Label miss = new Label("截图缺失：" + file);
            miss.getStyleClass().add("muted");
            return miss;
        }
        Image img = new Image(url.toExternalForm());
        ImageView iv = new ImageView(img);
        iv.setPreserveRatio(true);
        iv.setSmooth(true);
        iv.setFitWidth(Math.min(width, img.getWidth()));

        StackPane holder = new StackPane(iv);
        holder.setAlignment(Pos.TOP_LEFT);
        holder.setCursor(javafx.scene.Cursor.HAND);
        holder.setOnMouseClicked(e -> zoom(url, title));
        javafx.scene.control.Tooltip.install(holder,
                new javafx.scene.control.Tooltip("点一下看大图"));
        VBox wrap = new VBox(holder);
        wrap.setMaxWidth(width);
        return wrap;
    }

    private static java.net.URL imageUrl(String file) {
        java.net.URL url = AboutWindow.class.getResource("/about/" + file);
        if (url != null) {
            return url;
        }
        Path local = Path.of(System.getProperty("taskflow.data.dir", ""), "help", file);
        try {
            if (Files.isRegularFile(local)) {
                return local.toUri().toURL();
            }
        } catch (Exception ignored) {
            // 没有就算了
        }
        return null;
    }

    /** 点图放大：最大 80% 屏宽，看得清字。 */
    private static void zoom(java.net.URL url, String title) {
        Image img = new Image(url.toExternalForm());
        double maxW = Math.min(1500,
                javafx.stage.Screen.getPrimary().getVisualBounds().getWidth() * 0.8);
        ImageView big = new ImageView(img);
        big.setPreserveRatio(true);
        big.setSmooth(true);
        big.setFitWidth(Math.min(maxW, img.getWidth()));

        ScrollPane sp = new ScrollPane(big);
        sp.setFitToWidth(true);

        Stage st = new Stage();
        st.setTitle(title);
        st.setScene(new Scene(sp,
                Math.min(maxW + 24, img.getWidth() + 24),
                Math.min(920, img.getHeight() + 24)));
        st.show();
    }

    // ---------------- md 读取与解析 ----------------

    /** 手册条目清单（"分组 / 功能名"），自检用来确认 md 没被写坏。 */
    public static List<String> docTitles(Path dataDir) {
        List<String> out = new ArrayList<>();
        for (Doc d : loadDocs(dataDir)) {
            out.add(d.group() + " / " + d.title());
        }
        return out;
    }

    /** 截图能不能取到（先数据目录后包内），缺图时关于页会显示"截图缺失"。 */
    public static boolean imageExists(String file) {
        return imageUrl(file) != null;
    }

    /** 读手册：数据目录优先（用户可改），否则用打包进去的那份。 */
    static List<Doc> loadDocs(Path dataDir) {
        Path local = dataDir == null ? null : dataDir.resolve("help/features.md");
        List<String> lines = null;
        if (local != null && Files.isRegularFile(local)) {
            try {
                lines = Files.readAllLines(local, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                lines = null;
            }
        }
        if (lines == null) {
            try (java.io.InputStream in = AboutWindow.class.getResourceAsStream("/help/features.md")) {
                if (in != null) {
                    lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                            .collect(java.util.stream.Collectors.toList());
                }
            } catch (IOException ignored) {
                lines = null;
            }
        }
        if (lines == null || lines.isEmpty()) {
            return List.of(new Doc("手册缺失", "找不到 help/features.md",
                    "", "", "程序里没有打包手册，数据目录里也没有。把 features.md 放到数据目录的 help/ 下就能看到。"));
        }
        return parse(lines);
    }

    /** 只认 # / ## / 入口： / ![..](..) / 普通段落，别的行当成正文。 */
    static List<Doc> parse(List<String> lines) {
        List<Doc> out = new ArrayList<>();
        String group = "其它";
        String title = null;
        String where = "";
        String image = "";
        StringBuilder body = new StringBuilder();

        for (String raw : lines) {
            String line = raw == null ? "" : raw.strip();
            if (line.startsWith("## ")) {
                flush(out, group, title, where, image, body);
                title = line.substring(3).strip();
                where = "";
                image = "";
                body.setLength(0);
                continue;
            }
            if (line.startsWith("# ")) {
                flush(out, group, title, where, image, body);
                group = line.substring(2).strip();
                title = null;
                where = "";
                image = "";
                body.setLength(0);
                continue;
            }
            if (title == null) {
                continue;
            }
            if (line.startsWith("入口：") || line.startsWith("入口:")) {
                where = line.substring(line.indexOf('：') > 0 ? line.indexOf('：') + 1 : 3).strip();
                continue;
            }
            if (line.startsWith("![")) {
                int a = line.indexOf("](");
                int b = line.lastIndexOf(')');
                if (a > 0 && b > a) {
                    image = line.substring(a + 2, b).strip();
                }
                continue;
            }
            if (line.isEmpty()) {
                body.append('\n');
                continue;
            }
            body.append(line).append('\n');
        }
        flush(out, group, title, where, image, body);
        return out;
    }

    private static void flush(List<Doc> out, String group, String title, String where,
                              String image, StringBuilder body) {
        if (title == null || title.isBlank()) {
            return;
        }
        // 段落之间只留一个空行，避免 md 里的空行把版面撑开
        String text = body.toString().replace("\r", "").replaceAll("\n{3,}", "\n\n").strip();
        out.add(new Doc(group, title, where, image, text));
    }

    // ---------------- 底部 ----------------

    private static Node footer() {
        Label left = new Label("数据目录：Documents\\TaskFlow  ·  数据库 taskflow.db  ·  附件 attachments\\"
                + "  ·  手册 help\\features.md");
        left.getStyleClass().add("muted");
        Button close = new Button("关闭");
        close.getStyleClass().add("btn-ghost");
        close.setOnAction(e -> ((Stage) close.getScene().getWindow()).close());
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox box = new HBox(10, left, gap, close);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(10, 18, 12, 22));
        box.getStyleClass().add("foot-bar");
        return box;
    }
}
