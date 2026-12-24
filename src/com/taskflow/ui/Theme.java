package com.taskflow.ui;

import javafx.scene.Scene;
import javafx.scene.control.DialogPane;

/**
 * 外观：主题（浅色 / 深色）与界面字号。
 *
 * <p>取舍说明：
 * <ul>
 *   <li>主题用「叠加一张 dark.css」实现，浅色样式不动，深色只在需要覆盖的地方
 *       显式给颜色，避免出现半黑半白的控件；</li>
 *   <li>字号只改根节点的 -fx-font-size，并按同一比例缩放表格行高，
 *       否则字号变大后行会被裁（表格是固定行高的）。</li>
 *   <li>弹窗是独立 Scene，必须在 DialogPane 上再套一次，否则弹窗还是白底。</li>
 * </ul>
 */
public final class Theme {

    public static final String KEY_THEME = "ui.theme";
    public static final String KEY_FONT = "ui.fontScale";

    public static final String LIGHT = "light";
    public static final String DARK = "dark";

    /** 基准字号，和 app.css 里的 .root 保持一致。 */
    private static final double BASE_FONT = 13;
    /** 基准行高，和表格固定行高保持一致。 */
    public static final double BASE_ROW = 34;

    private static UiPrefs prefs;
    private static String darkCss;

    private Theme() {
    }

    public static void init(UiPrefs p) {
        prefs = p;
    }

    public static boolean dark() {
        return prefs != null && DARK.equals(prefs.get(KEY_THEME, LIGHT));
    }

    /** 字号倍率：0.9 / 1.0 / 1.15 / 1.3，异常值一律回落到 1.0。 */
    public static double scale() {
        if (prefs == null) {
            return 1.0;
        }
        try {
            double v = Double.parseDouble(prefs.get(KEY_FONT, "1.0"));
            if (v < 0.8 || v > 1.5) {
                return 1.0;
            }
            return v;
        } catch (RuntimeException e) {
            return 1.0;
        }
    }

    public static double fontPx() {
        return Math.round(BASE_FONT * scale() * 10) / 10.0;
    }

    public static double rowHeight() {
        return Math.round(BASE_ROW * scale());
    }

    public static void setTheme(String theme) {
        if (prefs != null) {
            prefs.put(KEY_THEME, DARK.equals(theme) ? DARK : LIGHT);
        }
    }

    public static void setScale(double scale) {
        if (prefs != null) {
            prefs.put(KEY_FONT, String.valueOf(scale));
        }
    }

    /** 主窗口：样式表 + 根字号。 */
    public static void applyScene(Scene scene) {
        if (scene == null) {
            return;
        }
        String css = darkCss();
        if (dark()) {
            if (!scene.getStylesheets().contains(css)) {
                scene.getStylesheets().add(css);
            }
        } else {
            scene.getStylesheets().remove(css);
        }
        if (scene.getRoot() != null) {
            scene.getRoot().setStyle("-fx-font-size: " + fontPx() + "px;");
        }
    }

    /** 弹窗：DialogPane 自带样式表列表，不依赖 Scene 是否已创建。 */
    public static void applyPane(DialogPane pane) {
        if (pane == null) {
            return;
        }
        String css = darkCss();
        if (dark()) {
            if (!pane.getStylesheets().contains(css)) {
                pane.getStylesheets().add(css);
            }
            pane.setStyle("-fx-font-size: " + fontPx() + "px; -fx-background-color: #1b2027;");
        } else {
            pane.getStylesheets().remove(css);
            pane.setStyle("-fx-font-size: " + fontPx() + "px;");
        }
    }

    private static String darkCss() {
        if (darkCss == null) {
            java.net.URL url = Theme.class.getResource("/dark.css");
            darkCss = url == null ? "" : url.toExternalForm();
        }
        return darkCss;
    }

    /**
     * 深色下的文字色换算。
     *
     * <p>表格单元格大量用内联样式写死浅色主题的墨色（#5b6472 这类灰），
     * 内联样式优先级高于样式表，深色下会变成“深灰字压在深灰底上”，
     * 看起来像几个残缺的笔画（实测负责人列的「我」就变成了「:」）。
     * 所以这些地方统一走这里换算一遍；浅色主题原样返回。
     */
    public static String ink(String lightHex) {
        if (!dark() || lightHex == null) {
            return lightHex;
        }
        switch (lightHex.toUpperCase()) {
            case "#111827":
            case "#1F2937":
            case "#374151":
                return "#E5E7EB";
            case "#475467":
            case "#4B5563":
                return "#C7D0DB";
            case "#5B6472":
            case "#64707F":
            case "#6B7280":
            case "#6B7480":
                return "#A9B4C1";
            case "#8B95A5":
            case "#98A2B3":
            case "#9AA3AF":
            case "#9AA3AD":
                return "#8D97A6";
            case "#2F6FED":
                return "#6BA5FF";
            case "#067647":
                return "#34D399";
            case "#D92D20":
                return "#F87171";
            case "#7A5B00":
                return "#FBBF24";
            default:
                return lightHex;
        }
    }

    /** 同上，给 setTextFill(Color.web(...)) 用。 */
    public static javafx.scene.paint.Color inkColor(String lightHex) {
        return javafx.scene.paint.Color.web(ink(lightHex));
    }

    /**
     * 深色下的填充色换算（浅底、分隔线用）。
     *
     * <p>时间线那种一块块手绘的界面会把底色写进内联样式：#F8FAFC 这种浅灰底
     * 在深色主题里会变成刺眼的白条，和「文字色换算」是同一类坑，只是方向上反过来。
     * 浅色主题原样返回；没登记过的颜色也原样返回（宁可不动，也不要猜成别的色）。
     */
    public static String surface(String lightHex) {
        if (!dark() || lightHex == null) {
            return lightHex;
        }
        switch (lightHex.toUpperCase()) {
            case "#FFFFFF":
                return "#20262E";
            case "#F8FAFC":
                return "#252C36";
            case "#F4F5F7":
                return "#252B34";
            case "#F1F4F9":
                return "#262D37";
            case "#EEF2F7":
                return "#2B333D";
            case "#EEF3FF":
                return "#24304A";
            case "#E8EDF3":
                return "#2C333C";
            case "#E5E7EB":
                return "#333B45";
            default:
                return lightHex;
        }
    }
}
