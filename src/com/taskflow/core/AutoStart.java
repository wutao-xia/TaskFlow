package com.taskflow.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Windows 开机自启：只写当前用户的 Run 键，不碰系统级启动项，也不需要管理员权限。
 *
 * <p>命令优先用打包好的 exe；没有 exe 就用当前 java.home 下的 javaw + build/classes + lib/*，
 * 这样从源码目录直接跑的人也能用。
 */
public final class AutoStart {

    private static final String RUN_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    private static final String VALUE_NAME = "TaskFlow";

    private AutoStart() {
    }

    public static boolean supported() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    /** 注册表里现在有没有这一项。判不出来就返回 false，宁可显示成“未开启”。 */
    public static boolean enabled() {
        if (!supported()) {
            return false;
        }
        try {
            Process p = new ProcessBuilder("reg", "query", RUN_KEY, "/v", VALUE_NAME)
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    /** 开机要执行的命令行（含引号处理），界面上也显示这一串，免得用户不知道开了什么。 */
    public static String command() {
        String exe = packagedExe();
        if (exe != null) {
            return quote(exe);
        }
        String javaw = Path.of(System.getProperty("java.home", ""), "bin", "javaw.exe").toString();
        if (!Files.isRegularFile(Path.of(javaw))) {
            javaw = Path.of(System.getProperty("java.home", ""), "bin", "java.exe").toString();
        }
        String cp = classpath();
        return quote(javaw) + " -Dfile.encoding=UTF-8 -cp \"" + cp + "\" com.taskflow.Launcher";
    }

    /** 开启/关闭自启，返回是否成功。 */
    public static boolean set(boolean on) {
        if (!supported()) {
            return false;
        }
        try {
            Process p;
            if (on) {
                p = new ProcessBuilder("reg", "add", RUN_KEY, "/v", VALUE_NAME, "/t", "REG_SZ",
                        "/d", command(), "/f").redirectErrorStream(true).start();
            } else {
                p = new ProcessBuilder("reg", "delete", RUN_KEY, "/v", VALUE_NAME, "/f")
                        .redirectErrorStream(true).start();
            }
            p.getInputStream().readAllBytes();
            int code = p.waitFor();
            // delete 时“本来就没有”也返回非 0，这种按成功算
            return code == 0 || (!on && !enabled());
        } catch (IOException | InterruptedException ex) {
            return false;
        }
    }

    private static String packagedExe() {
        try {
            Path dir = Path.of(AutoStart.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            // build/classes → build → 工程根
            Path root = dir;
            for (int i = 0; i < 3 && root != null; i++) {
                root = root.getParent();
            }
            if (root != null) {
                for (String name : new String[]{"TaskFlow.exe", "dist\\TaskFlow.exe", "app\\TaskFlow.exe"}) {
                    Path p = root.resolve(name);
                    if (Files.isRegularFile(p)) {
                        return p.toAbsolutePath().toString();
                    }
                }
            }
        } catch (Exception ignored) {
            // 取不到就用 javaw 方案
        }
        return null;
    }

    private static String classpath() {
        try {
            Path classes = Path.of(AutoStart.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI()).toAbsolutePath();
            // classes = <工程根>\build\classes，lib 在工程根下，不能取 classes 的父目录
            Path root = classes.getParent() == null ? null : classes.getParent().getParent();
            Path lib = (root == null ? classes : root).resolve("lib");
            return classes + ";" + lib + "\\*";
        } catch (Exception ex) {
            return "classes;lib\\*";
        }
    }

    private static String quote(String s) {
        return "\"" + s + "\"";
    }
}
