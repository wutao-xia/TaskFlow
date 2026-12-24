package com.taskflow.ui;

import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;
import javafx.stage.Stage;

/**
 * 自绘窗口外壳：把菜单塞进标题栏、标题居中、右侧最小化/最大化/关闭，
 * 并补上无边框窗口丢失的拖动、双击最大化、八向拉伸。
 */
public final class Chrome {

    private static final double EDGE = 5;
    private static final double CORNER = 9;

    private static boolean maximized;
    private static Bounds restoreBounds;

    private Chrome() {
    }

    public static Node build(Stage stage, Node menus, String titleText, Node content) {
        return build(stage, menus, null, titleText, content);
    }

    /**
     * 右侧额外控件（顶栏的全局搜索框）挂在窗口按钮左边；
     * 传 null 就是纯窗口按钮，老调用行为不变。
     */
    public static Node build(Stage stage, Node menus, Node rightExtra, String titleText, Node content) {
        StackPane bar = new StackPane();
        bar.getStyleClass().add("title-bar");
        bar.setMinHeight(38);
        bar.setPrefHeight(38);
        bar.setMaxHeight(38);

        Label title = new Label(titleText);
        title.getStyleClass().add("title-text");
        title.setAlignment(Pos.CENTER);
        title.setMaxWidth(Double.MAX_VALUE);

        HBox left = new HBox(menus);
        left.setAlignment(Pos.CENTER_LEFT);
        left.getStyleClass().add("title-left");

        HBox right = new HBox(6, windowButtons(stage));
        if (rightExtra != null) {
            right.getChildren().add(0, rightExtra);
        }
        right.setAlignment(Pos.CENTER_RIGHT);
        right.getStyleClass().add("title-right");

        BorderPane layer = new BorderPane();
        layer.setLeft(left);
        layer.setRight(right);
        // 透明区域不拦截事件，标题才能双击最大化和拖动
        layer.setPickOnBounds(false);

        bar.getChildren().addAll(title, layer);

        // 标题是居中叠放的，只有两侧都还剩得下才算放得下；
        // 窄窗时整体隐藏，避免出现「备份还原任务管理系统」这种互相压字
        Runnable fitTitle = () -> {
            double tw = title.prefWidth(-1);
            double edge = bar.getWidth() / 2 - tw / 2;
            boolean show = edge > left.getWidth() + 8 && edge > right.getWidth() + 8;
            title.setVisible(show);
            title.setManaged(show);
        };
        bar.widthProperty().addListener((o, a, b) -> fitTitle.run());
        left.widthProperty().addListener((o, a, b) -> fitTitle.run());
        right.widthProperty().addListener((o, a, b) -> fitTitle.run());
        javafx.application.Platform.runLater(fitTitle);

        dragToMove(stage, bar);

        VBox shell = new VBox(bar, content);
        VBox.setVgrow(content, Priority.ALWAYS);
        shell.getStyleClass().add("app-shell");

        StackPane host = new StackPane(shell) {
            /**
             * 兜底：内容层必须正好等于窗口大小，大了要收回来，小了要撑满。
             *
             * <p>之前只处理了「小了撑满」，漏了「大了收回」—— 这一半才是「界面整体往左跑、
             * 右边空一片」的真凶：某些页（日历 / 时间线 / 看板）的首选宽度能到两三千像素，
             * 只要有一次布局按首选宽度把根节点排开（换页、弹窗关闭、截图、改缩放都可能触发），
             * 内容就比窗口还宽，left 对齐下右边那一截直接跑到窗口外，左边的边距和列宽全部错位，
             * 而且这个错误尺寸会一直留着，不自己恢复。
             */
            @Override
            protected void layoutChildren() {
                super.layoutChildren();
                double w = getWidth();
                double h = getHeight();
                if (w > 0 && h > 0
                        && (Math.abs(shell.getWidth() - w) > 0.5
                        || Math.abs(shell.getHeight() - h) > 0.5)) {
                    shell.resize(w, h);
                }
            }
        };
        host.getStyleClass().add("app-host");
        host.setAlignment(Pos.TOP_LEFT);
        shell.setMaxWidth(Double.MAX_VALUE);
        shell.setMaxHeight(Double.MAX_VALUE);
        addResizeZones(host, stage);
        return host;
    }

    // ---------------- 窗口按钮 ----------------

    private static Node[] windowButtons(Stage stage) {
        Label min = winButton("—", false);
        min.setOnMouseClicked(e -> stage.setIconified(true));

        Label max = winButton("□", false);
        max.setOnMouseClicked(e -> toggleMaximize(stage));

        Label close = winButton("✕", true);
        close.setOnMouseClicked(e -> stage.close());

        return new Node[]{min, max, close};
    }

    private static Label winButton(String glyph, boolean danger) {
        Label b = new Label(glyph);
        b.getStyleClass().add("win-btn");
        if (danger) {
            b.getStyleClass().add("win-btn-close");
        }
        b.setAlignment(Pos.CENTER);
        b.setMinSize(40, 30);
        b.setPrefSize(40, 30);
        return b;
    }

    // ---------------- 拖动 / 双击 ----------------

    private static void dragToMove(Stage stage, StackPane bar) {
        double[] off = new double[2];
        double[] last = {Double.NaN, Double.NaN};
        boolean[] dragging = new boolean[1];

        bar.setOnMousePressed(e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            off[0] = e.getScreenX() - stage.getX();
            off[1] = e.getScreenY() - stage.getY();
            last[0] = Double.NaN;
            dragging[0] = true;
        });

        bar.setOnMouseDragged(e -> {
            if (!dragging[0]) {
                return;
            }
            // MouseEvent 的 screenX 在窗口自身移动时会漂移（会越拖越快），
            // 所以用 AWT 的绝对指针位置（物理像素）换算成逻辑像素，按增量移动。
            double[] p = pointer();
            if (p == null) {
                return;
            }
            if (maximized) {
                restore(stage);
                last[0] = p[0];
                last[1] = p[1];
                e.consume();
                return;
            }
            if (Double.isNaN(last[0])) {
                last[0] = p[0];
                last[1] = p[1];
            }
            stage.setX(stage.getX() + (p[0] - last[0]));
            stage.setY(stage.getY() + (p[1] - last[1]));
            last[0] = p[0];
            last[1] = p[1];
            e.consume();
        });

        bar.setOnMouseReleased(e -> {
            dragging[0] = false;
            last[0] = Double.NaN;
            last[1] = Double.NaN;
        });

        bar.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                toggleMaximize(stage);
            }
        });
    }

    /** 指针的屏幕位置（逻辑像素）；取不到返回 null。 */
    private static double[] pointer() {
        try {
            if (robot == null) {
                robot = new javafx.scene.robot.Robot();
            }
            javafx.geometry.Point2D p = robot.getMousePosition();
            if (p == null) {
                return null;
            }
            return new double[]{p.getX(), p.getY()};
        } catch (Throwable t) {
            if (!Boolean.getBoolean("taskflow.chrome.quiet")) {
                t.printStackTrace();
            }
            return null;
        }
    }

    private static javafx.scene.robot.Robot robot;

    /** 供自动化预览直接最大化（等价双击标题栏）。 */
    public static void maximize(Stage stage) {
        if (!maximized) {
            toggleMaximize(stage);
        }
    }

    private static void toggleMaximize(Stage stage) {
        if (maximized) {
            restore(stage);
        } else {
            restoreBounds = new javafx.geometry.BoundingBox(
                    stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
            Rectangle2D vb = Screen.getPrimary().getVisualBounds();
            stage.setX(vb.getMinX());
            stage.setY(vb.getMinY());
            stage.setWidth(vb.getWidth());
            stage.setHeight(vb.getHeight());
            maximized = true;
        }
    }

    private static void restore(Stage stage) {
        if (restoreBounds == null) {
            return;
        }
        stage.setX(restoreBounds.getMinX());
        stage.setY(restoreBounds.getMinY());
        stage.setWidth(restoreBounds.getWidth());
        stage.setHeight(restoreBounds.getHeight());
        maximized = false;
    }

    // ---------------- 八向拉伸 ----------------

    private static void addResizeZones(StackPane host, Stage stage) {
        // 上下边
        host.getChildren().add(zone(host, stage, 0, -1, Pos.TOP_CENTER, Cursor.N_RESIZE, 0, EDGE));
        host.getChildren().add(zone(host, stage, 0, 1, Pos.BOTTOM_CENTER, Cursor.S_RESIZE, 0, EDGE));
        // 左右边
        host.getChildren().add(zone(host, stage, -1, 0, Pos.CENTER_LEFT, Cursor.W_RESIZE, EDGE, 0));
        host.getChildren().add(zone(host, stage, 1, 0, Pos.CENTER_RIGHT, Cursor.E_RESIZE, EDGE, 0));
        // 四个角
        host.getChildren().add(zone(host, stage, -1, -1, Pos.TOP_LEFT, Cursor.NW_RESIZE, CORNER, CORNER));
        host.getChildren().add(zone(host, stage, 1, -1, Pos.TOP_RIGHT, Cursor.NE_RESIZE, CORNER, CORNER));
        host.getChildren().add(zone(host, stage, -1, 1, Pos.BOTTOM_LEFT, Cursor.SW_RESIZE, CORNER, CORNER));
        host.getChildren().add(zone(host, stage, 1, 1, Pos.BOTTOM_RIGHT, Cursor.SE_RESIZE, CORNER, CORNER));
    }

    private static Region zone(StackPane host, Stage stage, int dirX, int dirY,
                               Pos align, Cursor cursor, double w, double h) {
        Region z = new Region();
        z.setCursor(cursor);
        z.setPickOnBounds(true);
        if (w > 0) {
            z.setMinWidth(w);
            z.setPrefWidth(w);
            z.setMaxWidth(w);
        }
        if (h > 0) {
            z.setMinHeight(h);
            z.setPrefHeight(h);
            z.setMaxHeight(h);
        }
        StackPane.setAlignment(z, align);

        double[] start = new double[6];
        z.setOnMousePressed(e -> {
            if (maximized) {
                return;
            }
            double[] p = pointer();
            if (p == null) {
                p = new double[]{e.getScreenX(), e.getScreenY()};
            }
            start[0] = p[0];
            start[1] = p[1];
            start[2] = stage.getX();
            start[3] = stage.getY();
            start[4] = stage.getWidth();
            start[5] = stage.getHeight();
            e.consume();
        });
        z.setOnMouseDragged(e -> {
            if (maximized) {
                return;
            }
            double[] p = pointer();
            if (p == null) {
                return;
            }
            double dx = p[0] - start[0];
            double dy = p[1] - start[1];
            double minW = Math.max(320, stage.getMinWidth());
            double minH = Math.max(240, stage.getMinHeight());
            double x = start[2];
            double y = start[3];
            double ww = start[4];
            double hh = start[5];

            if (dirX < 0) {
                ww = start[4] - dx;
                if (ww < minW) {
                    ww = minW;
                }
                x = start[2] + start[4] - ww;
            } else if (dirX > 0) {
                ww = Math.max(minW, start[4] + dx);
            }
            if (dirY < 0) {
                hh = start[5] - dy;
                if (hh < minH) {
                    hh = minH;
                }
                y = start[3] + start[5] - hh;
            } else if (dirY > 0) {
                hh = Math.max(minH, start[5] + dy);
            }

            stage.setX(x);
            stage.setY(y);
            stage.setWidth(ww);
            stage.setHeight(hh);
            e.consume();
        });
        return z;
    }
}
