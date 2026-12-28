package com.taskflow;

import com.taskflow.db.AppPaths;
import com.taskflow.db.Db;
import com.taskflow.service.TaskService;
import com.taskflow.ui.MainWindow;
import com.taskflow.ui.Screenshot;
import com.taskflow.ui.Seed;
import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.Parent;
import javafx.stage.Screen;
import javafx.stage.Stage;

/**
 * 启动入口。
 * 可用参数：
 *   -Dtaskflow.data.dir=<目录>     指定数据目录（默认 用户目录\Documents\TaskFlow）
 *   -Dtaskflow.seed=true          首次运行插入演示数据
 *   -Dtaskflow.screenshot=<png>   启动后截图并退出（自动化验证用）
 */
public final class Main extends Application {

    /** 标题栏与任务栏共用的名字（版本号只写在 AboutWindow.VERSION 一处）。 */
    public static final String TITLE = "任务管理系统 V" + com.taskflow.ui.AboutWindow.VERSION;

    /** 持有它只是为了不让锁被 GC 掉；进程结束后由操作系统释放。 */
    private static java.nio.channels.FileChannel instanceLock;
    /** 数据目录那把锁（老版本只认它，留着兼容）。 */
    private static java.nio.channels.FileChannel dataLock;

    /**
     * 单实例锁的位置：跟数据目录无关，整台电脑一份。
     *
     * <p>原来锁建在数据目录里，换个 -Dtaskflow.data.dir 就能再开一份 —— 用户明确要求
     * 一台电脑只许开一个，哪怕切目录也不行，所以锁抬到公共位置：
     * 优先 %ProgramData%\TaskFlow（整机唯一，多用户登录也只有一份），
     * 没写权限就退到 %LOCALAPPDATA%\TaskFlow，再不行退到用户目录。
     */
    private static java.nio.file.Path instanceDir() {
        java.util.List<java.nio.file.Path> candidates = new java.util.ArrayList<>();
        String pd = System.getenv("ProgramData");
        if (pd != null && !pd.isBlank()) {
            candidates.add(java.nio.file.Path.of(pd, "TaskFlow"));
        }
        String lad = System.getenv("LOCALAPPDATA");
        if (lad != null && !lad.isBlank()) {
            candidates.add(java.nio.file.Path.of(lad, "TaskFlow"));
        }
        candidates.add(java.nio.file.Path.of(System.getProperty("user.home"), ".taskflow"));
        for (java.nio.file.Path p : candidates) {
            try {
                java.nio.file.Files.createDirectories(p);
                if (java.nio.file.Files.isWritable(p)) {
                    return p;
                }
            } catch (Exception ignore) {
                // 换下一个候选
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    /** 「把已开的那个窗口叫出来」用的握手文件，必须和锁放一起（数据目录可能不是同一个）。 */
    private static java.nio.file.Path wakeFile() {
        return instanceDir().resolve("wake");
    }

    /**
     * 抢整机唯一的实例锁，外加数据目录那把（兼容只看数据目录的老版本）。
     *
     * @return true 抢到了（可以继续启动）；false 已经开着一个 TaskFlow
     */
    private static boolean lockInstance(java.nio.file.Path dataDir) {
        try {
            java.nio.file.Path dir = instanceDir();
            java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(
                    dir.resolve("instance.lock"),
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.WRITE);
            if (ch.tryLock() == null) {
                ch.close();
                return false;
            }
            instanceLock = ch;
        } catch (java.nio.channels.OverlappingFileLockException e) {
            return false;
        } catch (Exception e) {
            // 全局锁建不了就放行，别为了一个保护把正常启动挡死；下面还有数据目录锁兜着
            System.out.println("[TaskFlow] 全局实例锁创建失败（继续用数据目录锁）: " + e.getMessage());
        }
        // 再抢一次数据目录锁：老版本只认这一把，双保险，也防止同一目录被两个进程同时写
        try {
            java.nio.file.Files.createDirectories(dataDir);
            java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(
                    dataDir.resolve(".taskflow.lock"),
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.WRITE);
            if (ch.tryLock() == null) {
                ch.close();
                return false;
            }
            dataLock = ch;
        } catch (java.nio.channels.OverlappingFileLockException e) {
            return false;
        } catch (Exception e) {
            System.out.println("[TaskFlow] 数据目录锁创建失败（忽略）: " + e.getMessage());
        }
        return true;
    }

    /** AppPaths 都建不出来时，按同样的规则猜一个路径，至少让用户知道程序想读写哪儿。 */
    private static java.nio.file.Path guessRoot() {
        String override = System.getProperty("taskflow.data.dir");
        if (override != null && !override.isBlank()) {
            return java.nio.file.Path.of(override.trim());
        }
        String saved = AppPaths.savedWorkspace();
        if (!saved.isEmpty()) {
            try {
                return java.nio.file.Path.of(saved);
            } catch (RuntimeException ignore) {
                // 记的路径不合法就退回默认位置
            }
        }
        return java.nio.file.Path.of(System.getProperty("user.home"), "Documents", "TaskFlow");
    }

    /**
     * 启动期错误的人话解读：reason 是「怎么了」，advice 是「怎么办」。
     * 两件事必须分开——库坏了该改名重建，库是更高版本建的则绝对不能动它。
     */
    private record Diagnosis(String reason, String advice) {}

    private static Diagnosis diagnose(Throwable t, int backups) {
        String raw = t.getMessage() == null || t.getMessage().isBlank()
                ? t.getClass().getSimpleName() : t.getMessage().trim();
        String low = raw.toLowerCase();

        if (low.contains("更新版本的 taskflow")) {
            return new Diagnosis(raw,
                    "处理办法：换回新版本的 TaskFlow 打开，别用旧版本往里写。\n"
                            + "如果手上只剩旧版本，先把整个数据目录复制一份留底再动手。");
        }
        if (low.contains("not a database") || low.contains("notadb")) {
            return new Diagnosis(
                    "这个文件不是有效的数据库：可能被别的程序改坏、被同名文件覆盖，"
                            + "或者误把别的文件改名成了 taskflow.db\n（原始信息：" + raw + "）",
                    backups > 0
                            ? "处理办法：把数据目录里的 taskflow.db 改名为 taskflow.db.broken，重启后程序会建一个空库；\n"
                                    + "再进「备份还原 → 还原」把上面那个最新备份导回来。"
                            : "处理办法：把数据目录里的 taskflow.db 改名为 taskflow.db.broken，重启后程序会建一个空库；\n"
                                    + "坏掉的那个文件还在，可以用 sqlite 工具打开抢救，或找回它的历史版本。");
        }
        if (low.contains("数据目录不可写")) {
            return new Diagnosis(
                    "数据目录不可写：目录是只读的，或者当前账号没有写权限",
                    "处理办法：把数据目录换到本地可写的位置，例如\n"
                            + "  -Dtaskflow.data.dir=D:\\TaskFlow\n"
                            + "常见原因：放在只读共享盘 / 写保护 U 盘上，或者被网盘、杀毒的「受控文件夹访问」拦了。");
        }
        if (low.contains("无法创建数据目录")) {
            return new Diagnosis(
                    "数据目录建不出来：盘符不存在、父目录没了，或者当前账号在这个位置没有写权限\n"
                            + "（原始信息：" + raw + "）",
                    "处理办法：把数据目录指到一个本地可写的位置再启动，例如\n"
                            + "  -Dtaskflow.data.dir=D:\\TaskFlow\n"
                            + "或者在数据目录的父目录上右键 → 属性 → 安全，给当前账号读写权限。");
        }
        if (low.contains("readonly") || low.contains("read-only")) {
            return new Diagnosis(
                    "数据目录是只读的，程序没法写进去\n（原始信息：" + raw + "）",
                    "处理办法：把数据目录挪到本地磁盘（比如「文档」下面）再启动；\n"
                            + "如果文件属性被设成了只读，右键 → 属性 → 取消「只读」也可以。");
        }
        if (low.contains("unable to open database")) {
            return new Diagnosis(
                    "打不开数据库文件：目录不存在、没有访问权限，或者文件正被别的程序独占\n（原始信息：" + raw + "）",
                    "处理办法：确认数据目录还在、当前账号有读写权限；关掉可能占用它的程序"
                            + "（数据库工具、同步盘、杀毒软件的实时扫描）后重启。");
        }
        if (low.contains("database is locked")) {
            return new Diagnosis(
                    "数据库被锁住了：还有别的程序开着它\n（原始信息：" + raw + "）",
                    "处理办法：关掉其它打开着 taskflow.db 的程序（数据库工具、同步盘客户端）后重启。");
        }
        if (low.contains("disk i/o") || low.contains("disk full")) {
            return new Diagnosis("读写磁盘出错，或者磁盘已经满了\n（原始信息：" + raw + "）",
                    "处理办法：清出一些磁盘空间，或者把数据目录换到别的磁盘再启动。");
        }
        return new Diagnosis(raw,
                backups > 0
                        ? "处理办法：先把数据目录整体复制一份留底，再进「备份还原」试着还原最近的备份；\n"
                                + "如果反复失败，把上面这段原因发出来排查。"
                        : "处理办法：先把数据目录整体复制一份留底，别急着删任何文件；\n"
                                + "再把这个原因发出来排查。");
    }

    /**
     * 启动期致命错误：数据库打不开。
     *
     * <p>用户看到的不该是「Exception in Application start method」然后什么都没有，
     * 而应该是：哪儿出了问题、数据在哪个目录、有没有备份可用、下一步该怎么做。
     */
    private static void startupFailed(java.nio.file.Path givenRoot, Throwable t, boolean autoRun) {
        System.out.println("[TaskFlow] 启动失败: " + t);
        java.nio.file.Path root = givenRoot != null ? givenRoot : guessRoot();

        // 找找有没有现成备份，有备份的话这场事故基本能救回来
        int backups = 0;
        String latest = "";
        try (java.util.stream.Stream<java.nio.file.Path> s =
                     java.nio.file.Files.list(root.resolve("backups"))) {
            java.util.List<java.nio.file.Path> zips = s
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".zip"))
                    .sorted()
                    .toList();
            backups = zips.size();
            if (!zips.isEmpty()) {
                latest = zips.get(zips.size() - 1).getFileName().toString();
            }
        } catch (Exception ignore) {
            // 备份目录不存在或读不了：就当没有备份，下面的提示会分情况说
        }

        if (autoRun) {
            // 自动化跑的时候弹窗会卡住，直接退出并让调用方看日志
            javafx.application.Platform.exit();
            return;
        }

        // 骨架窗口还开着：先关，别让用户对着一个空白窗读错误信息
        if (bootStage != null && bootStage.isShowing()) {
            bootStage.close();
        }

        Diagnosis d = diagnose(t, backups);

        javafx.scene.control.Alert alert = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.ERROR);
        alert.setTitle("TaskFlow 启动失败");
        alert.setHeaderText("数据库打不开，界面起不来");
        alert.setResizable(true);
        alert.getDialogPane().setPrefWidth(620);
        javafx.scene.control.Label body = new javafx.scene.control.Label(
                "原因：" + d.reason() + "\n\n"
                        + "数据目录：" + root + "\n"
                        + "可用备份：" + (backups == 0 ? "没有找到备份"
                                : backups + " 个，最新 " + latest) + "\n\n"
                        + d.advice());
        body.setWrapText(true);
        body.setPrefWidth(580);
        alert.getDialogPane().setContent(body);

        javafx.scene.control.ButtonType openDir = new javafx.scene.control.ButtonType(
                "打开数据目录", javafx.scene.control.ButtonBar.ButtonData.LEFT);
        alert.getButtonTypes().setAll(openDir, javafx.scene.control.ButtonType.CLOSE);
        javafx.scene.control.ButtonType picked = alert.showAndWait().orElse(null);
        if (picked == openDir) {
            try {
                java.awt.Desktop.getDesktop().open(root.toFile());
            } catch (Exception ignore) {
                // 打不开目录就算了，路径已经写在正文里
            }
        }
        javafx.application.Platform.exit();
    }

    /** 诊断：把外壳各层宽度打一行，定位“窗口宽了内容没铺满”卡在哪一层。 */
    private static void dumpGeo(javafx.stage.Stage stage, javafx.scene.Scene sc) {
        StringBuilder sb = new StringBuilder("[geo] stage=" + (int) stage.getWidth() + "x"
                + (int) stage.getHeight() + " scene=" + (int) sc.getWidth() + "x" + (int) sc.getHeight());
        for (String sel : new String[]{".app-host", ".app-shell", ".title-bar", ".app-menu", ".table-card"}) {
            javafx.scene.Node n = sc.lookup(sel);
            sb.append(" ").append(sel).append("=");
            if (n instanceof javafx.scene.layout.Region r) {
                sb.append((int) r.getWidth()).append("x").append((int) r.getHeight());
            } else {
                sb.append("-");
            }
        }
        if (sc.lookup(".table-view") instanceof javafx.scene.control.TableView<?> tv) {
            double sum = 0;
            for (javafx.scene.control.TableColumn<?, ?> c : tv.getColumns()) {
                sum += c.getWidth();
            }
            sb.append(" table=").append((int) tv.getWidth()).append(" cols=").append((int) sum);
        }
        System.out.println(sb);
        System.out.flush();
    }

    /**
     * 启动分段计时。加 -Dtaskflow.trace=1 时每个阶段打印一次自 JVM 启动以来的毫秒数，
     * 用来分清「慢在库/慢在界面/慢在登录」——不挂调试器也能定位。
     */
    public static void trace(String what) {
        long up = java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
        // 不管开没开 trace，都留着这几段时间：状态栏要拿它显示「启动 4.7s」
        BOOT.put(what, up);
        if (System.getProperty("taskflow.trace") == null) {
            return;
        }
        System.out.println("[trace] " + what + " @" + up + "ms");
    }

    /** 启动各阶段耗时（自 JVM 启动算起，毫秒）。 */
    static final java.util.LinkedHashMap<String, Long> BOOT = new java.util.LinkedHashMap<>();

    /** 状态栏上那一小行：总耗时。 */
    public static String bootCostText() {
        Long shown = BOOT.get("stage.show");
        if (shown == null) {
            return "";
        }
        return String.format("启动 %.1fs", shown / 1000.0);
    }

    /** 悬停明细：一眼看出这次是慢在开库、慢在建窗还是慢在首帧。 */
    public static String bootCostDetail() {
        Long start = BOOT.get("start");
        Long skel = BOOT.get("skeleton shown");
        Long db = BOOT.get("db init");
        Long built = BOOT.get("MainWindow built");
        Long shown = BOOT.get("stage.show");
        if (shown == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("JavaFX 就绪 ").append(secs(start));
        if (skel != null && start != null) {
            sb.append(" · 骨架 ").append(secs(skel));
        }
        if (db != null && skel != null) {
            sb.append(" · 开库 ").append(secs(db - skel));
        }
        if (built != null && db != null) {
            sb.append(" · 建窗 ").append(secs(built - db));
        }
        if (shown != null && built != null) {
            sb.append(" · 首帧 ").append(secs(shown - built));
        }
        return sb.toString();
    }

    private static String secs(Long ms) {
        if (ms == null) {
            return "-";
        }
        return String.format("%.2fs", ms / 1000.0);
    }

    /** 骨架阶段已经显示出来的窗口：启动失败时要先关掉它，否则会留一个空白窗在错误框背后。 */
    private static javafx.stage.Stage bootStage;
    /** 骨架上的「有点慢」提示；8 秒还没进主窗才淡入。 */
    private static javafx.scene.control.Label skeletonSlowHint;
    /** 骨架上的「取消启动」；和慢启动提示一起出现。 */
    private static javafx.scene.control.Label skeletonCancel;

    /**
     * 骨架窗口：主窗要建一两秒，这段时间先给个反馈。
     * 只用内联样式，不依赖 app.css 里任何类名（骨架阶段样式表还没应用完）。
     */
    private static javafx.scene.Parent skeletonRoot() {
        javafx.scene.control.Label title = new javafx.scene.control.Label(TITLE);
        title.setStyle("-fx-font-size: 17px; -fx-font-weight: bold; -fx-text-fill: #1f2937;");
        javafx.scene.control.Label tip = new javafx.scene.control.Label("正在载入任务…");
        tip.setStyle("-fx-font-size: 12px; -fx-text-fill: #6b7280;");
        javafx.scene.control.Label slow =
                new javafx.scene.control.Label("比平时慢一些：数据目录可能在外接盘、云盘或网络盘上，请再等一会");
        slow.setStyle("-fx-font-size: 11px; -fx-text-fill: #9ca3af;");
        slow.setOpacity(0);
        skeletonSlowHint = slow;
        // 慢的时候才给「取消启动」：常规两三秒就进主窗，摆个取消只会让人以为要出问题。
        // 真的卡住了（云盘、网络盘、库被别的进程锁住），总得有个出口，不用去任务管理器。
        javafx.scene.control.Label cancel = new javafx.scene.control.Label("取消启动");
        cancel.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 11px; -fx-underline: true;"
                + " -fx-cursor: hand;");
        cancel.setOpacity(0);
        cancel.setOnMouseClicked(e -> {
            trace("skeleton canceled by link");
            Runtime.getRuntime().halt(0);
        });
        skeletonCancel = cancel;
        javafx.scene.layout.VBox box =
                new javafx.scene.layout.VBox(12, title, skeletonBar(), tip, slow, cancel);
        box.setAlignment(javafx.geometry.Pos.CENTER);
        box.setStyle("-fx-background-color: #f6f7f9;");
        // 给个显式首选尺寸：否则 Scene 会按内容（140x40）定尺寸，
        // 窗口显示出来是一小块，骨架快照也只有那么大
        box.setPrefSize(800, 600);
        // 键盘事件要沿焦点链走，没有焦点的话 ESC 根本到不了 Scene
        box.setFocusTraversable(true);
        return box;
    }

    /** 骨架上的进度条：没有它，用户分不清「在载入」和「已经死了」。 */
    private static javafx.scene.Node skeletonBar() {
        javafx.scene.shape.Rectangle track = new javafx.scene.shape.Rectangle(160, 3);
        track.setArcWidth(3);
        track.setArcHeight(3);
        track.setFill(javafx.scene.paint.Color.web("#d8dee6"));
        javafx.scene.shape.Rectangle fill = new javafx.scene.shape.Rectangle(52, 3);
        fill.setArcWidth(3);
        fill.setArcHeight(3);
        fill.setFill(javafx.scene.paint.Color.web("#3b82f6"));
        javafx.scene.layout.Pane bar = new javafx.scene.layout.Pane(track, fill);
        bar.setPrefSize(160, 3);
        bar.setMaxWidth(160);
        // 不裁剪的话蓝条会滑出轨道两侧
        bar.setClip(new javafx.scene.shape.Rectangle(160, 3));
        javafx.animation.TranslateTransition sweep =
                new javafx.animation.TranslateTransition(javafx.util.Duration.millis(1100), fill);
        sweep.setFromX(-52);
        sweep.setToX(160);
        sweep.setInterpolator(javafx.animation.Interpolator.EASE_BOTH);
        sweep.setCycleCount(javafx.animation.Animation.INDEFINITE);
        sweep.play();
        javafx.scene.layout.VBox wrap = new javafx.scene.layout.VBox(bar);
        wrap.setAlignment(javafx.geometry.Pos.CENTER);
        return wrap;
    }

    /** app.css 的可加载地址。骨架和主窗都要用，抽出来避免两处各拼一次。 */
    private static String cssUrl() {
        return Main.class.getResource("/app.css").toExternalForm();
    }

    /** 默认 800x600 居中（无边框，所以这个尺寸就是内容区）；预览参数可覆盖。 */
    private static void sizeToDefault(Stage stage) {
        Rectangle2D area = Screen.getPrimary().getVisualBounds();
        double width = Math.min(800, area.getWidth() - 40);
        double height = Math.min(600, area.getHeight() - 40);
        // 仅自动化预览用：指定窗口宽高，验证不同宽度下筛选条件的数量变化
        String pw = System.getProperty("taskflow.preview.w");
        if (pw != null && !pw.isBlank()) {
            width = Math.min(Double.parseDouble(pw.trim()), area.getWidth() - 40);
        }
        String ph = System.getProperty("taskflow.preview.h");
        if (ph != null && !ph.isBlank()) {
            height = Math.min(Double.parseDouble(ph.trim()), area.getHeight() - 40);
        }
        stage.setResizable(true);
        stage.setWidth(width);
        stage.setHeight(height);
        stage.setX(area.getMinX() + (area.getWidth() - width) / 2);
        stage.setY(area.getMinY() + (area.getHeight() - height) / 2);
    }

    @Override
    public void start(Stage stage) {
        trace("start");
        // 单实例保护：同一个数据目录只允许开一个窗口。
        // 两个窗口各改一份、互相看不见，是单机台账最容易踩的坑（改了半小时发现改的是另一份）。
        // 自动化截图/冒烟不拦，否则连跑几次会被自己的上一轮挡住。
        boolean autoRun = System.getProperty("taskflow.screenshot") != null
                || Boolean.getBoolean("taskflow.smoke")
                || Boolean.getBoolean("taskflow.uitest")
                || System.getProperties().stringPropertyNames().stream()
                        .anyMatch(k -> k.startsWith("taskflow.preview.")
                                || k.startsWith("taskflow.screenshot."));

        // 自动化（截图/冒烟/预览）不读不写窗口位置，避免污染固定尺寸
        boolean automation = System.getProperty("taskflow.screenshot") != null
                || Boolean.getBoolean("taskflow.smoke")
                || Boolean.getBoolean("taskflow.uitest")
                || Boolean.getBoolean("taskflow.preview.about")
                || Boolean.getBoolean("taskflow.preview.helpMenu")
                || System.getProperty("taskflow.screenshot.about") != null
                || System.getProperty("taskflow.preview.page") != null
                || System.getProperty("taskflow.preview.w") != null
                || System.getProperty("taskflow.preview.skeletonShot") != null;

        AppPaths paths;
        try {
            paths = new AppPaths();
        } catch (Throwable t) {
            // 数据目录本身建不出来（盘符不存在、父目录没权限、只读盘）：连 AppPaths 都拿不到，
            // 只能按系统属性猜一个给用户看。
            startupFailed(null, t, autoRun);
            return;
        }
        trace("AppPaths");

        // 骨架屏：JavaFX 一就绪就把窗口挂出来。主窗要建一两秒（列表/日历/时间线/设置全在这一步），
        // 这段时间原来用户对着桌面，什么反馈都没有，看着像没启动。
        String cssPath = cssUrl();
        // 只验骨架：截一张整屏就退出，用来量「双击到看见窗口」到底多少秒
        String shot = System.getProperty("taskflow.preview.skeletonShot");
        long hold = Long.getLong("taskflow.skeleton.hold", 0L);
        Scene scene = null;
        com.taskflow.ui.WindowState windowState = null;
        if (!Boolean.getBoolean("taskflow.noSkeleton")) {
            stage.initStyle(javafx.stage.StageStyle.UNDECORATED);
            javafx.scene.Parent skelRoot = skeletonRoot();
            final Scene skelScene = new Scene(skelRoot);
            scene = skelScene;
            scene.getStylesheets().add(cssPath);
            stage.setTitle(TITLE);
            applyIcon(stage);
            stage.setResizable(true);
            sizeToDefault(stage);
            if (!automation) {
                // 骨架就把窗口放到上次的位置，免得主窗替换时再跳一下
                windowState = com.taskflow.ui.WindowState.load(paths.root());
                if (windowState != null) {
                    windowState.apply(stage);
                }
            }
            if ((shot != null && !shot.isBlank()) || hold > 0) {
                // 取证时才置顶：平时不抢别人的焦点
                stage.setAlwaysOnTop(true);
            }
            stage.show();
            bootStage = stage;
            trace("skeleton shown");
            // 无边框窗口没有关闭按钮：留个 ESC，别让用户只能去任务管理器。
            // 还没碰过库（没到 db init）时直接退最干净；已经开库了就说一句正在收尾，
            // 免得在写备份/建表的中途被打断留下半截文件。
            skelScene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, ev -> {
                if (ev.getCode() != javafx.scene.input.KeyCode.ESCAPE) {
                    return;
                }
                if (!BOOT.containsKey("db init")) {
                    trace("skeleton canceled by ESC");
                    Runtime.getRuntime().halt(0);
                } else if (skeletonSlowHint != null) {
                    skeletonSlowHint.setText("正在收尾，完成后自动退出…");
                    skeletonSlowHint.setOpacity(1);
                }
            });
            // show() 之前 requestFocus 是空操作，必须等这一帧过去
            javafx.application.Platform.runLater(skelRoot::requestFocus);
            // 自动化：到点自己触发一次「取消」，用来验证中途退出不会留下坏库/半个备份
            long cancelAt = Long.getLong("taskflow.skeleton.cancelAt", 0L);
            if (cancelAt > 0) {
                javafx.animation.PauseTransition auto =
                        new javafx.animation.PauseTransition(javafx.util.Duration.millis(cancelAt));
                auto.setOnFinished(e -> {
                    trace("skeleton canceled by auto");
                    Runtime.getRuntime().halt(0);
                });
                auto.play();
            }
            // 数据目录在外接盘/云盘/网络盘上时，开库+备份可能十几秒。
            // 8 秒还停在骨架上就多说一句，免得用户以为卡死了去强杀进程。
            javafx.animation.PauseTransition slowHint =
                    new javafx.animation.PauseTransition(javafx.util.Duration.seconds(8));
            slowHint.setOnFinished(e -> {
                if (skeletonSlowHint == null || bootStage == null || !bootStage.isShowing()) {
                    return;
                }
                if (skeletonSlowHint.getScene() == null) {
                    return; // 主窗已经换上了
                }
                javafx.animation.FadeTransition fade =
                        new javafx.animation.FadeTransition(
                                javafx.util.Duration.millis(400), skeletonSlowHint);
                fade.setToValue(1);
                fade.play();
                if (skeletonCancel != null) {
                    javafx.animation.FadeTransition fade2 =
                            new javafx.animation.FadeTransition(
                                    javafx.util.Duration.millis(400), skeletonCancel);
                    fade2.setToValue(1);
                    fade2.play();
                }
            });
            slowHint.play();
        }

        // 主窗构建必须放到 start() 返回之后：JavaFX 只有回到事件循环才会把骨架真正画到屏幕上。
        // 直接在 start() 里往下建，用户看到的只是一个白框（内容还没上，看着更像卡死）。
        if (shot != null && !shot.isBlank()) {
            // 骨架自己快照：不依赖窗口有没有被别的窗口盖住（整屏截图在开发机上全是遮挡）
            long shotWait = Long.getLong("taskflow.preview.skeletonShot.wait", 0L);
            if (shotWait > 0) {
                // 等动画走一段再截（验证进度条在动、8 秒后的「有点慢」提示）
                final Scene shotScene = scene;
                javafx.animation.PauseTransition wait =
                        new javafx.animation.PauseTransition(javafx.util.Duration.millis(shotWait));
                wait.setOnFinished(e -> Screenshot.capture(shotScene, shot, true));
                wait.play();
                return;
            }
            Screenshot.capture(scene, shot, true);
            return;
        }
        if (hold > 0) {
            // 只停住骨架不建主窗：留给外部整屏截图用（验证窗口真的出现在桌面上）
            javafx.animation.PauseTransition keep =
                    new javafx.animation.PauseTransition(javafx.util.Duration.millis(hold));
            keep.setOnFinished(e -> {
                System.out.flush();
                Runtime.getRuntime().halt(0);
            });
            keep.play();
            return;
        }
        final Scene bootScene = scene;
        final com.taskflow.ui.WindowState bootState = windowState;
        javafx.animation.PauseTransition paintFirst =
                new javafx.animation.PauseTransition(javafx.util.Duration.millis(60));
        paintFirst.setOnFinished(e ->
                javafx.application.Platform.runLater(
                        () -> buildAndShow(stage, paths, autoRun, automation, bootScene, bootState)));
        paintFirst.play();
    }

    /**
     * 窗口图标。用 resources/app-64.png（exe 里是 app.ico，同一套画法），
     * 托盘图标也是这个蓝底白勾 —— 前台、任务栏、托盘三处长得一样。
     */
    private static void applyIcon(Stage stage) {
        try (java.io.InputStream in = Main.class.getResourceAsStream("/app-64.png")) {
            if (in != null) {
                stage.getIcons().add(new javafx.scene.image.Image(in));
            }
        } catch (Throwable t) {
            System.out.println("[TaskFlow] 窗口图标加载失败（忽略）: " + t);
        }
    }

    /**
     * 监听「唤醒文件」。
     *
     * <p>单实例锁是有必要的（两个窗口各改一份数据，改完互相覆盖），
     * 但它的副作用是：上一个实例缩在托盘里、或者窗口被关掉，用户再双击图标只会得到
     * 一句「已经在运行」，然后找不到那个窗口 —— 只能去任务管理器杀进程。
     * 所以后来的那个进程会往公共实例目录写一个 wake 文件，这边看到就把窗口拉回前台。
     */
    private static void startWakeWatcher(Stage stage) {
        java.nio.file.Path wake = wakeFile();
        // 必须用后台线程，不能用 JavaFX 的 Timeline：
        // 窗口一 hide（缩进托盘），JavaFX 就没有窗口要画了，pulse 停掉，Timeline 跟着不推进，
        // 于是「再双击图标把窗口叫回来」这件事永远等不到 —— 实测就是这么翻车的。
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                boolean hit;
                try {
                    hit = java.nio.file.Files.exists(wake);
                } catch (Exception e) {
                    hit = false;
                }
                if (!hit) {
                    continue;
                }
                try {
                    java.nio.file.Files.deleteIfExists(wake);
                } catch (Exception ignore) {
                    // 删不掉也继续唤
                }
                javafx.application.Platform.runLater(() -> {
                    try {
                        if (!stage.isShowing()) {
                            stage.show();
                        }
                        if (stage.isIconified()) {
                            stage.setIconified(false);
                        }
                        stage.toFront();
                        stage.requestFocus();
                        com.taskflow.ui.Tray.notify("TaskFlow 已经在这里",
                                "刚才那次双击已切回这个窗口，不用再开一个新的。");
                        trace("wake");
                    } catch (Throwable ignore) {
                        // 唤起失败不影响正在干的事
                    }
                });
            }
        }, "taskflow-wake");
        t.setDaemon(true);
        t.start();
    }

    /** 骨架显示之后的启动流程：单实例锁、开库、备份、登录、建主窗、把根节点换成主窗。 */
    private static void buildAndShow(Stage stage, AppPaths paths, boolean autoRun,
                                     boolean automation, Scene sceneIn,
                                     com.taskflow.ui.WindowState wStateIn) {
        Scene scene = sceneIn;
        com.taskflow.ui.WindowState windowState = wStateIn;

        if (!autoRun && !lockInstance(paths.root())) {
            System.out.println("[TaskFlow] 已有实例在运行，数据目录: " + paths.root());
            if (bootStage != null && bootStage.isShowing()) {
                bootStage.close(); // 骨架先撤，只留一个说明框
            }
            // 不是干巴巴地拦一句「只能开一个」：先把那个实例的窗口叫到前台。
            // 它可能缩在托盘里（Windows 还会把托盘图标折叠进 ^ 里），用户根本看不到它，
            // 于是双击图标 → 提示已经在运行 → 找不到窗口 → 只能去任务管理器杀进程。
            java.nio.file.Path wake = wakeFile();
            boolean poked = false;
            try {
                java.nio.file.Files.writeString(wake, String.valueOf(System.currentTimeMillis()));
                poked = true;
            } catch (Exception e) {
                System.out.println("[TaskFlow] 写唤醒文件失败: " + e.getMessage());
            }
            final boolean sent = poked;
            javafx.animation.PauseTransition wait = new javafx.animation.PauseTransition(
                    javafx.util.Duration.seconds(2.0));
            wait.setOnFinished(ev -> {
                boolean picked = sent && !java.nio.file.Files.exists(wake);
                javafx.scene.control.Alert alert =
                        new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.INFORMATION);
                alert.initOwner(null);
                alert.setTitle("TaskFlow 已经在运行");
                if (picked) {
                    alert.setHeaderText("已经切到正在运行的那个窗口了");
                    alert.setContentText("刚才那一下已经把窗口叫到前台，看任务栏或屏幕右下角。\n\n"
                            + "一台电脑只允许开一个 TaskFlow（换数据目录也一样）："
                            + "两个窗口各改一份数据，你在这边改完、那边看不到，很容易互相覆盖。\n\n"
                            + "要换库就用「备份还原」或者设置里的数据目录，别开第二个。");
                } else {
                    alert.setHeaderText("已经开着一个 TaskFlow，但没能把它叫出来");
                    alert.setContentText("说明它可能卡住了、或者窗口关了但进程还留在后台托盘里。\n\n"
                            + "处理办法（任选一个）：\n"
                            + "1. 打开任务管理器，结束所有 TaskFlow.exe，再双击图标；\n"
                            + "2. 屏幕右下角托盘区点开「^」，找到蓝色勾图标，双击它。\n\n"
                            + "一台电脑只允许开一个，换数据目录也不会放开这个限制。");
                }
                alert.show();
                javafx.animation.PauseTransition pt = new javafx.animation.PauseTransition(
                        javafx.util.Duration.seconds(picked ? 4 : 14));
                pt.setOnFinished(e -> {
                    alert.close();
                    javafx.application.Platform.exit();
                });
                pt.play();
            });
            wait.play();
            return;
        }

        // 目录存在但写不进去（只读共享盘、U 盘写保护、权限被收紧）：
        // 这时候 SQLite 只会报一句 "unable to open database file"，看不出真正原因，
        // 先自己探一下，能给用户一句准确的话。
        if (!java.nio.file.Files.isWritable(paths.root())) {
            startupFailed(paths.root(),
                    new com.taskflow.core.DomainException("数据目录不可写（只读或没有写权限）"),
                    autoRun);
            return;
        }

        Db db;
        // 更新后的数据衔接：必须在开库之前跑——库坏了要先换回来，不然下面 init() 直接炸。
        // 平时没有更新标记，这里是一次空转。
        com.taskflow.update.DataRestore.Result restored =
                com.taskflow.update.DataRestore.applyIfPending(paths.root());
        try {
            db = new Db(paths.dbFile());
            db.init();
        } catch (Throwable t) {
            // 库文件损坏、目录只读、库是更高版本建的，都会在这里炸。
            // 直接抛出去的话用户双击图标什么都没发生，连数据目录在哪都不知道。
            startupFailed(paths.root(), t, autoRun);
            return;
        }
        trace("db init");

        TaskService svc = new TaskService(db);
        // 每天第一次启动自动备份一份库（保留最近 10 份）。备份失败绝不能挡住启动。
        try {
            if (svc.autoBackupDaily()) {
                System.out.println("[TaskFlow] 已自动备份数据库到 " + svc.backupDir());
            }
        } catch (Exception e) {
            System.out.println("[TaskFlow] 自动备份失败（忽略）: " + e.getMessage());
        }
        trace("autoBackupDaily");
        if (Boolean.getBoolean("taskflow.seed") && svc.tasks("").isEmpty()) {
            Seed.run(svc);
        }

        // 登录把关：第一次运行先设账号，之后每次启动要么输密码，要么走免密期
        com.taskflow.service.AccountService account = new com.taskflow.service.AccountService(db);
        // 专门截登录页时也要走这里：否则 automation 会把登录门直接跳过，截图永远等不到
        if (!automation || System.getProperty("taskflow.screenshot.login") != null) {
            if (!com.taskflow.ui.LoginGate.show(account)) {
                javafx.application.Platform.exit();
                return;
            }
        } else {
            // 自动化（截图/冒烟）不能卡在登录门上：有账号就静默续上，没有就算了
            try {
                if (account.hasUser()) {
                    account.autoLogin(account.firstUsername());
                }
            } catch (RuntimeException ignored) {
                // 登不上不影响界面冒烟冒烟
            }
        }

        MainWindow root = new MainWindow(svc);
        root.setAccount(account);
        root.selectFirst();
        trace("MainWindow built");

        // 无系统标题栏：菜单、标题、窗口按钮都画在自绘标题栏里（骨架已经设过 style，不能再设一次）
        if (scene == null) {
            stage.initStyle(javafx.stage.StageStyle.UNDECORATED);
        }
        Node shell = com.taskflow.ui.Chrome.build(stage, root.titleMenus(), root.titleSearch(),
                TITLE, root);

        // 换整个 Scene，而不是 scene.setRoot(shell)：setRoot 之后 Scene 的尺寸会退回 0，
        // 再按新根的首选尺寸（1132x129）重排，整个窗口被压成一条，表格全没了。
        Scene mainScene = new Scene((javafx.scene.Parent) shell);
        mainScene.getStylesheets().add(cssUrl());
        scene = mainScene;
        // 深色主题是叠加在 app.css 之后的第二张表，字号靠根节点内联样式缩放
        com.taskflow.ui.Theme.applyScene(scene);

        stage.setTitle(TITLE);
        stage.setScene(scene);
        // 窗口图标：和托盘用同一个蓝底白勾，前后台不再各是一张脸
        applyIcon(stage);
        root.bindShortcuts(scene);
        // 托盘：关窗缩到托盘、图标点回来（设置→行为里可关）
        root.installTray(stage);

        sizeToDefault(stage);
        stage.setMinWidth(520);
        stage.setMinHeight(400);

        // 正常使用时记忆窗口位置/大小；自动化截图与预览参数运行时不读不写，避免污染固定尺寸
        if (!automation && windowState == null) {
            windowState = com.taskflow.ui.WindowState.load(paths.root());
        }
        if (windowState != null) {
            windowState.apply(stage);
        }

        if (scene.getWindow() == null || !stage.isShowing()) {
            stage.show();
        }
        stage.toFront();
        // 后来的那个进程会写 .taskflow.wake 求唤，这边每 1.2 秒看一眼
        startWakeWatcher(stage);
        trace("stage.show");
        // 告诉替换脚本"这版真的起来了"。它等不到这个文件就会把上一版目录换回来，
        // 所以这行必须放在窗口已经显示之后、且不能被异常跳过。
        try {
            com.taskflow.update.BootGuard.markBooted(com.taskflow.update.UpdateChecker.currentVersion());
        } catch (Throwable ignore) {
            // 写不了最多让脚本按"起不来"处理，脚本侧有兜底判断
        }
        // 上次更新可能留下改名失败的旧目录、没删掉的临时安装包，启动时顺手清掉
        try {
            com.taskflow.update.Updater.cleanup(com.taskflow.update.Updater.appDir());
        } catch (Throwable ignore) {
            // 清理失败不影响使用
        }
        // 上一次更新被判定"起不来"、脚本已经把旧版退回来了：这件事必须让用户知道，
        // 而且必须赶在自动检查新版本之前处理 —— 否则会先弹出"发现新版本（就是刚装失败那版）"，
        // 用户点了又失败，陷入循环。这里同时把它拉进跳过名单。
        if (!automation) {
            try {
                String back = com.taskflow.update.BootGuard.takeRollbackNotice();
                if (back != null) {
                    String failed = com.taskflow.update.UpdateState.attemptedVersion();
                    if (!failed.isBlank()) {
                        com.taskflow.update.UpdateState.markSkip(failed);
                    }
                    com.taskflow.update.UpdateUI.logEvent("rollback detected: back to " + back
                            + ", failed version=" + failed + " (已加入跳过名单)");
                    com.taskflow.ui.Dialogs.info("上一版没能启动，已经自动退回"
                            + (back.isBlank() ? "原来的版本" : " V" + back) + "。\n\n"
                            + "数据没有动，更新前的数据库备份还在数据目录的 backup 文件夹里。\n"
                            + (failed.isBlank() ? "" : "V" + failed + " 已标记为「装不上」，"
                                    + "以后自动检查不会再推它；等作者发了修好的版本会正常提示。\n")
                            + "日志在：" + com.taskflow.update.UpdateState.stateDir().resolve("update.log"));
                }
            } catch (Throwable ignore) {
                // 提示失败不影响使用
            }
        }
        // 每天查一次新版本：后台线程，有新版才弹，检查失败一律不打扰；自动化截图时不查
        if (!automation && !Boolean.getBoolean("taskflow.preview.checkUpdate")) {
            try {
                com.taskflow.update.UpdateUI.startBackground(stage, paths.root());
            } catch (Throwable ignore) {
                // 更新模块自身出问题不能挡住主流程
            }
        }
        trace("size: stage=" + (int) stage.getWidth() + "x" + (int) stage.getHeight()
                + " scene=" + (int) scene.getWidth() + "x" + (int) scene.getHeight());
        // 页脚亮出「启动 x.xs」，鼠标停上去看这次慢在哪一段
        root.showBootCost();
        // 更新后的第一次启动：数据到底是"原样接上"还是"从备份恢复来的"，必须当面说一句。
        // 不说的话，用户每次升级都在担心"我的数据还在吗"，只能自己去翻库。
        if (!automation && restored != null) {
            if (restored.restored()) {
                com.taskflow.ui.Tray.notify("已升级到 " + TITLE.substring(TITLE.indexOf('V')),
                        "更新前的数据已自动恢复（原因：" + restored.detail() + "）。\n"
                                + "原库没有删除，留作备份，可在数据目录里找到。");
            } else if (restored.outcome() == com.taskflow.update.DataRestore.Outcome.INTACT) {
                com.taskflow.ui.Tray.notify("已升级到 " + TITLE.substring(TITLE.indexOf('V')),
                        "数据完好，已原样接上，不需要恢复。");
            } else if (restored.failed()) {
                com.taskflow.ui.Tray.notify("升级后数据没有接上",
                        restored.detail() + "\n备份位置：" + restored.backup()
                                + "\n可以进「备份还原」手动还原。");
            }
        }
        if (windowState != null) {
            windowState.bindSave(stage);
        }

        // 界面自动测试：真窗口里点导航/按钮/页签，自己断言结果（-Dtaskflow.uitest=true）
        if (Boolean.getBoolean("taskflow.uitest")) {
            com.taskflow.UiTest.run(stage, scene, root);
        }

        // 托盘菜单自测：-Dtaskflow.tray.demo=hidden 先把窗口收起来再弹菜单，
        // 复现「关掉窗口、从托盘右键」的真实场景，好让截图能证明中文渲染正常。
        String trayDemo = System.getProperty("taskflow.tray.demo");
        if (trayDemo != null && !trayDemo.isBlank()) {
            final boolean hideFirst = trayDemo.contains("hidden");
            javafx.animation.PauseTransition demo =
                    new javafx.animation.PauseTransition(javafx.util.Duration.seconds(2.0));
            demo.setOnFinished(ev -> {
                if (hideFirst) {
                    stage.hide();
                }
                com.taskflow.ui.Tray.debugShowMenu();
            });
            demo.play();
        }

        // 诊断用：-Dtaskflow.debug.geo=1 在启动后打印外壳各层的实际宽度。
        // 「窗口变宽了但内容没跟着铺满、右边一片空白」这类问题靠肉眼猜不出来，只能量。
        if (Boolean.getBoolean("taskflow.debug.geo")) {
            final javafx.scene.Scene geoScene = scene;
            javafx.animation.Timeline geo = new javafx.animation.Timeline();
            for (long ms = 1500L; ms <= 24000L; ms += 1500L) {
                geo.getKeyFrames().add(new javafx.animation.KeyFrame(
                        javafx.util.Duration.millis(ms), e -> dumpGeo(stage, geoScene)));
            }
            geo.play();
        }

        // 仅自动化预览用：按文字点一下顶栏导航（验证「设置」这类项点下去真的切页、不弹下拉）
        String clickNav = System.getProperty("taskflow.preview.clickNav");
        if (clickNav != null && !clickNav.isBlank()) {
            javafx.animation.PauseTransition pt = new javafx.animation.PauseTransition(
                    javafx.util.Duration.millis(1400));
            pt.setOnFinished(e -> root.previewClickNav(clickNav.trim()));
            pt.play();
        }

        // 仅自动化预览用：直接弹「发现新版本」框，验证更新日志/发布时间等字段的呈现
        if (Boolean.getBoolean("taskflow.preview.offer")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.update.UpdateUI.previewOffer(stage, paths.root()));
        }

        // 仅自动化预览用：直接弹「检查更新」的结果，验证帮助菜单里那一项的通路（同一个入口）
        if (Boolean.getBoolean("taskflow.preview.checkUpdate")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.update.UpdateUI.checkManually(stage, paths.root()));
        }

        // 仅自动化预览用：把「帮助」下拉弹出来，供整屏截图
        if (Boolean.getBoolean("taskflow.preview.helpMenu")) {
            stage.setWidth(1360);
            stage.setHeight(860);
            stage.setX(0);
            stage.setY(0);
            javafx.animation.PauseTransition pt = new javafx.animation.PauseTransition(
                    javafx.util.Duration.millis(1400));
            pt.setOnFinished(e -> root.previewHelpMenu());
            pt.play();
        }

        // 仅自动化预览用：把「统计」下拉弹出来，供整屏截图
        if (Boolean.getBoolean("taskflow.preview.statsMenu")) {
            stage.setWidth(1360);
            stage.setHeight(860);
            stage.setX(0);
            stage.setY(0);
            javafx.animation.PauseTransition pt = new javafx.animation.PauseTransition(
                    javafx.util.Duration.millis(1400));
            pt.setOnFinished(e -> {
                root.previewStatsMenu();
                // 下拉是独立 popup 窗口，scene 快照拍不到，只能抓整屏
                Screenshot.captureScreen(System.getProperty("taskflow.screenshot.statsmenu"), 1500);
            });
            pt.play();
        }

        // 仅自动化预览用：把「备份还原」下拉弹出来，供整屏截图
        if (Boolean.getBoolean("taskflow.preview.backupMenu")) {
            stage.setWidth(1360);
            stage.setHeight(860);
            stage.setX(0);
            stage.setY(0);
            javafx.animation.PauseTransition pt = new javafx.animation.PauseTransition(
                    javafx.util.Duration.millis(1400));
            pt.setOnFinished(e -> root.previewBackupMenu());
            pt.play();
        }

        // 仅自动化预览用：置顶并停在左上角，方便外部整窗截图
        if (Boolean.getBoolean("taskflow.preview.keep")) {
            stage.setAlwaysOnTop(true);
            stage.setX(40);
            stage.setY(40);
        }

        // 仅自动化预览用：直接最大化（验证宽屏下的列宽/筛选行铺满）
        if (Boolean.getBoolean("taskflow.preview.max")) {
            com.taskflow.ui.Chrome.maximize(stage);
        }

        // 弹窗统一挂到主窗口上并置顶，避免被详情窗/主窗盖住
        com.taskflow.ui.Dialogs.initOwner(stage);

        System.out.println("[TaskFlow] 数据目录: " + paths.root());

        // 仅自动化预览用：启动后直接打开某个页面（folders = 任务组列表）
        if ("folders".equals(System.getProperty("taskflow.preview.page"))) {
            root.showFolderPage();
        }
        if ("settings".equals(System.getProperty("taskflow.preview.page"))) {
            root.showSettingsPage();
            String kind = System.getProperty("taskflow.preview.settings");
            if (kind != null && !kind.isBlank()) {
                root.selectSettingsKind(Integer.parseInt(kind.trim()));
            }
        }
        if (Boolean.getBoolean("taskflow.preview.quick")) {
            javafx.application.Platform.runLater(root::previewQuickAdd);
        }
        // 仅自动化预览用：走一遍「备份还原 ▸ 备份」的确认框（配 -Dtaskflow.screenshot.confirm）
        if (Boolean.getBoolean("taskflow.preview.backupNow")) {
            javafx.application.Platform.runLater(root::previewBackupNow);
        }
        if ("calendar".equals(System.getProperty("taskflow.preview.page"))) {
            root.showCalendarPage();
        }
        if ("timeline".equals(System.getProperty("taskflow.preview.page"))) {
            root.showTimelinePage();
        }

        // 仅自动化预览用：启动后选中某个任务组，便于截图验证
        String previewFolder = System.getProperty("taskflow.preview.folder");
        if (previewFolder != null && !previewFolder.isBlank()) {
            root.selectFolder(Long.parseLong(previewFolder.trim()));
        }

        // 仅自动化预览用：启动后在任务列表顶栏填搜索词查一次（验证搜索能搜到已完成任务）
        String previewListSearch = System.getProperty("taskflow.preview.listsearch");
        if (previewListSearch != null && !previewListSearch.isBlank()) {
            javafx.application.Platform.runLater(() -> root.previewSearch(previewListSearch));
        }

        // 仅自动化预览用：启动后点一次「我的」/「我发布的」快捷视图（验证不弹窗、直接查到自己）
        String previewScope = System.getProperty("taskflow.preview.myscope");
        if (previewScope != null && !previewScope.isBlank()) {
            boolean byPub = "publisher".equalsIgnoreCase(previewScope.trim());
            javafx.application.Platform.runLater(() -> root.previewMyScope(!byPub));
        }

        // 仅自动化预览用：启动后直接打开某条任务的详情弹窗
        String preview = System.getProperty("taskflow.preview.detail");
        if (preview != null && !preview.isBlank()) {
            long id = Long.parseLong(preview.trim());
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.TaskDetailDialog.open(stage, svc, id, () -> {}, false));
        }

        // 仅自动化预览用：直接跳到任务列表的第 N 页
        String previewPage = System.getProperty("taskflow.preview.pageindex");
        if (previewPage != null && !previewPage.isBlank()) {
            root.setTaskPageIndex(Integer.parseInt(previewPage.trim()));
        }

        // 仅自动化预览用：改每页条数、滚到指定行（验证“滚到底不出半行”）
        String previewSize = System.getProperty("taskflow.preview.pagesize");
        if (previewSize != null && !previewSize.isBlank()) {
            root.setTaskPageSize(Integer.parseInt(previewSize.trim()));
        }
        String previewScroll = System.getProperty("taskflow.preview.scroll");
        if (previewScroll != null && !previewScroll.isBlank()) {
            javafx.application.Platform.runLater(
                    () -> root.scrollTasksTo(Integer.parseInt(previewScroll.trim())));
        }

        // 仅自动化预览用：直接打开统计弹窗
        if (Boolean.getBoolean("taskflow.preview.stats")) {
            javafx.application.Platform.runLater(root::previewStats);
        }

        // 仅自动化预览用：直接打开某个任务组详情
        String previewFolderView = System.getProperty("taskflow.preview.folderView");
        if (previewFolderView != null && !previewFolderView.isBlank()) {
            long folderId = Long.parseLong(previewFolderView.trim());
            javafx.application.Platform.runLater(() -> root.previewFolderView(folderId));
        }

        // 仅自动化预览用：直接打新建任务组弹窗
        if (Boolean.getBoolean("taskflow.preview.newFolder")) {
            javafx.application.Platform.runLater(() -> com.taskflow.ui.Dialogs.newFolder(svc, true));
        }

        // 仅自动化预览用：直接切到回收站页（配合 -Dtaskflow.screenshot）
        if (Boolean.getBoolean("taskflow.preview.recycle")) {
            javafx.application.Platform.runLater(root::previewRecycle);
        }

        // 仅自动化预览用：直接打开全局搜索窗（可配合 -Dtaskflow.screenshot.search）
        String previewSearch = System.getProperty("taskflow.preview.search");
        if (previewSearch != null) {
            javafx.application.Platform.runLater(() -> root.openGlobalSearch(previewSearch));
        }

        // 仅自动化预览用：直接打开今日待办（可配合 -Dtaskflow.screenshot.today）
        if (Boolean.getBoolean("taskflow.preview.today")) {
            javafx.application.Platform.runLater(root::previewToday);
        }

        // 仅自动化预览用：按类别过滤
        String previewCat = System.getProperty("taskflow.preview.category");
        if (previewCat != null && !previewCat.isBlank()) {
            root.selectCategory(previewCat.trim());
        }

        // 仅自动化预览用：从任务组列表点数量跳到任务列表
        String previewJump = System.getProperty("taskflow.preview.jump");
        if (previewJump != null && !previewJump.isBlank()) {
            root.jumpToFolderTasks(Long.parseLong(previewJump.trim()),
                    Boolean.parseBoolean(System.getProperty("taskflow.preview.jump.done", "true")));
        }

        // 仅自动化预览用：直接导出 xlsx（不弹文件选择框）
        String exportWhat = System.getProperty("taskflow.preview.export");
        if (exportWhat != null && !exportWhat.isBlank()) {
            String path = System.getProperty("taskflow.preview.export.path");
            boolean ok = "folders".equals(exportWhat.trim())
                    ? root.exportFoldersTo(path)
                    : root.exportTasksTo(path);
            System.out.println("[Export] " + ok + " -> " + path);
        }

        // 仅自动化预览用：直接打开「批量新增任务」/「新建任务」弹窗
        if (Boolean.getBoolean("taskflow.preview.taskBatch")) {
            javafx.application.Platform.runLater(root::previewTaskBatch);
        }
        if (Boolean.getBoolean("taskflow.preview.newTask")) {
            javafx.application.Platform.runLater(root::previewNewTask);
        }

        // 仅自动化预览用：直接打开「编辑任务」弹窗（配合 -Dtaskflow.screenshot.edit）
        String previewEdit = System.getProperty("taskflow.preview.editTask");
        if (previewEdit != null && !previewEdit.isBlank()) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.Dialogs.editTask(svc, svc.task(Long.parseLong(previewEdit.trim()))));
        }

        // 仅自动化预览用：直接打开「从 Excel 导入」弹窗
        String previewImport = System.getProperty("taskflow.preview.import");
        if (previewImport != null && !previewImport.isBlank()) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.Dialogs.importTasks(svc, new java.io.File(previewImport)));
        }

        // 仅自动化预览用：直接打开任务组批量弹窗（stage / project）
        String previewFBatch = System.getProperty("taskflow.preview.folderBatch");
        if (previewFBatch != null && !previewFBatch.isBlank()) {
            javafx.application.Platform.runLater(() -> root.previewFolderBatch(previewFBatch.trim()));
        }

        // 启动后的两件事：快到期提醒 + 还原上次的桌面组件。
        // 自动化预览时跳过，免得弹窗抢在截图前面。
        if (!automation) {
            javafx.application.Platform.runLater(root::startupHints);
        }

        // 仅自动化预览用：直接打开桌面小组件（可配合 -Dtaskflow.screenshot.widget）
        if (Boolean.getBoolean("taskflow.preview.widget")) {
            javafx.application.Platform.runLater(root::showWidget);
        }

        // 仅自动化预览用：直接弹到期提醒（可配合 -Dtaskflow.screenshot.remind）
        if (Boolean.getBoolean("taskflow.preview.remind")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.Reminder.showNow(svc, root.userPrefs(), null));
        }

        // 仅自动化预览用：直接打开本周周报 / 数据体检
        if (Boolean.getBoolean("taskflow.preview.weekly")) {
            javafx.application.Platform.runLater(() -> com.taskflow.ui.Dialogs.weeklyReport(svc));
        }
        String previewReport = System.getProperty("taskflow.preview.report");
        if (previewReport != null && !previewReport.isBlank()) {
            com.taskflow.ui.Dialogs.ReportKind kind;
            try {
                kind = com.taskflow.ui.Dialogs.ReportKind.valueOf(previewReport.trim().toUpperCase());
            } catch (IllegalArgumentException ex) {
                kind = com.taskflow.ui.Dialogs.ReportKind.WEEKLY;
            }
            final com.taskflow.ui.Dialogs.ReportKind k = kind;
            javafx.application.Platform.runLater(() -> com.taskflow.ui.Dialogs.report(svc, k));
        }
        if (Boolean.getBoolean("taskflow.preview.health")) {
            javafx.application.Platform.runLater(() -> com.taskflow.ui.Dialogs.healthCheck(svc, null));
        }
        if (Boolean.getBoolean("taskflow.preview.stale")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.Dialogs.staleTasks(svc, 30, null, null));
        }

        // 仅自动化预览用：直接弹「通知历史」（配合 -Dtaskflow.screenshot.notify）
        if (Boolean.getBoolean("taskflow.preview.notify")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.Dialogs.notifyHistory(svc, t -> { }));
        }

        // 仅自动化预览用：直接弹「附件中心」（配合 -Dtaskflow.screenshot.attachments）
        if (Boolean.getBoolean("taskflow.preview.attachments")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.Dialogs.attachmentCenter(svc, t -> { }));
        }

        // 仅自动化预览用：直接弹「★ 星标任务」（配合 -Dtaskflow.screenshot.starred）
        if (Boolean.getBoolean("taskflow.preview.starred")) {
            javafx.application.Platform.runLater(() -> com.taskflow.ui.Dialogs.starredTasks(svc,
                    new java.util.LinkedHashSet<>(java.util.List.of(63L, 62L, 61L)),
                    t -> { }, () -> { }, id -> { }));
        }

        // 仅自动化预览用：直接弹「单条任务提醒」（配合 -Dtaskflow.screenshot.taskRemind）
        if (Boolean.getBoolean("taskflow.preview.taskRemind")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.Reminder.checkTaskReminders(svc, null));
        }

        // 仅自动化预览用：任务批量设置计划开始日（配合 -Dtaskflow.screenshot.batchStart）
        if (Boolean.getBoolean("taskflow.preview.batchStart")) {
            javafx.application.Platform.runLater(root::previewBatchPlanStart);
        }

        // 仅自动化预览用：任务右键菜单 / 批量改优先级弹窗
        if (Boolean.getBoolean("taskflow.preview.taskMenu")) {
            javafx.application.Platform.runLater(root::previewTaskMenu);
        }
        if (Boolean.getBoolean("taskflow.preview.batchPriority")) {
            javafx.application.Platform.runLater(root::previewBatchPriority);
        }

        // 自动化预览统一兜底超时：预览弹窗都是 showAndWait，截图属性一旦写错（名字不符）
        // 就永远等不到截图、进程也不退出，只能人肉 kill，还会把上一轮的窗口锁带进下一轮。
        if (autoRun) {
            javafx.animation.PauseTransition watchdog =
                    new javafx.animation.PauseTransition(javafx.util.Duration.seconds(60));
            watchdog.setOnFinished(e -> {
                System.out.println("[TaskFlow] 预览/截图 60 秒没有结束，自动退出（检查 screenshot 属性名是否对得上）");
                System.out.flush();
                Runtime.getRuntime().halt(3);
            });
            watchdog.play();
        }

        // 仅自动化预览用：直接打开「帮助」下的某一页
        if (Boolean.getBoolean("taskflow.preview.about")) {
            String help = System.getProperty("taskflow.preview.help", "manual");
            javafx.application.Platform.runLater(() -> {
                switch (help) {
                    case "about" -> com.taskflow.ui.AboutWindow.openAbout(stage, paths.root());
                    default -> com.taskflow.ui.AboutWindow.openManual(stage, paths.root());
                }
            });
        }

        // 仅自动化预览用：直接把「关于我们」窗口挂出来截图（不依赖 preview.about 那条链）
        if (System.getProperty("taskflow.screenshot.about") != null
                && !Boolean.getBoolean("taskflow.preview.about")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.AboutWindow.openAbout(stage, paths.root()));
        }

        // 仅自动化预览用：直接弹「问题反馈」窗（配合 -Dtaskflow.screenshot.feedback）
        if (Boolean.getBoolean("taskflow.preview.feedback")) {
            javafx.application.Platform.runLater(
                    () -> com.taskflow.ui.AboutWindow.openFeedback(paths.root()));
        }

        // 启动冒烟：逐页构建一遍，专抓“自检全过、一启动就崩”的界面层错误
        if (Boolean.getBoolean("taskflow.smoke")) {
            javafx.application.Platform.runLater(() -> {
                int code = 0;
                try {
                    for (String page : root.smokePages()) {
                        System.out.println("[Smoke] " + page + " 构建成功");
                    }
                    for (String dlg : root.smokeDialogs()) {
                        System.out.println("[Smoke] " + dlg);
                    }
                    System.out.println("SMOKE PASSED");
                } catch (Throwable ex) {
                    code = 1;
                    System.out.println("SMOKE FAILED: " + ex);
                    ex.printStackTrace();
                }
                int finalCode = code;
                Thread t = new Thread(() -> {
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    Runtime.getRuntime().halt(finalCode);
                }, "taskflow-smoke-exit");
                t.setDaemon(true);
                t.start();
                javafx.application.Platform.exit();
            });
        }

        Screenshot.maybeCapture(scene);
    }

    public static void main(String[] args) {
        // 生产版里把测试钩子关死：-Dtaskflow.preview.*（弹假更新框、直接开某一页）和
        // -Dtaskflow.version（伪造版本号，会让更新比对全错）只在加了 -Dtaskflow.dev=true
        // 时才认。否则用户误抄一条参数，就会看到根本不存在的"新版本"。
        if (!Boolean.getBoolean("taskflow.dev")) {
            for (String k : new String[]{
                    "taskflow.version",
                    "taskflow.preview.about",
                    "taskflow.preview.help",
                    "taskflow.preview.helpMenu",
                    "taskflow.preview.offer",
                    "taskflow.preview.checkUpdate"}) {
                System.clearProperty(k);
            }
        }
        // 必须在 JavaFX 起来之前把 AWT 的字体管理器初始化掉。
        // 反过来的话（JavaFX 先起、AWT 后起），托盘右键菜单里的中文会全部渲染成空心方框 ——
        // JavaFX 的字体工厂接管了字体回落链，AWT 拿不到中文字形。
        // 这一行看起来和界面没关系，但它是托盘中文正常的前提。
        primeAwtFonts();
        launch(args);
    }

    /** 让 AWT 先把系统字体枚举一遍，抢在 JavaFX 前面建立自己的字体回落链。 */
    private static void primeAwtFonts() {
        try {
            java.awt.Toolkit.getDefaultToolkit();
            java.awt.GraphicsEnvironment ge =
                    java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment();
            ge.preferLocaleFonts();
            java.awt.Font f = new java.awt.Font("Microsoft YaHei", java.awt.Font.PLAIN, 12);
            // 触发一次真实取字形，字体管理器这时候才会把中文字形表建立起来
            f.canDisplay('任');
            ge.getAllFonts();
            System.out.println("[TaskFlow] AWT 字体已预热（托盘中文依赖这一步）");
        } catch (Throwable t) {
            // 预热失败最多是托盘菜单难看，不能挡住启动
            System.out.println("[TaskFlow] AWT 字体预热失败（忽略）: " + t);
        }
    }
}




