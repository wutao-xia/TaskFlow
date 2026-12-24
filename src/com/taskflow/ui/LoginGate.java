package com.taskflow.ui;

import com.taskflow.core.DomainException;
import com.taskflow.service.AccountService;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * 启动门：首次设置账号 / 登录 / 忘记密码。
 *
 * 免密登录开了且没过复核期就直接放行（不打扰），到期必须重新输密码——
 * 单机台账也一样，笔记本丢了就等于台账被人翻走了。
 */
public final class LoginGate {

    private LoginGate() {
    }

    /** 返回 true 表示放行进入主界面；false 表示用户关掉了窗口，程序退出。 */
    public static boolean show(AccountService account) {
        // 免密期里 show() 会直接放行；但要截登录页时就得让窗口真的出来
        boolean forceShot = System.getProperty("taskflow.screenshot.login") != null;
        if (!forceShot && account.hasUser() && account.canSkipPassword()) {
            account.autoLogin(account.firstUsername());
            return true;
        }
        Stage stage = new Stage();
        stage.setTitle("任务管理系统");
        StackPane root = new StackPane();
        root.setStyle("-fx-background-color: linear-gradient(to bottom right, #eef3fb, #f8fafc);");
        Scene scene = new Scene(root, 470, 590);
        stage.setScene(scene);
        boolean[] ok = {false};
        if (!account.hasUser()) {
            root.getChildren().add(setupCard(account, ok, stage));
        } else {
            root.getChildren().add(loginCard(account, ok, stage, root));
        }
        stage.setOnCloseRequest(e -> ok[0] = false);
        // 自动化截图：-Dtaskflow.screenshot.login=<png> 时显示一下就截图退出，不进主窗
        if (System.getProperty("taskflow.screenshot.login") != null) {
            stage.show();
            stage.toFront();
            // 返回 true 让主流程继续走，不然 Main 立刻 exit，1.6 秒后的截图根本没机会跑
            Screenshot.captureWindow(stage, "taskflow.screenshot.login");
            return true;
        }
        stage.showAndWait();
        return ok[0];
    }

    // ================= 首次设置 =================

    private static Region setupCard(AccountService account, boolean[] ok, Stage stage) {
        TextField user = new TextField();
        user.setPromptText("登录用的账号，例如 zhang");
        PasswordField pwd = new PasswordField();
        pwd.setPromptText("至少 8 位");
        PasswordField pwd2 = new PasswordField();
        pwd2.setPromptText("再输一遍");
        PasswordField phrase = new PasswordField();
        phrase.setPromptText("至少 6 位，忘了密码靠它重置");
        TextField hint = new TextField();
        hint.setPromptText("提示语，例如：老地方 + 生日");
        Label err = errorLabel();

        Button save = new Button("创建账号并进入");
        save.setDefaultButton(true);
        save.setMaxWidth(Double.MAX_VALUE);
        save.getStyleClass().add("primary");
        save.setStyle("-fx-background-color:#2f6fed;-fx-text-fill:white;-fx-font-size:14px;-fx-padding:10 16;"
                + "-fx-background-radius:6;");
        save.setOnAction(e -> {
            try {
                if (!pwd.getText().equals(pwd2.getText())) {
                    throw new DomainException("两次输入的密码不一样");
                }
                account.setup(user.getText(), pwd.getText(), phrase.getText(), hint.getText());
                ok[0] = true;
                stage.close();
            } catch (DomainException ex) {
                err.setText(ex.getMessage());
            }
        });

        Region card = card("第一次使用，先建个账号",
                "系统里会存客户的服务器地址、账号口令这类东西，所以本机要有一道门。"
                        + "密码和密保口令都只存在这台机器上，忘了没有后门",
                label("账号"), user,
                label("密码"), pwd,
                label("确认密码"), pwd2,
                label("密保口令"), phrase,
                label("密保提示"), hint,
                err, save);
        return wrap(card);
    }

    // ================= 登录 =================

    private static Region loginCard(AccountService account, boolean[] ok, Stage stage, StackPane root) {
        String first = account.firstUsername();
        TextField user = new TextField(first == null ? "" : first);
        PasswordField pwd = new PasswordField();
        pwd.setPromptText("密码");
        CheckBox remember = new CheckBox("免密登录（"
                + account.VERIFY_DEFAULT_DAYS + " 天内不再输密码，到期强制重验）");
        remember.setSelected(false);
        Label err = errorLabel();

        Button login = new Button("登录");
        login.setDefaultButton(true);
        login.setMaxWidth(Double.MAX_VALUE);
        login.setStyle("-fx-background-color:#2f6fed;-fx-text-fill:white;-fx-font-size:14px;-fx-padding:10 16;"
                + "-fx-background-radius:6;");
        login.setOnAction(e -> {
            String u = user.getText() == null ? "" : user.getText().trim();
            String p = pwd.getText() == null ? "" : pwd.getText();
            if (u.isEmpty()) {
                err.setText("请输入账号");
                return;
            }
            if (p.isEmpty()) {
                err.setText("请输入密码");
                return;
            }
            if (!account.login(u, p)) {
                int fails = account.recentFailures(u, 5);
                err.setText("账号或密码不对" + (fails >= 3 ? "（已经错 " + fails + " 次，注意大小写）" : ""));
                pwd.selectAll();
                return;
            }
            try {
                if (remember.isSelected()) {
                    account.setRemember(true, p);
                }
            } catch (DomainException ignored) {
                // 免密没开成不影响这次登录
            }
            ok[0] = true;
            stage.close();
        });

        Button forgot = new Button("忘记密码");
        forgot.setStyle("-fx-background-color:transparent;-fx-text-fill:#2f6fed;-fx-padding:0;");
        forgot.setOnAction(e -> root.getChildren().setAll(forgotCard(account, ok, stage, root)));

        HBox foot = new HBox(forgot);
        foot.setAlignment(Pos.CENTER_RIGHT);

        Region card = card("欢迎回来",
                "这台机器上的任务管理系统",
                label("账号"), user,
                label("密码"), pwd,
                remember,
                err, login, foot);
        return wrap(card);
    }

    // ================= 忘记密码 =================

    private static Region forgotCard(AccountService account, boolean[] ok, Stage stage, StackPane root) {
        TextField user = new TextField(account.firstUsername());
        PasswordField phrase = new PasswordField();
        phrase.setPromptText("注册时设的密保口令");
        PasswordField pwd = new PasswordField();
        pwd.setPromptText("新密码，至少 8 位");
        PasswordField pwd2 = new PasswordField();
        pwd2.setPromptText("再输一遍");
        Label hint = new Label();
        hint.setStyle("-fx-text-fill:#8a94a6;-fx-font-size:12px;");
        hint.setWrapText(true);
        Runnable refreshHint = () -> {
            String h = account.phraseHint(user.getText());
            hint.setText(h.isBlank() ? "这个账号没有设密保提示" : "密保提示：" + h);
        };
        refreshHint.run();
        user.textProperty().addListener((o, a, b) -> refreshHint.run());

        Label err = errorLabel();
        Button reset = new Button("用密保重置密码");
        reset.setDefaultButton(true);
        reset.setMaxWidth(Double.MAX_VALUE);
        reset.setStyle("-fx-background-color:#2f6fed;-fx-text-fill:white;-fx-font-size:14px;-fx-padding:10 16;"
                + "-fx-background-radius:6;");
        reset.setOnAction(e -> {
            try {
                if (!pwd.getText().equals(pwd2.getText())) {
                    throw new DomainException("两次输入的新密码不一样");
                }
                account.resetByPhrase(user.getText(), phrase.getText(), pwd.getText());
                err.setStyle("-fx-text-fill:#1a7f37;-fx-font-size:12px;");
                err.setText("密码已重置，可以回去登录了");
            } catch (DomainException ex) {
                err.setStyle("-fx-text-fill:#c62828;-fx-font-size:12px;");
                err.setText(ex.getMessage());
            }
        });

        Button back = new Button("返回登录");
        back.setStyle("-fx-background-color:transparent;-fx-text-fill:#2f6fed;-fx-padding:0;");
        back.setOnAction(e -> root.getChildren().setAll(loginCard(account, ok, stage, root)));

        Region card = card("忘记密码",
                "用密保口令重置密码。密保口令也想不起来的话，只能删掉数据库重新开始",
                label("账号"), user,
                hint,
                label("密保口令"), phrase,
                label("新密码"), pwd,
                label("确认新密码"), pwd2,
                err, reset, back);
        return wrap(card);
    }

    // ================= 小工具 =================

    private static Region wrap(Region card) {
        StackPane pane = new StackPane(card);
        StackPane.setAlignment(card, Pos.CENTER);
        pane.setPadding(new Insets(24));
        return pane;
    }

    private static Region card(String title, String subtitle, javafx.scene.Node... rows) {
        Label t = new Label(title);
        t.setStyle("-fx-font-size:20px;-fx-font-weight:bold;-fx-text-fill:#1f2733;");
        Label s = new Label(subtitle);
        s.setStyle("-fx-font-size:12px;-fx-text-fill:#8a94a6;");
        s.setWrapText(true);
        VBox box = new VBox(10);
        box.getChildren().addAll(t, s);
        box.getChildren().add(gap(6));
        box.getChildren().addAll(rows);
        box.setPadding(new Insets(26));
        box.setMaxWidth(390);
        box.setStyle("-fx-background-color:white;-fx-background-radius:12;"
                + "-fx-effect: dropshadow(gaussian, rgba(20,40,80,0.14), 24, 0.1, 0, 8);");
        VBox.setVgrow(box, Priority.NEVER);
        return box;
    }

    private static Label label(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size:12px;-fx-text-fill:#4a5568;");
        return l;
    }

    private static Label errorLabel() {
        Label l = new Label();
        l.setStyle("-fx-text-fill:#c62828;-fx-font-size:12px;");
        l.setWrapText(true);
        l.setMinHeight(16);
        return l;
    }

    private static Region gap(double h) {
        Region r = new Region();
        r.setMinHeight(h);
        return r;
    }
}
