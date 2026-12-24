package com.taskflow;

/**
 * 普通入口类。
 * 直接以继承了 Application 的 Main 作为主类启动时，JDK 启动器会检查 javafx.graphics 模块，
 * 在 classpath 模式下会报"缺少 JavaFX 运行时组件"。经由本类间接启动即可绕过。
 * 打包（jpackage）时 --main-class 必须指向本类。
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) {
        // 最早安装：javaw 无控制台，未捕获异常要落日志并弹窗，否则表现为“点了没反应”
        try {
            Errors.install();
        } catch (Throwable ignored) {
            // 异常处理器自身失败不能挡住启动
        }
        Main.main(args);
    }
}
