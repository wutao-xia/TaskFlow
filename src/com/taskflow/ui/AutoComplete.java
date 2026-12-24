package com.taskflow.ui;

import javafx.application.Platform;
import javafx.geometry.Side;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.List;
import java.util.function.Supplier;

/**
 * 单行输入框的历史值自动补全。
 * 不把 TextField 换成可编辑 ComboBox（那会改变取值/焦点/回车查询等既有行为），
 * 只在输入时弹一个轻量 ContextMenu，点击或回车填入，数据源由调用方提供（通常是 DISTINCT 历史）。
 */
public final class AutoComplete {

    private static final int MAX_ROWS = 12;

    private AutoComplete() {
    }

    public static void attach(TextField field, Supplier<List<String>> source) {
        if (field == null || source == null) {
            return;
        }
        ContextMenu popup = new ContextMenu();
        popup.setAutoHide(true);

        Runnable update = () -> {
            String current = field.getText() == null ? "" : field.getText().trim();
            String key = current.toLowerCase();
            List<String> all;
            try {
                all = source.get();
            } catch (Exception e) {
                all = List.of();
            }
            List<String> matches = all.stream()
                    .filter(v -> v != null && !v.isBlank())
                    .distinct()
                    .filter(v -> key.isEmpty() || v.toLowerCase().contains(key))
                    .limit(MAX_ROWS)
                    .toList();

            // 唯一候选且与输入完全一致时没有选择意义，不弹
            if (matches.isEmpty()
                    || (matches.size() == 1 && matches.get(0).equals(current))) {
                popup.hide();
                return;
            }
            popup.getItems().clear();
            for (String value : matches) {
                MenuItem item = new MenuItem(value);
                item.setOnAction(e -> {
                    field.setText(value);
                    popup.hide();
                    field.requestFocus();
                    field.end();
                });
                popup.getItems().add(item);
            }
            if (!popup.isShowing() && field.isFocused()) {
                popup.show(field, Side.BOTTOM, 0, 2);
            }
        };

        field.textProperty().addListener((o, a, b) -> update.run());
        field.focusedProperty().addListener((o, was, focused) -> {
            if (focused) {
                update.run();
            } else {
                // 延迟隐藏，给鼠标点击菜单项留出触发时间
                Platform.runLater(() -> {
                    if (!popup.isShowing() || field.isFocused()) {
                        return;
                    }
                    var timer = new javafx.animation.PauseTransition(javafx.util.Duration.millis(160));
                    timer.setOnFinished(e -> {
                        if (!field.isFocused()) {
                            popup.hide();
                        }
                    });
                    timer.play();
                });
            }
        });

        // 候选展开时回车优先填入第一项，并吞掉事件，避免同时触发“查询”
        field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE && popup.isShowing()) {
                popup.hide();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER && popup.isShowing()
                    && !popup.getItems().isEmpty()) {
                String value = popup.getItems().get(0).getText();
                field.setText(value);
                popup.hide();
                e.consume();
            }
        });
    }
}
