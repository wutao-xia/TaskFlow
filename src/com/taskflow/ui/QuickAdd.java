package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.db.TaskDao;
import com.taskflow.service.TaskService;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 速记：一行文字把任务录进去。
 *
 * <p>市面上的任务工具被抱怨最多的一条是「录一条任务比干这件事还费劲」——
 * 要开弹窗、挨个下拉选组、选优先级、点日期控件。速记把这一步压成一句话：
 * <pre>改登录接口 !P1 @张三 明天 +回归组 #需求</pre>
 * 方括号里的东西都能省，剩下的自然语言就是标题。
 */
public final class QuickAdd {

    /** 解析结果：没写到的字段一律为空 / 0，交给 service 走默认值。 */
    public record Parsed(String title, String priority, String owner, String planEnd,
                         long folderId, String folderName, String category) {
    }

    private static final Pattern FULL_DATE = Pattern.compile("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$");
    private static final Pattern SHORT_DATE = Pattern.compile("^(\\d{1,2})[-/](\\d{1,2})$");

    private QuickAdd() {
    }

    /**
     * 把一句话拆成任务字段。认不出来的记号原样留在标题里，
     * 宁可多两个字也别悄悄吞掉用户写的内容。
     */
    public static Parsed parse(String input, TaskService svc) {
        String text = input == null ? "" : input.trim();
        String priority = "";
        String owner = "";
        String planEnd = "";
        long folderId = 0;
        String folderName = "";
        String category = "";
        List<String> titleParts = new ArrayList<>();

        for (String raw : text.split("\\s+")) {
            String tok = raw.trim();
            if (tok.isEmpty()) {
                continue;
            }
            if (tok.startsWith("!") && tok.length() > 1) {
                String code = matchPriority(tok.substring(1), svc);
                if (code != null && priority.isEmpty()) {
                    priority = code;
                    continue;
                }
            }
            if (tok.startsWith("@") && tok.length() > 1) {
                if (owner.isEmpty()) {
                    owner = tok.substring(1);
                    continue;
                }
                // 只认第一个负责人；第二个不吞掉，留在标题里让人看见自己写了俩
            }
            if (tok.startsWith("+") && tok.length() > 1) {
                Model.Folder f = matchFolder(tok.substring(1), svc);
                if (f != null) {
                    folderId = f.id();
                    folderName = f.name();
                    continue;
                }
            }
            if (tok.startsWith("#") && tok.length() > 1) {
                String cat = matchCategory(tok.substring(1), svc);
                if (cat != null) {
                    category = cat;
                    continue;
                }
            }
            String date = matchDate(tok);
            if (date != null) {
                planEnd = date;
                continue;
            }
            titleParts.add(tok);
        }
        return new Parsed(String.join(" ", titleParts).trim(), priority, owner, planEnd,
                folderId, folderName, category);
    }

    /** !P1 / !p1 / !紧急 都认；不在字典里的返回 null（当标题文字处理）。 */
    private static String matchPriority(String raw, TaskService svc) {
        String up = raw.toUpperCase(java.util.Locale.ROOT);
        for (Model.DictItem it : svc.dict(TaskService.DICT_PRIORITY)) {
            if (it.code().equalsIgnoreCase(raw) || it.name().equals(raw)) {
                return it.code();
            }
        }
        if (up.matches("P[0-3]")) {
            return up;
        }
        return null;
    }

    private static Model.Folder matchFolder(String raw, TaskService svc) {
        Model.Folder fuzzy = null;
        for (Model.Folder f : svc.folders()) {
            if (f.name().equals(raw)) {
                return f;
            }
            if (fuzzy == null && f.name().contains(raw)) {
                fuzzy = f;
            }
        }
        return fuzzy;
    }

    private static String matchCategory(String raw, TaskService svc) {
        for (Model.DictItem it : svc.dict(TaskService.DICT_CATEGORY)) {
            if (it.name().equals(raw) || it.code().equalsIgnoreCase(raw)) {
                return it.code();
            }
        }
        return null;
    }

    /** 今天 / 明天 / 后天 / 大后天 / 周三 / 下周三 / 2026-01-05 / 1-5；认不出来返回 null。 */
    static String matchDate(String tok) {
        LocalDate today = LocalDate.now();
        switch (tok) {
            case "今天":
            case "今日":
                return today.toString();
            case "明天":
            case "明日":
                return today.plusDays(1).toString();
            case "后天":
                return today.plusDays(2).toString();
            case "大后天":
                return today.plusDays(3).toString();
            case "下周":
                return today.plusWeeks(1).toString();
            default:
                break;
        }
        Matcher full = FULL_DATE.matcher(tok);
        if (full.matches()) {
            return String.format("%04d-%02d-%02d", Integer.parseInt(full.group(1)),
                    Integer.parseInt(full.group(2)), Integer.parseInt(full.group(3)));
        }
        Matcher shortD = SHORT_DATE.matcher(tok);
        if (shortD.matches()) {
            int month = Integer.parseInt(shortD.group(1));
            int day = Integer.parseInt(shortD.group(2));
            if (month < 1 || month > 12 || day < 1 || day > 31) {
                return null;
            }
            // 只校验了 1~31，2/29 平年、4/31 这种不存在的日子会直接把 LocalDate.of 抛崩，
            // 用户只是在标题里打了个日期样式而已，认不出来就该留在标题里
            LocalDate d;
            try {
                d = LocalDate.of(today.getYear(), month, day);
            } catch (java.time.DateTimeException ex) {
                return null;
            }
            if (d.isBefore(today)) {
                try {
                    d = d.plusYears(1);
                } catch (java.time.DateTimeException ex) {
                    return null;
                }
            }
            return d.toString();
        }
        Integer dow = weekday(tok);
        if (dow != null) {
            LocalDate d = nextOnOrAfter(today, dow);
            if (tok.startsWith("下下周")) {
                d = d.plusWeeks(2);
            } else if (tok.startsWith("下周")) {
                d = d.plusWeeks(1);
            }
            return d.toString();
        }
        return null;
    }

    private static Integer weekday(String tok) {
        String s = tok;
        for (String prefix : new String[]{"下下周", "下周", "本周", "这周", "周", "星期", "礼拜"}) {
            if (s.startsWith(prefix)) {
                s = s.substring(prefix.length());
                break;
            }
        }
        switch (s) {
            case "一": case "1": return 1;
            case "二": case "2": return 2;
            case "三": case "3": return 3;
            case "四": case "4": return 4;
            case "五": case "5": return 5;
            case "六": case "6": return 6;
            case "日": case "天": case "7": return 7;
            default: return null;
        }
    }

    private static LocalDate nextOnOrAfter(LocalDate from, int isoDow) {
        int delta = (isoDow - from.getDayOfWeek().getValue() + 7) % 7;
        return from.plusDays(delta);
    }

    /** 打开速记窗；成功后由 after 负责刷新列表。 */
    public static void open(TaskService svc, String me, Runnable after) {
        open(svc, me, after, "");
    }

    /** 同上，可带初始文本（截图预览与“把剪贴板变成任务”复用）。 */
    public static void open(TaskService svc, String me, Runnable after, String initial) {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dlg = Dialogs.attach(
                new javafx.scene.control.Dialog<>());
        dlg.setTitle("速记一条");
        dlg.setHeaderText(null);
        javafx.scene.control.ButtonType ok = new javafx.scene.control.ButtonType(
                "创建", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(ok, javafx.scene.control.ButtonType.CANCEL);

        TextField input = new TextField();
        input.setPromptText("整理本月报销单 !P1 @张三 明天 +行政组 #财务");

        Label preview = new Label();
        preview.getStyleClass().add("muted");
        preview.setWrapText(true);

        Label hint = new Label("支持：!P0~P3 优先级　@负责人　今天/明天/周三/下周三/2026-01-05 计划完成日"
                + "　+任务组　#类别；没写的都留空，剩下的文字就是标题。");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        Label err = new Label();
        err.setStyle("-fx-text-fill: " + Theme.ink("#b42318") + ";");
        err.setWrapText(true);

        Runnable refreshPreview = () -> {
            Parsed p = parse(input.getText(), svc);
            if (input.getText() == null || input.getText().trim().isEmpty()) {
                preview.setText("在上面写一句话，这里会实时显示将要保存的内容");
                return;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("标题：").append(p.title().isBlank() ? "（空，请补标题）" : p.title());
            if (!p.priority().isBlank()) {
                sb.append("　优先级：").append(svc.dictName(TaskService.DICT_PRIORITY,
                        p.priority(), p.priority()));
            }
            if (!p.owner().isBlank()) {
                sb.append("　负责人：").append(p.owner());
            }
            if (!p.planEnd().isBlank()) {
                sb.append("　计划完成：").append(p.planEnd());
            }
            if (p.folderId() > 0) {
                sb.append("　任务组：").append(p.folderName());
            }
            if (!p.category().isBlank()) {
                sb.append("　类别：").append(svc.dictName(TaskService.DICT_CATEGORY,
                        p.category(), p.category()));
            }
            preview.setText(sb.toString());
        };
        if (initial != null && !initial.isBlank()) {
            input.setText(initial);
        }
        input.textProperty().addListener((o, a, b) -> refreshPreview.run());
        refreshPreview.run();

        // 速记是“先记下来”的入口，多数是今天的活；但别硬塞，给个记住上次的勾选
        UiPrefs prefs = UiPrefs.load(svc.dataDir());
        javafx.scene.control.CheckBox dueToday =
                new javafx.scene.control.CheckBox("没写日期就按今天到期");
        dueToday.setSelected(prefs.getBool("quick.dueToday", false));

        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(10, input, preview, hint, err, dueToday);
        box.setPadding(new Insets(14, 4, 4, 4));
        box.setPrefWidth(520);
        dlg.getDialogPane().setContent(box);
        // 标题为空时拦住「创建」，别把弹窗关掉让人重打一遍
        javafx.scene.Node okButton = dlg.getDialogPane().lookupButton(ok);
        if (okButton != null) {
            okButton.addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
                Parsed p = parse(input.getText(), svc);
                if (p.title().isBlank()) {
                    err.setText("标题不能为空：把要干的事写进来就行，其它记号都可选");
                    input.requestFocus();
                    ev.consume();
                }
            });
        }
        dlg.setOnShown(e -> {
            javafx.application.Platform.runLater(() -> {
                input.requestFocus();
                input.selectAll();
            });
            javafx.scene.Node okBtn = dlg.getDialogPane().lookupButton(ok);
            if (okBtn != null) {
                okBtn.getStyleClass().add("btn-primary");
            }
            Screenshot.captureWindow(dlg.getDialogPane().getScene().getWindow(),
                    "taskflow.screenshot.quick");
        });

        dlg.showAndWait().ifPresent(bt -> {
            if (bt != ok) {
                return;
            }
            Parsed p = parse(input.getText(), svc);
            if (p.title().isBlank()) {
                Dialogs.error("标题不能为空：把要干的事写进来就行，其它记号都可选");
                return;
            }
            try {
                String today = LocalDate.now().toString();
                prefs.putBool("quick.dueToday", dueToday.isSelected());
                String planEnd = p.planEnd().isBlank()
                        ? (dueToday.isSelected() ? today : null)
                        : p.planEnd();
                svc.createTask(new TaskDao.NewTask(
                        p.folderId() == 0 ? null : p.folderId(), null,
                        p.title(), "",
                        p.priority().isBlank() ? null : p.priority(),
                        me == null || me.isBlank() ? svc.selfName() : me,
                        p.owner().isBlank()
                                ? (me == null || me.isBlank() ? svc.selfName() : me)
                                : p.owner(),
                        today, null, planEnd,
                        null, p.category().isBlank() ? null : p.category(), null));
            } catch (RuntimeException ex) {
                Dialogs.error(ex.getMessage());
                return;
            }
            if (after != null) {
                after.run();
            }
        });
    }
}
