package com.taskflow;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 界面自动测试：在真窗口里按步骤点导航、点工具栏、切页签、开关弹窗，
 * 每步都断言「该显示的是什么、宽度有没有铺满」，不靠人看截图。
 *
 * <p>跑法：{@code java -Dtaskflow.uitest=true -Dtaskflow.data.dir=<独立数据目录> -cp ... com.taskflow.Launcher}
 * <p>最后打印 {@code UITEST PASSED / UITEST FAILED} 并以退出码 0/1 结束，可直接接进批处理。
 *
 * <p>为什么不用 UIAutomation / Robot 这类外部驱动：它们要抢前台焦点，
 * 你正在用电脑的时候测试一跑，焦点被抢走还会点错窗口。
 * 这里在同进程里调节点自己的事件处理，弹窗（showAndWait）靠嵌套事件循环里的延时回调关闭，稳且不打扰人。
 */
public final class UiTest {

    /** 每步之间留一帧多一点，让布局、滚动、渲染都落定。 */
    private static final long GAP_MS = 380;

    private final Stage stage;
    private final Scene scene;
    private final com.taskflow.ui.MainWindow root;
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final List<String> fails = new ArrayList<>();
    private String currentStep = "";
    private int checks = 0;
    private int pass = 0;
    /** 弹窗步骤进行中：队列暂停推进，等窗口关干净。 */
    private boolean busy;

    private UiTest(Stage stage, Scene scene, com.taskflow.ui.MainWindow root) {
        this.stage = stage;
        this.scene = scene;
        this.root = root;
    }

    /** 在 stage.show() 之后调用（FX 线程）。 */
    public static void run(Stage stage, Scene scene, com.taskflow.ui.MainWindow root) {
        UiTest t = new UiTest(stage, scene, root);
        t.plan();
        t.tick();
    }

    // ---------------- 用例 ----------------

    private void plan() {
        step("外壳与表格几何（初始）", () -> {
            geometry("初始");
            layout("初始");
            check("任务表有数据", table().map(tv -> !tv.getItems().isEmpty()).orElse(false));
        });

        step("导航·任务组", () -> {
            clickNav("任务组");
            check("高亮落到「任务组」", "任务组".equals(navActive()));
            layout("任务组页");
            geometry("任务组页");
        });

        step("导航·任务", () -> {
            clickNav("任务");
            check("高亮落到「任务」", "任务".equals(navActive()));
            check("任务表可见", table().map(Node::isVisible).orElse(false));
            layout("任务页");
        });

        step("导航·日历", () -> {
            clickNav("日历");
            check("高亮落到「日历」", "日历".equals(navActive()));
            layout("日历页");
        });

        step("导航·时间线", () -> {
            clickNav("时间线");
            check("高亮落到「时间线」", "时间线".equals(navActive()));
            layout("时间线页");
        });

        step("导航·设置", () -> {
            clickNav("设置");
            check("高亮落到「设置」", "设置".equals(navActive()));
            check("设置页有 14 个子页签", pillTabs().size() == 14);
            check("点设置不弹下拉菜单", dialogs() == 0);
            layout("设置页");
        });

        step("设置·逐个页签（14 个）", () -> {
            List<Button> tabs = pillTabs();
            for (int i = 0; i < tabs.size(); i++) {
                Button b = tabs.get(i);
                String name = b.getText();
                b.fire();
                check("页签「" + name + "」切过去高亮跟着走",
                        b.getStyleClass().contains("pill-tab-active"));
                check("页签「" + name + "」切完页面还在", scene.getRoot() != null);
                if (i == 0 || i == tabs.size() - 1) {
                    layout("设置·" + name);
                }
            }
        });

        step("回任务页", () -> {
            clickNav("任务");
            check("高亮回到「任务」", "任务".equals(navActive()));
            geometry("回任务页");
        });

        step("工具栏·今日（弹窗 + 弹窗打开时主窗仍铺满）", () -> {
            clickDialog("今日", "今日待办");
        });

        step("工具栏·回收站", () -> {
            clickDialog("回收站", "回收站");
        });

        step("视图·切看板", () -> {
            // 上次退出时可能就停在看板，先归位到列表，避免“找不到「看板」按钮”
            if (hasButton("列表")) {
                clickButton("列表");
            }
            check("列表模式下按钮显示「看板」", hasButton("看板"));
            clickButton("看板");
            check("切到看板后按钮显示「列表」", hasButton("列表"));
            check("看板模式下表格卡片隐藏", !visible(".table-card"));
        });

        step("视图·切回列表", () -> {
            clickButton("列表");
            check("切回列表后按钮显示「看板」", hasButton("看板"));
            check("列表模式下表格卡片可见", visible(".table-card"));
            geometry("切回列表");
        });

        step("全局搜索（弹窗）", () -> {
            openDialog("搜索", () -> root.openGlobalSearch("组B"));
        });

        step("几何·窗口拉宽到 1700", () -> stage.setWidth(1700));
        step("几何·拉宽后", () -> {
            geometry("宽 1700");
            layout("宽 1700");
        });

        step("几何·窗口缩到 1200", () -> stage.setWidth(1200));
        step("几何·缩窄后", () -> {
            geometry("宽 1200");
            layout("宽 1200");
        });

        step("几何·最大化", () -> {
            com.taskflow.ui.Chrome.maximize(stage);
            resetBaseline();   // 最大化本来就要挪窗口，这一步不算“被挤走”
        });
        step("几何·最大化后", () -> {
            geometry("最大化");
            layout("最大化");
        });

        step("最大化下·今日弹窗（专抓整体左移）", () -> clickDialog("今日", "今日待办"));
        step("最大化下·回收站弹窗", () -> clickDialog("回收站", "回收站"));

        step("几何·还原", () -> {
            stage.setWidth(1400);
            stage.setHeight(840);
            stage.setX(0);
            stage.setY(0);
            resetBaseline();
        });
        step("几何·还原后", () -> {
            geometry("还原");
            layout("还原");
        });
        // 像素体检放在最后一步：scene.snapshot 会让 JavaFX 按首选尺寸再排一次场景，
        // 那是「截图」这个动作自身的副作用，放在中间会把后面的所有尺寸断言全污染。
        // 所以只留到断言做完之后截一张图，截完就收工。
        step("等待窗口尺寸落定", () -> { });
        step("像素体检（整体左移 / 右侧白边）", () -> {
            System.out.println("[UI] 落定 scene=" + (int) scene.getWidth() + "x" + (int) scene.getHeight()
                    + " stage=" + (int) stage.getWidth() + "x" + (int) stage.getHeight());
            System.out.flush();
            pixelEdge("任务页", false);
            // 探针自检：把表格硬性缩窄 260px，右边必然露出一条底色带。
            // 这一步必须报 FAIL，否则说明像素探针是摆设 —— 它自己都测不出来，凭什么信它没漏。
            java.util.Optional<TableView> t = table();
            if (t.isPresent()) {
                TableView<?> tv = t.get();
                double keep = tv.getMaxWidth();
                tv.setMaxWidth(Math.max(200, tv.getWidth() - 260));
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                pixelEdge("注入故障", true);
                tv.setMaxWidth(keep == 0 ? Double.MAX_VALUE : keep);
                scene.getRoot().applyCss();
                scene.getRoot().layout();
            } else {
                check("像素探针自检：找得到表格", false);
            }
            finish();
        });
    }

    // ---------------- 断言工具 ----------------

    private void step(String name, Runnable body) {
        queue.add(() -> {
            currentStep = name;
            try {
                body.run();
            } catch (Throwable t) {
                fails.add(name + " · 抛异常 " + t);
                t.printStackTrace();
            }
            System.out.println("[UI] " + name);
            System.out.flush();
        });
    }

    /** 显式移动/缩放窗口之后重置基线，避免把「预期内的移动」误判成「被挤走」。 */
    private void resetBaseline() {
        lastPageW = Double.NaN;
        lastStageX = Double.NaN;
        lastStageW = Double.NaN;
    }

    /**
     * 像素级兜底：表格卡片必须一直顶到窗口右边。
     *
     * <p>做法：截一张场景图，在表格竖直中间那条线上从最右边往左扫，
     * 找到第一个「和右边缘底色不一样」的像素，那就是内容的右边界。
     * 右边界离窗口右边超过 40px，就是一条肉眼可见的白边 —— 几何断言算得再对也逃不过这一条。
     */
    private void pixelEdge(String tag, boolean expectGap) {
        Node cardNode = scene.lookup(".table-card");
        if (!(cardNode instanceof Region card) || !card.isVisible() || card.getWidth() < 120) {
            return;
        }
        // 空表没有「内容边界」这个概念：整行都是一片白，扫出来的右边界永远是左边那一像素，
        // 量出来就是满屏白边的假象。空表由几何断言兜着，像素这一关直接跳过。
        java.util.Optional<TableView> tvOpt = table();
        if (tvOpt.isEmpty() || tvOpt.get().getItems() == null || tvOpt.get().getItems().isEmpty()) {
            System.out.println("[UI] 像素[" + tag + "] 表格没有数据行，跳过");
            System.out.flush();
            return;
        }
        try {
            javafx.geometry.Bounds cb = card.localToScene(card.getBoundsInLocal());
            // 注意：Scene 只有 snapshot(WritableImage) / snapshot(Callback, WritableImage)，
            // 传 null 让它按场景尺寸建画布。
            javafx.scene.image.WritableImage img =
                    scene.snapshot((javafx.scene.image.WritableImage) null);
            System.out.println("[UI] 截图 scene=" + (int) scene.getWidth() + "x" + (int) scene.getHeight()
                    + " stage=" + (int) stage.getWidth() + "x" + (int) stage.getHeight()
                    + " img=" + (int) img.getWidth() + "x" + (int) img.getHeight()
                    + " rootW=" + (int) scene.getRoot().getLayoutBounds().getWidth()
                    + " rootPref=" + (int) scene.getRoot().prefWidth(-1)
                    + " page=" + pageSize());
            int w = (int) img.getWidth();
            int h = (int) img.getHeight();
            javafx.scene.image.PixelReader pr = img.getPixelReader();
            // 单行采样会撞上表头分隔线、空行整行同色这类情况（一条采样线整行都是一个颜色，
            // 根本分不出边界），所以取表格竖直方向的三条线，取最贴边的那条结论。
            int[] ys = {
                    (int) (cb.getMinY() + (cb.getMaxY() - cb.getMinY()) * 0.3),
                    (int) ((cb.getMinY() + cb.getMaxY()) / 2),
                    (int) (cb.getMinY() + (cb.getMaxY() - cb.getMinY()) * 0.75)};
            int gap = Integer.MAX_VALUE;
            int usedY = -1;
            String note = "";
            for (int cy : ys) {
                int y = Math.max(2, Math.min(h - 3, cy));
                javafx.scene.paint.Color base = pr.getColor(w - 1, y);
                int right = w - 1;
                boolean found = false;
                for (int x = w - 2; x >= 0; x--) {
                    if (diff(pr.getColor(x, y), base) > 0.02) {
                        right = x;
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    // 这一整行都是一个颜色：采样线落在了纯白区域，换一条
                    note = note + " y=" + y + "整行同色跳过";
                    continue;
                }
                int g = w - 1 - right;
                if (g < gap) {
                    gap = g;
                    usedY = y;
                }
            }
            if (usedY < 0) {
                System.out.println("[UI] 像素[" + tag + "] 三条采样线都是纯色，跳过（" + note.trim() + "）");
                System.out.flush();
                return;
            }
            System.out.println("[UI] 像素[" + tag + "] 用 y=" + usedY + " 内容右边界距窗口右边=" + gap + "px");
            System.out.flush();
            if (expectGap) {
                check("像素[" + tag + "]：探针有效，故意缩窄后能抓出白边（实测 " + gap + "px）", gap > 40);
            } else {
                check("像素[" + tag + "]：表格右边缘距窗口右边不超 40px（实测 " + gap + "px）", gap <= 40);
            }
        } catch (RuntimeException e) {
            check("像素[" + tag + "]：截图不抛异常", false);
        }
    }

    /** 页面根节点实测宽高 / 场景宽高，用来判「内容只占一块、四面留白」。 */
    private String pageSize() {
        Node p = scene.lookup(".app-page");
        if (p == null) {
            return "无";
        }
        javafx.geometry.Bounds b = p.localToScene(p.getBoundsInLocal());
        return (int) b.getWidth() + "x" + (int) b.getHeight()
                + "@" + (int) b.getMinX() + "," + (int) b.getMinY()
                + " sceneH=" + (int) scene.getHeight();
    }

    private static double diff(javafx.scene.paint.Color a, javafx.scene.paint.Color b) {
        return Math.abs(a.getRed() - b.getRed()) + Math.abs(a.getGreen() - b.getGreen())
                + Math.abs(a.getBlue() - b.getBlue());
    }

    private static String hex(javafx.scene.paint.Color c) {
        return String.format("#%02x%02x%02x", (int) Math.round(c.getRed() * 255),
                (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255));
    }

    private void check(String what, boolean ok) {
        checks++;
        if (ok) {
            pass++;
        } else {
            fails.add(currentStep + " · " + what);
        }
        if (!ok) {
            System.out.println("[UI][FAIL] " + currentStep + " · " + what);
            System.out.flush();
        }
    }

    /** 上一次量到的页面/窗口位置，用来抓「弹窗一出整体就往左跑、右边空一片」。 */
    private double lastPageW = Double.NaN;
    private double lastStageX = Double.NaN;
    private double lastStageW = Double.NaN;

    /**
     * 页面显示体检：这一页必须铺满窗口（左右都贴齐），窗口位置不能被任何操作挤走。
     *
     * <p>这一条专门盯「弹窗一出来整个界面往左移动、右边出现一片空白」：
     * 那种问题不抛异常，只看日志和返回值永远发现不了，只能量坐标。
     */
    private void layout(String tag) {
        Node page = scene.lookup(".app-page");
        if (page == null) {
            check("量布局[" + tag + "]：找得到页面根节点", false);
            return;
        }
        javafx.geometry.Bounds b = page.localToScene(page.getBoundsInLocal());
        double pageW = b.getWidth();
        double pageX = b.getMinX();
        double pageBot = b.getMaxY();
        double stageW = stage.getWidth();
        double stageX = stage.getX();
        double stageH = stage.getHeight();
        System.out.println("[UI] 布局[" + tag + "] stage.x=" + (int) stageX + " w=" + (int) stageW
                + " h=" + (int) stageH + " page.x=" + (int) pageX + " w=" + (int) pageW);
        System.out.flush();
        check("量布局[" + tag + "]：页宽铺满窗口", Math.abs(pageW - stageW) <= 2);
        check("量布局[" + tag + "]：页面左边贴齐 0", Math.abs(pageX) <= 1);
        check("量布局[" + tag + "]：页面高度不超窗口", pageBot <= stageH + 1);
        // 场景尺寸才是权威：stage 尺寸含边框阴影，拿它比会差 2px 看不清真相。
        // 这两条盯的是「内容只占窗口一块、下边留一条空隙」那种视觉毛病。
        check("量布局[" + tag + "]：页宽等于场景宽", Math.abs(pageW - scene.getWidth()) <= 2);
        check("量布局[" + tag + "]：页底贴到场景底（下方不留白）",
                Math.abs(scene.getHeight() - pageBot) <= 2);
        // 同一宽度下，页面不能被挤窄（被挤窄就是右边那条白）
        if (!Double.isNaN(lastPageW) && Math.abs(stageW - lastStageW) <= 1) {
            check("量布局[" + tag + "]：页面没被挤窄", pageW >= lastPageW - 1);
        }
        // 窗口位置不能被任何操作挪走
        if (!Double.isNaN(lastStageX)) {
            check("量布局[" + tag + "]：窗口位置没变", Math.abs(stageX - lastStageX) <= 1);
        }
        // 页面顶层的几块（筛选行 / 列表 / 页脚）不许横向溢出到窗口外
        if (page instanceof javafx.scene.Parent p) {
            for (Node kid : p.getChildrenUnmodifiable()) {
                if (!kid.isVisible() || kid.getBoundsInLocal().getWidth() <= 0) {
                    continue;
                }
                javafx.geometry.Bounds kb = kid.localToScene(kid.getBoundsInLocal());
                if (kb.getMaxX() > stageW + 1.5 || kb.getMinX() < -1.5) {
                    check("量布局[" + tag + "]：子块没横向溢出", false);
                }
            }
        }
        lastPageW = pageW;
        lastStageX = stageX;
        lastStageW = stageW;
    }

    /** 量一次外壳与表格：表格必须跟得上容器，列宽总和必须铺满表格。 */    private void geometry(String tag) {
        Node cardNode = scene.lookup(".table-card");
        TableView<?> tv = table().orElse(null);
        if (!(cardNode instanceof Region card) || tv == null) {
            check("量几何[" + tag + "]：找得到表格容器", false);
            return;
        }
        double cardW = card.getWidth();
        double tvW = tv.getWidth();
        double cols = 0;
        for (TableColumn<?, ?> c : tv.getColumns()) {
            cols += c.getWidth();
        }
        System.out.println("[UI] 几何[" + tag + "] stage=" + (int) stage.getWidth()
                + " card=" + (int) cardW + " table=" + (int) tvW + " cols=" + (int) cols);
        System.out.flush();
        check("量几何[" + tag + "]：表格宽度跟得上容器", tvW >= cardW - 26);
        check("量几何[" + tag + "]：列宽总和铺满表格", cols >= tvW - 30);
        check("量几何[" + tag + "]：内容没有超出窗口", tvW <= stage.getWidth() + 1);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private java.util.Optional<TableView> table() {
        Node n = scene.lookup(".table-view");
        return n instanceof TableView tv ? java.util.Optional.of(tv) : java.util.Optional.empty();
    }

    private List<Button> pillTabs() {
        List<Button> out = new ArrayList<>();
        for (Node n : scene.getRoot().lookupAll(".pill-tab")) {
            if (n instanceof Button b) {
                out.add(b);
            }
        }
        return out;
    }

    private void clickNav(String text) {
        for (Node n : scene.getRoot().lookupAll(".nav-item")) {
            if (n instanceof Label l && text.equals(l.getText())) {
                check("导航「" + text + "」挂了点击处理", l.getOnMouseClicked() != null);
                if (l.getOnMouseClicked() != null) {
                    l.getOnMouseClicked().handle(null);
                }
                return;
            }
        }
        check("找到导航「" + text + "」", false);
    }

    private String navActive() {
        for (Node n : scene.getRoot().lookupAll(".nav-item")) {
            if (n instanceof Label l && l.getStyleClass().contains("nav-active")) {
                return l.getText();
            }
        }
        return "";
    }

    private boolean hasButton(String text) {
        return findButton(text) != null;
    }

    private boolean visible(String selector) {
        Node n = scene.lookup(selector);
        return n != null && n.isVisible();
    }

    private Button findButton(String text) {
        for (Node n : scene.getRoot().lookupAll(".button")) {
            if (n instanceof Button b && b.isVisible() && b.getText() != null
                    && (b.getText().equals(text) || b.getText().startsWith(text))) {
                return b;
            }
        }
        return null;
    }

    private void clickButton(String text) {
        Button b = findButton(text);
        check("找到按钮「" + text + "」", b != null);
        if (b != null) {
            b.fire();
        }
    }

    /** 点一个会弹窗的按钮：先排一次关闭，等弹窗真的起来再关，避免 showAndWait 把测试卡死。 */
    private void clickDialog(String buttonText, String expectTitle) {
        openDialog(expectTitle, () -> clickButton(buttonText));
    }

    private void openDialog(String expectTitle, Runnable open) {
        // 700ms 后检查「真的弹出来了」再关；1300ms 后检查「关干净了」并放行下一步。
        // 弹窗走 showAndWait，会进嵌套事件循环，延时回调照样会跑，所以不用开线程。
        busy = true;
        PauseTransition close = new PauseTransition(Duration.millis(700));
        close.setOnFinished(e -> {
            boolean shown = dialogTitled(expectTitle);
            check("弹窗「" + expectTitle + "」打开了", shown);
            if (shown) {
                // 弹窗开着的时候，主窗的内容必须还是铺满的（右侧白条那个 bug 的回归点）
                geometry("弹窗打开时");
                layout("弹窗打开时");
            }
            closeDialogs();
        });
        close.play();
        PauseTransition after = new PauseTransition(Duration.millis(1400));
        after.setOnFinished(e -> {
            check("弹窗「" + expectTitle + "」关掉了", !dialogTitled(expectTitle));
            check("关掉「" + expectTitle + "」后没有多余窗口", dialogs() == 0);
            geometry("弹窗关掉后");
            layout("弹窗关掉后");
            busy = false;
        });
        after.play();
        // 关键：动画/布局回调里不能 showAndWait（JavaFX 会直接抛
        // "showAndWait is not allowed during animation or layout processing"），
        // 所以把「点按钮」排到动画这一帧之后再执行。
        Platform.runLater(open);
    }

    private long dialogs() {
        return Window.getWindows().stream()
                .filter(w -> w != stage && w.isShowing() && !(w instanceof javafx.stage.PopupWindow))
                .count();
    }

    private boolean dialogTitled(String part) {
        return Window.getWindows().stream().anyMatch(w -> {
            if (w == stage || !w.isShowing()) {
                return false;
            }
            if (w instanceof Stage s) {
                return s.getTitle() != null && s.getTitle().contains(part);
            }
            return false;
        });
    }

    private void closeDialogs() {
        for (Window w : new ArrayList<>(Window.getWindows())) {
            if (w == stage) {
                continue;
            }
            try {
                if (w.isShowing()) {
                    w.hide();
                }
            } catch (RuntimeException ignored) {
                // 已经关掉的窗口再 hide 会抛，忽略
            }
        }
    }

    // ---------------- 调度 ----------------

    private void tick() {
        if (queue.isEmpty()) {
            finish();
            return;
        }
        if (busy) {
            // 上一步的弹窗还没关干净，等一下再进下一步，别让两步抢同一个窗口
            PauseTransition wait = new PauseTransition(Duration.millis(120));
            wait.setOnFinished(e -> tick());
            wait.play();
            return;
        }
        queue.removeFirst().run();
        PauseTransition p = new PauseTransition(Duration.millis(GAP_MS));
        p.setOnFinished(e -> tick());
        p.play();
    }

    private void finish() {
        PauseTransition p = new PauseTransition(Duration.millis(400));
        p.setOnFinished(e -> {
            System.out.println("[UI] 检查项 " + checks + " 个，通过 " + pass + "，失败 " + fails.size());
            for (String f : fails) {
                System.out.println("[UI][FAIL] " + f);
            }
            System.out.println(fails.isEmpty() ? "UITEST PASSED" : "UITEST FAILED");
            System.out.flush();
            int code = fails.isEmpty() ? 0 : 1;
            Thread t = new Thread(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                Runtime.getRuntime().halt(code);
            }, "taskflow-uitest-exit");
            t.setDaemon(true);
            t.start();
            Platform.exit();
        });
        p.play();
    }
}











