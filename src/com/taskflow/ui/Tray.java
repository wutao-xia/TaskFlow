package com.taskflow.ui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.MouseInfo;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.stage.Popup;
import javafx.stage.Screen;
import javafx.stage.Window;

/**
 * 系统托盘常驻。
 *
 * <p>台账类工具真正的用法是“整天挂在那儿、偶尔记一条”，所以关窗口不该等于退出：
 * 关掉就缩到托盘，单击回来，右键有新建/今日待办/退出。
 *
 * <p><b>为什么右键菜单是自绘的：</b>AWT 的 {@code PopupMenu} 在 Windows 上是原生菜单，
 * 字体由系统菜单句柄决定，{@code MenuItem.setFont()} 基本被忽略。这台机器上系统菜单字体
 * 解析成了不含中文的 Segoe UI，菜单里四个中文字全变成空心方块（截图确认过）。
 * 换成 JavaFX 自绘的 {@link Popup} 之后，字体走 JavaFX 的字体栈，中文一定能显示，
 * 顺带还能跟主界面用同一套圆角、留白和主色。
 */
public final class Tray {

    private static TrayIcon icon;
    private static boolean tipShownOnce;
    /** 当前弹着的自绘菜单，同一时刻只留一个。 */
    private static Popup menu;
    /** 菜单的宿主窗口，只为把弹出层压在正确的层级上，可以为 null。 */
    private static Window owner;
    /** 装托盘时存下的四个回调，供自测入口复现菜单。 */
    private static Runnable aOpen;
    private static Runnable aToday;
    private static Runnable aNewTask;
    private static Runnable aQuit;
    /** 菜单宿主用的影子窗口，见 {@link #menuOwner()}。 */
    private static javafx.stage.Stage ghost;

    private Tray() {
    }

    public static boolean supported() {
        return SystemTray.isSupported();
    }

    /** 主窗口建好后调一次，给托盘菜单一个宿主窗口（主窗隐藏时菜单仍然能弹）。 */
    public static void setOwner(Window window) {
        owner = window;
    }

    /**
     * 装托盘。四个回调分别对应「打开主窗 / 今日待办 / 新建任务 / 退出」。
     *
     * <p>注意这里<b>故意不</b>给 {@link TrayIcon} 挂 AWT {@code PopupMenu}：
     * 挂了之后 Windows 会自己接管右键、事件不再派发给 Java，菜单字体也就没法控制了。
     *
     * @return 装成功返回 true；系统不支持托盘或重复调用时按情况返回 false/true
     */
    public static boolean install(Runnable onOpen, Runnable onToday, Runnable onNewTask,
                                 Runnable onQuit) {
        if (!SystemTray.isSupported()) {
            return false;
        }
        if (icon != null) {
            return true;
        }
        try {
            TrayIcon ti = new TrayIcon(renderIcon(), "TaskFlow");
            ti.setImageAutoSize(true);
            // 取证用：把真正交给 Windows 的托盘图标存成 png（-Dtaskflow.tray.shot=路径）
            String shot = System.getProperty("taskflow.tray.shot");
            if (shot != null && !shot.isBlank() && ti.getImage() instanceof BufferedImage bi) {
                try {
                    javax.imageio.ImageIO.write(bi, "png", new java.io.File(shot));
                    System.out.println("[TaskFlow] 托盘图标已存证: " + shot
                            + " (" + bi.getWidth() + "x" + bi.getHeight() + ")");
                } catch (Exception e) {
                    System.out.println("[TaskFlow] 托盘图标存证失败: " + e.getMessage());
                }
            }
            ti.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseReleased(java.awt.event.MouseEvent e) {
                    boolean wantMenu = e.isPopupTrigger()
                            || e.getButton() == java.awt.event.MouseEvent.BUTTON3;
                    if (wantMenu) {
                        // 托盘事件里带的坐标不可靠（有的 JDK 给 0），直接用鼠标当前位置
                        java.awt.Point p = pointerLocation();
                        System.out.println("[TaskFlow] 托盘右键 at " + p.x + "," + p.y);
                        Platform.runLater(() -> showMenu(p.x, p.y, onOpen, onToday, onNewTask, onQuit));
                    } else if (e.getButton() == java.awt.event.MouseEvent.BUTTON1) {
                        Platform.runLater(onOpen);
                    }
                }
            });
            SystemTray.getSystemTray().add(ti);
            icon = ti;
            aOpen = onOpen;
            aToday = onToday;
            aNewTask = onNewTask;
            aQuit = onQuit;
            return true;
        } catch (Exception e) {
            // 托盘加不进去（被安全软件拦、Explorer 没起来）绝不能影响主流程
            System.out.println("[TaskFlow] 托盘安装失败（忽略）: " + e.getMessage());
            return false;
        }
    }

    public static void remove() {
        hideMenu();
        if (ghost != null) {
            try {
                ghost.hide();
            } catch (Exception ignored) {
                // 退出阶段无所谓
            }
        }
        if (icon == null) {
            return;
        }
        try {
            SystemTray.getSystemTray().remove(icon);
        } catch (Exception ignored) {
            // 退出阶段，失败无所谓
        }
        icon = null;
    }

    /** 托盘气泡。只在装了托盘时有效，失败静默。 */
    public static void notify(String title, String text) {
        if (icon == null) {
            return;
        }
        try {
            icon.displayMessage(title, text, TrayIcon.MessageType.NONE);
        } catch (Exception ignored) {
            // 气泡失败不影响功能
        }
    }

    /** 只在第一次缩到托盘时提示一次，免得每次都弹。 */
    public static boolean markTipShown() {
        if (tipShownOnce) {
            return false;
        }
        tipShownOnce = true;
        return true;
    }

    // ---------------------------------------------------------------- 自绘菜单

    private static void showMenu(double sx, double sy, Runnable onOpen, Runnable onToday,
                                 Runnable onNewTask, Runnable onQuit) {
        hideMenu();
        VBox box = new VBox(1);
        box.setPrefWidth(198);
        box.setStyle("-fx-background-color: white; -fx-background-radius: 10;"
                + "-fx-border-color: #E3E7EF; -fx-border-radius: 10; -fx-border-width: 1;"
                + "-fx-padding: 6;"
                + "-fx-effect: dropshadow(gaussian, rgba(16,24,40,0.20), 20, 0.10, 0, 8);");
        box.getChildren().addAll(
                entry("打开 TaskFlow", onOpen, box),
                entry("今日待办", onToday, box),
                entry("新建任务", onNewTask, box),
                separator(),
                entry("退出", onQuit, box));

        Popup p = new Popup();
        p.setAutoHide(true);
        p.setAutoFix(true);
        p.setHideOnEscape(true);
        p.getContent().add(box);
        p.setOnHidden(e -> {
            if (menu == p) {
                menu = null;
            }
            System.out.println("[TaskFlow] 托盘菜单已收起");
        });
        menu = p;

        double h = box.prefHeight(198);
        double w = 198;
        try {
            // 两段式：先在屏幕外 show 一次。Popup 的内容只有在真正挂上窗口、
            // 走一遍 CSS + 布局之后才有尺寸；一开始就按目标坐标 show 会得到 0×0 的窗口，
            // 看上去就是「菜单没弹出来」。第一段把尺寸量出来，第二段再挪到该在的位置。
            //
            // owner 必须是一个「确实显示着」的窗口：Popup 挂在隐藏的窗口上时（关窗口进托盘后
            // 主窗是 hide 的），Windows 会连 popup 一起收起来，于是右键毫无反应。
            // 所以这里用一个 1×1、全透明、不进任务栏的影子窗口当宿主。
            p.show(menuOwner(), -20000, -20000);
            // Popup 的 Scene 默认是白底，会把圆角切出来的四角填成方块，也让阴影没法透出来
            if (p.getScene() != null) {
                p.getScene().setFill(javafx.scene.paint.Color.TRANSPARENT);
            }
            double pw = p.getWidth() > 0 ? p.getWidth() : w + 40;
            double ph = p.getHeight() > 0 ? p.getHeight() : h + 40;
            // 窗口比内容大出来的一圈是 drop shadow 的外扩，定位时得把这圈刨掉，
            // 否则菜单会偏出去一个阴影的距离（右下角飘在半空）。
            double pad = Math.max(0, (pw - w) / 2);
            // 系统托盘在右下角，菜单按 Windows 的习惯往左上展开，右下角贴着图标
            double x = sx + 16 - pw;
            double y = sy + 6 - ph;
            Rectangle2D vis = screenOf(sx, sy);
            if (x + pw - pad > vis.getMaxX() - 4) {
                x = vis.getMaxX() - 4 - pw + pad;
            }
            if (y < vis.getMinY() + 4) {
                y = vis.getMinY() + 4 - pad;
            }
            p.setAnchorX(x);
            p.setAnchorY(y);
            System.out.println("[TaskFlow] 托盘菜单已弹出 内容 " + (int) box.getWidth() + "x"
                    + (int) box.getHeight() + " 窗口 " + (int) pw + "x" + (int) ph
                    + " at (" + (int) x + "," + (int) y + ")");
        } catch (Exception e) {
            System.out.println("[TaskFlow] 托盘菜单弹出失败: " + e.getMessage());
        }
    }

    /**
     * 自测入口：不点托盘、直接按“托盘图标在右下角”的位置把菜单弹出来。
     * <p>只在不带参数手工验收时用（{@code -Dtaskflow.tray.demo=visible|hidden}）。
     * 带 {@code hidden} 时先按“关窗口”的方式把主窗收起来再弹，专门验真实场景：
     * 窗口没了，Popup 还能不能出来。
     */
    public static void debugShowMenu() {
        Rectangle2D vis = Screen.getPrimary().getVisualBounds();
        showMenu(vis.getMaxX() - 34, vis.getMaxY() - 6, aOpen, aToday, aNewTask, aQuit);
    }

    static void hideMenu() {
        Popup p = menu;
        menu = null;
        if (p != null) {
            try {
                p.hide();
            } catch (Exception ignored) {
                // 退出阶段无所谓
            }
        }
    }

    /**
     * 菜单的宿主窗口：一个 1×1、全透明的工具窗。
     *
     * <p>浮动层不能挂在主窗上——关窗进托盘之后主窗是 hide 状态，
     * 挂在隐藏窗口上的 Popup 会被 Windows 一起收起来，右键就毫无反应。
     * 这个影子窗口一直 show 着，看不见、不进任务栏、不抢焦点，只负责当宿主。
     */
    private static Window menuOwner() {
        if (ghost == null) {
            try {
                javafx.stage.Stage g = new javafx.stage.Stage(javafx.stage.StageStyle.UTILITY);
                g.setScene(new javafx.scene.Scene(new javafx.scene.layout.Pane(), 1, 1));
                g.setOpacity(0);
                g.setX(-80);
                g.setY(-80);
                g.setWidth(1);
                g.setHeight(1);
                g.setResizable(false);
                g.setTitle("TaskFlow");
                ghost = g;
            } catch (Throwable t) {
                System.out.println("[TaskFlow] 托盘菜单宿主窗创建失败，退回主窗: " + t.getMessage());
                return owner;
            }
        }
        if (!ghost.isShowing()) {
            try {
                ghost.show();
            } catch (Throwable t) {
                System.out.println("[TaskFlow] 托盘菜单宿主窗 show 失败: " + t.getMessage());
                return owner;
            }
        }
        return ghost;
    }

    private static Node entry(String text, Runnable action, VBox parent) {
        Label l = new Label(text);
        l.setMaxWidth(Double.MAX_VALUE);
        l.setMinHeight(30);
        l.setPrefHeight(30);
        l.setPadding(new Insets(0, 26, 0, 13));
        l.setAlignment(Pos.CENTER_LEFT);
        l.setFont(Font.font(uiFont(), 13));
        l.setTextFill(javafx.scene.paint.Color.web("#23272E"));
        String idle = "-fx-background-radius: 6; -fx-cursor: hand;";
        l.setStyle(idle);
        l.setOnMouseEntered(e -> l.setStyle(
                "-fx-background-color: #EEF3FE; -fx-background-radius: 6; -fx-cursor: hand;"));
        l.setOnMouseExited(e -> l.setStyle(idle));
        l.setOnMouseClicked(e -> {
            hideMenu();
            Platform.runLater(action);
        });
        return l;
    }

    private static Node separator() {
        Region r = new Region();
        r.setPrefHeight(1);
        r.setMaxWidth(Double.MAX_VALUE);
        r.setStyle("-fx-background-color: #EBEEF4;");
        VBox.setMargin(r, new Insets(5, 8, 5, 8));
        return r;
    }

    private static String uiFont() {
        try {
            java.util.List<String> want = java.util.Arrays.asList(
                    "Microsoft YaHei UI", "Microsoft YaHei", "微软雅黑", "PingFang SC", "SimSun");
            for (String n : want) {
                for (String have : Font.getFamilies()) {
                    if (have.equalsIgnoreCase(n)) {
                        return have;
                    }
                }
            }
        } catch (Throwable ignored) {
            // 列不出字体就用默认
        }
        return "System";
    }

    private static Rectangle2D screenOf(double x, double y) {
        try {
            for (Screen s : Screen.getScreens()) {
                if (s.getVisualBounds().contains(x, y)) {
                    return s.getVisualBounds();
                }
            }
            return Screen.getPrimary().getVisualBounds();
        } catch (Exception e) {
            return new Rectangle2D(0, 0, 1920, 1080);
        }
    }

    private static java.awt.Point pointerLocation() {
        try {
            java.awt.Point p = MouseInfo.getPointerInfo().getLocation();
            if (p != null) {
                return p;
            }
        } catch (Throwable ignored) {
            // 取不到就退回屏幕右下角
        }
        try {
            java.awt.Rectangle r = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getMaximumWindowBounds();
            return new java.awt.Point(r.x + r.width - 40, r.y + r.height - 20);
        } catch (Throwable ignored) {
            return new java.awt.Point(1400, 800);
        }
    }

    // ---------------------------------------------------------------- 图标

    /**
     * 托盘图标：跟窗口、exe 用同一张设计稿。
     *
     * <p>托盘实际尺寸不是固定的 16px：125% 缩放下是 20px，150% 是 24px。
     * 直接把 32 缩到 20 会发虚，所以按屏幕缩放挑一张尺寸最贴的图，
     * 实在没有就近退化（32 → 16 → 现场画一张）。
     */
    private static BufferedImage renderIcon() {
        int target = 16;
        try {
            target = (int) Math.round(16
                    * javafx.stage.Screen.getPrimary().getOutputScaleX());
        } catch (Throwable ignore) {
            // 拿不到缩放就按 16 处理
        }
        int pick = target <= 16 ? 16 : target <= 20 ? 20 : target <= 24 ? 24 : 32;
        for (int size : new int[]{pick, 24, 20, 32, 16}) {
            String res = "/app-" + size + ".png";
            try (java.io.InputStream in = Tray.class.getResourceAsStream(res)) {
                if (in == null) {
                    continue;
                }
                BufferedImage fromRes = javax.imageio.ImageIO.read(in);
                if (fromRes != null) {
                    return fromRes;
                }
            } catch (Exception e) {
                System.out.println("[TaskFlow] 托盘图标 " + res + " 读取失败: " + e.getMessage());
            }
        }
        return drawIcon(pick);
    }

    /** app-*.png 缺失时的兜底：蓝底白勾，画法与 MakeIcon 完全一致（同一比例）。 */
    private static BufferedImage drawIcon(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        double k = size / 32.0;
        g.setColor(new Color(0x2F, 0x6F, 0xED));
        g.fill(new RoundRectangle2D.Double(0, 0, size, size, 9 * k, 9 * k));
        g.setColor(Color.WHITE);
        g.setStroke(new java.awt.BasicStroke((float) (3.6 * k),
                java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
        g.drawLine(8 * size / 32, 17 * size / 32, 14 * size / 32, 23 * size / 32);
        g.drawLine(14 * size / 32, 23 * size / 32, 24 * size / 32, 10 * size / 32);
        g.dispose();
        return img;
    }
}
