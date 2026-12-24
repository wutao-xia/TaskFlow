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
 * 关于：版本号、免费升级说明、仓库与多用户版入口，外加一本"功能手册"。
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
    public static final String VERSION = "0.0.2";

    /** 开源仓库。 */
    public static final String REPO_URL = "https://github.com/wutao-xia/TaskFlow";

    /** 这个 url 值表示「就地检查更新」，不跳浏览器。 */
    private static final String ACT_CHECK_UPDATE = "update:check";

    /** 多用户联网版（占位地址）。 */
    public static final String CLOUD_URL = "https://taskflow.example.com/multiuser";

    /** 多用户版 B 端（团队/公司内网部署）占位地址。 */
    public static final String CLOUD_B_URL = "https://taskflow.example.com/enterprise";

    /** 多用户版 C 端（个人多设备同步）占位地址。 */
    public static final String CLOUD_C_URL = "https://taskflow.example.com/personal";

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

    /** 帮助 ▸ 免费升级：版本号、升级方式、检查新版本。 */
    public static void openUpgrade(Window owner, Path dataDir) {
        Stage stage = newStage(owner, "免费升级 · 任务管理系统 V" + VERSION, 760, 560);
        stage.setTitle("免费升级");
        Node page = page("免费升级",
                "版本 " + VERSION + "  ·  永久免费：不订阅、不内购、没有广告、没有功能阉割版",
                List.of(
                        "怎么升级：点下面的「检查新版本」。有新版本会自动下载，下载完点「立即安装」——"
                                + "程序关闭、覆盖原目录、自动重新打开，不用自己解压拷文件。"
                                + "启动时每天也会自动查一次，有新版才提示。",
                        "升级不动数据：任务数据在你的电脑上（默认 Documents\\TaskFlow），"
                                + "和程序目录分开放，换版本、覆盖安装都不会碰它；更新前还会先备份一份数据库。",
                        "升级前建议先备份：顶栏「备份还原 ▸ 备份」一键备数据库和附件，出问题能原地还原。",
                        "为什么免费还要做：这就是个自己每天用的任务管理系统，顺手做扎实了。以后的多用户版会有单独的授权方式，"
                                + "单机版一直免费，不会变成「先用后收费」。",
                        "版本历史：V0.0.1（2026-12）首个对外版本 —— 任务 / 任务组 / 日历 / 时间线 / 看板 / 今日待办 / "
                                + "日报年报 / 统计 / 回收站 / 附件中心 / 备份还原 / 人员名单 / 本地账号与个人中心 / 功能手册。"
                                + "小版本只修 bug，功能版本第二位加一，每次都在下面这个更新日志里写清楚改了什么。"),
                List.of(
                        new Link("检查新版本", ACT_CHECK_UPDATE),
                        new Link("开源仓库", REPO_URL),
                        new Link("看功能手册", "")));
        show(stage, page);
    }

    /** 帮助 ▸ 多用户版（B端 / C端）：说清定位和怎么迁移，链接先占位。 */
    public static void openMulti(Window owner, boolean b2b) {
        String title = b2b ? "多用户版（B端）" : "多用户版（C端）";
        Stage stage = newStage(owner, title, 760, 600);
        stage.setTitle(title);
        Node page = b2b
                ? page(title,
                        "面向团队/公司：一台服务器，多人同时用，权限按角色分",
                        List.of(
                                "和单机版的区别：单机版是本机一个账号、数据只在这台电脑；B端是内网部署一套服务，"
                                        + "每个人用自己的账号登录，看到的是同一份任务数据。",
                                "计划里的能力：按部门/项目分权（谁能看、谁能改、谁能删）、操作审计（谁在什么时候改了什么）、"
                                        + "任务指派与消息提醒、批量导入导出、按人/按组的报表。",
                                "为什么要等：多用户不是「加个登录框」那么简单 —— 并发写、冲突合并、权限边界、"
                                        + "数据备份策略都得重做一遍，草率上线比单机版更难用。",
                                "迁移方式（规划）：单机版的 taskflow.db 可以直接导进 B 端做初始数据，"
                                        + "人员名单按 xlsx 导入，历史任务和附件都保留。",
                                "现在能做的准备：把人员名单维护好（只有姓名必填），部门/岗位填起来，"
                                        + "将来按部门分权时能直接用。"),
                        List.of(new Link("B端介绍页（占位）", CLOUD_B_URL),
                                new Link("预约/反馈（占位）", REPO_URL + "/issues")))
                : page(title,
                        "面向个人：多台设备同步同一份任务数据",
                        List.of(
                                "和单机版的区别：C端把数据放在你自己的云空间（或自建的小服务器），"
                                        + "家里电脑、公司电脑、笔记本看到的是同一份任务，改完自动同步。",
                                "计划里的能力：多设备同步、离线可用（联网后合并）、手机端快速记一条、"
                                        + "换电脑不用拷数据库。",
                                "隐私口径（规划）：默认端到端加密，服务端拿不到任务内容；也可以完全自建，"
                                        + "不经过任何第三方。",
                                "迁移方式（规划）：单机版在「设置 ▸ 备份」导出一份，C 端首次登录时导入即可，"
                                        + "附件一起带走。",
                                "现在能做的准备：把数据库放在你会长期保留的位置（默认 Documents\\TaskFlow），"
                                        + "定期备份，迁移时直接拿最新备份。"),
                        List.of(new Link("C端介绍页（占位）", CLOUD_C_URL),
                                new Link("反馈（占位）", REPO_URL + "/issues")));
        show(stage, page);
    }

    /** 帮助 ▸ 关于我们。 */
    public static void openAbout(Window owner) {
        Stage stage = newStage(owner, "关于我们", 720, 520);
        stage.setTitle("关于我们");
        Node page = page("关于我们",
                "一个自己每天在用的本机任务管理系统",
                List.of(
                        "谁做的：一个写了十年代码的后端，做这个的起因很简单 —— 手上同时压着五六个项目的活，"
                                + "用表格记会乱，用在线工具又要连外网、还要被按人头收费。",
                        "怎么做的：JavaFX + SQLite，单文件数据库、离线可用、启动快，不装服务、不要账号体系之外的任何东西。"
                                + "所有数据都留在本机，程序不联网（除了你点链接的时候）。",
                        "做给谁：一个人管一摊事的场景 —— 研发、运维、实施、销售、行政、装修、生产都行；一个人扛几摊事也能用。"
                                + "多人协作请等 B 端多用户版。",
                                "反馈：功能建议和 bug 都欢迎，走开源仓库的 issue。说清「你当时想干什么、点了哪里、发生了什么」，"
                                + "比截图更容易定位。"),
                List.of(new Link("开源仓库", REPO_URL),
                        new Link("问题反馈", REPO_URL + "/issues"),
                        new Link("更新日志", RELEASE_URL)));
        show(stage, page);
    }

    // ---------------- 通用窗体 ----------------

    /** 说明页底部的一个链接按钮；url 留空表示"看功能手册"。 */
    private record Link(String title, String url) {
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
                    if (ACT_CHECK_UPDATE.equals(k.url())) {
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
        Label free = new Label("免费升级：不订阅、不内购、不看广告。升级就是把新版程序覆盖过去，"
                + "数据在你的电脑上（默认 Documents\\TaskFlow），换版本不会动数据。"
                + "手册内容写在 help/features.md，你可以自己改字、换截图。");
        free.getStyleClass().add("muted");
        free.setWrapText(true);

        Hyperlink repo = link("开源仓库", REPO_URL);
        Hyperlink cloud = link("多用户联网版", CLOUD_URL);
        Hyperlink release = new Hyperlink("检查新版本");
        release.setOnAction(e -> com.taskflow.update.UpdateUI.checkManually(
                Dialogs.ownerWindow(), dataDir));
        HBox links = new HBox(16, repo, cloud, release);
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
