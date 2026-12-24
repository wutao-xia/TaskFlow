package com.taskflow.update;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 覆盖安装。
 *
 * <p>Windows 上正在运行的 exe 以及被进程加载的 runtime DLL 都锁着，自己替换自己做不到，
 * 所以真正的替换交给一个外部脚本：它等本进程彻底退出 → 解压新包 → 把旧目录改名腾位 →
 * 把新目录改名顶上去 → 重新启动。目录整体改名对快捷方式透明（快捷方式始终指向
 * {@code ...\TaskFlow\TaskFlow.exe}），不需要重建快捷方式，也不会出现新旧文件混在一起。
 *
 * <p>换目录失败会把旧目录改回去，不会留下一个空壳。
 */
public final class Updater {

    /** 应用根目录（TaskFlow.exe 所在目录）；不是 jpackage 形态返回 null。 */
    public static Path appDir() {
        String p = System.getProperty("jpackage.app-path");
        if (p == null || p.isBlank()) {
            return null;
        }
        Path exe = Path.of(p);
        return exe.getParent();
    }

    /** 目录能不能改（改名需要父目录可写）。装在 Program Files 且没提权时这里是 false。 */
    public static boolean canWrite(Path appDir) {
        if (appDir == null) {
            return false;
        }
        Path probe = null;
        try {
            probe = Files.createTempFile(appDir.getParent(), "tf-probe-", ".tmp");
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (probe != null) {
                try {
                    Files.deleteIfExists(probe);
                } catch (Exception ignore) {
                    // 删不掉也不影响判断
                }
            }
        }
    }

    /**
     * 更新前把数据库备一份，放到数据目录的 backup 下。失败不抛：备份不了不该拦住更新，
     * 但调用方要知道它可能没成。
     */
    public static Path backupDb(Path dataDir, String newVersion) {
        if (dataDir == null) {
            return null;
        }
        Path db = dataDir.resolve("taskflow.db");
        if (!Files.isRegularFile(db)) {
            return null;
        }
        try {
            Path dir = dataDir.resolve("backup");
            Files.createDirectories(dir);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            Path dst = dir.resolve("taskflow-pre-" + newVersion + "-" + stamp + ".db");
            Files.copy(db, dst, StandardCopyOption.REPLACE_EXISTING);
            pruneBackups(dir, 20);
            return dst;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 只保留最近 N 份「更新前自动备份」。
     *
     * <p>每次自动更新都会新增一份 180KB 左右的库，一年下来几十份，用户既不会删也不会用上
     * 那么老的。只动 {@code taskflow-pre-*} 这一种文件，用户自己做的备份一律不碰。
     */
    private static void pruneBackups(Path dir, int keep) {
        try (var s = Files.list(dir)) {
            var olds = s.filter(p -> {
                        String n = p.getFileName().toString();
                        return n.startsWith("taskflow-pre-") && n.endsWith(".db");
                    })
                    .sorted(java.util.Comparator.comparing(
                            (Path p) -> p.getFileName().toString()).reversed())
                    .toList();
            for (int i = keep; i < olds.size(); i++) {
                try {
                    Files.deleteIfExists(olds.get(i));
                } catch (Exception ignore) {
                    // 删不掉就留着，不占多少地方
                }
            }
        } catch (Exception ignore) {
            // 清理失败不影响备份本身
        }
    }

    /**
     * 生成并启动替换脚本，然后调用方应立刻退出进程（脚本在等它消失）。
     * 用 wscript 以隐藏窗口方式拉起，避免弹黑框。
     *
     * @param oldVersion 当前版本号，仅用于回滚提示里告诉用户"退回到哪一版"
     */
    public static void applyAndRestart(Path appDir, Path zip, String oldVersion) throws IOException {
        if (appDir == null || !Files.isDirectory(appDir)) {
            throw new IOException("拿不到程序目录，无法自动覆盖安装");
        }
        if (!Files.isRegularFile(zip)) {
            throw new IOException("更新包不见了：" + zip);
        }
        Path bat = Files.createTempFile("taskflow-apply-", ".bat");
        Files.writeString(bat, APPLY_BAT, StandardCharsets.UTF_8);

        Path vbs = Files.createTempFile("taskflow-apply-", ".vbs");
        String q = "\"";
        // 注意别写成 cmd /c "x.bat" "arg"：cmd 会把首尾引号当外层引号剥掉，
        // 路径里有空格就断成两截（这个坑很隐蔽——手工在控制台里试却是好的）。
        // 直接让 Shell 运行 .bat，参数按标准命令行解析，引号不会被二次加工。
        String script = "Set sh = CreateObject(" + q + "WScript.Shell" + q + ")\r\n"
                + "q = Chr(34)\r\n"
                + "cmd = q & " + q + bat + q + " & q & " + q + " " + q
                + " & q & " + q + appDir + q + " & q & " + q + " " + q
                + " & q & " + q + zip + q + " & q & " + q + " " + q
                + " & q & " + q + (oldVersion == null ? "" : oldVersion) + q + " & q\r\n"
                + "sh.Run cmd, 0, False\r\n";
        Files.writeString(vbs, script, StandardCharsets.UTF_8);
        log("apply start: app=" + appDir + " zip=" + zip + " from=" + oldVersion);
        log("apply vbs: " + vbs);

        try {
            Process p = new ProcessBuilder("wscript.exe", vbs.toString()).start();
            log("apply: wscript pid=" + p.pid());
        } catch (Exception e) {
            log("apply: cannot start wscript: " + e);
            throw new IOException("无法启动替换脚本：" + e.getMessage(), e);
        }
    }

    /** 更新流程的流水账，和 UpdateUI 写在同一个文件里。 */
    private static void log(String msg) {
        try {
            Path dir = UpdateState.stateDir();
            Files.createDirectories(dir);
            String line = LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                    + "  " + msg + System.lineSeparator();
            Files.writeString(dir.resolve("update.log"), line, StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignore) {
            // 日志写不了不能影响更新
        }
    }

    /** 启动时清场：上次更新留下的中间目录、残留的临时包和脚本。 */
    public static void cleanup(Path appDir) {
        if (appDir != null) {
            // 只清 _new（解压到一半的残件）。_old 不在这里删 —— 它要留到
            // BootGuard.markBooted 确认这版真能起来之后才回收，删早了就没法回滚。
            String base = appDir.getFileName().toString();
            deleteTree(appDir.resolveSibling(base + "_new"));
        }
        try (var s = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            s.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith("taskflow-update-") || n.startsWith("taskflow-apply-");
            }).forEach(Updater::deleteTree);
        } catch (Exception ignore) {
            // 临时目录不可枚举就算了，不影响主流程
        }
    }

    /** 新版确认启动成功后，回收上一版目录（替换脚本也会删，这里兜住脚本被杀掉的情况）。 */
    public static void dropPreviousCopy() {
        Path appDir = appDir();
        if (appDir == null) {
            return;
        }
        String base = appDir.getFileName().toString();
        deleteTree(appDir.resolveSibling(base + "_old"));
        deleteTree(appDir.resolveSibling(base + "_new"));
    }

    private static void deleteTree(Path p) {
        try {
            if (Files.isDirectory(p)) {
                try (var s = Files.walk(p)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(x -> {
                        try {
                            Files.deleteIfExists(x);
                        } catch (Exception ignore) {
                            // 被占用就留着，下次启动再清
                        }
                    });
                }
            } else {
                Files.deleteIfExists(p);
            }
        } catch (Exception ignore) {
            // 同上
        }
    }

    /**
     * 替换脚本。参数：1=应用目录 2=新包 zip 3=当前（旧）版本号（只用于回滚提示）。
     * 只写英文：cmd 的代码页在中文系统上是 936，脚本里写中文会乱码。
     *
     * <p>关键一段是最后的等待：新版本起来后会写 booted.properties（BootGuard），
     * 一分钟内没等到就认定它起不来，删掉坏目录、把 _old 换回去、再启动旧版并留一张字条。
     * 这一步是整个自动更新里唯一能救命的环节，不要图省事删掉。
     */
    private static final String APPLY_BAT = """
            @echo off
            setlocal enabledelayedexpansion
            set "APP=%~1"
            set "ZIP=%~2"
            set "OLDVER=%~3"
            set "NEW=%APP%_new"
            set "OLD=%APP%_old"
            set "SD=%LOCALAPPDATA%\\TaskFlow"
            set "BOOT=%SD%\\booted.properties"
            set "RBFLAG=%SD%\\rollback.flag"

            rem --- wait for the running instance to disappear (max ~2min) ---
            set /a W=0
            :wait
            tasklist /FI "IMAGENAME eq TaskFlow.exe" 2>nul | findstr /I /C:"TaskFlow.exe" >nul
            if not errorlevel 1 (
              set /a W+=1
              if !W! GEQ 120 goto fail
              ping -n 2 127.0.0.1 >nul
              goto wait
            )

            rem --- unpack beside the app dir, then verify ---
            if exist "%NEW%" rd /s /q "%NEW%"
            mkdir "%NEW%" || goto fail
            tar -xf "%ZIP%" -C "%NEW%" || goto fail
            if not exist "%NEW%\\TaskFlow.exe" goto fail

            rem --- rename needs the parent writable; retry a bit for lingering handles ---
            if exist "%OLD%" rd /s /q "%OLD%"
            set /a T=0
            :movetry
            move "%APP%" "%OLD%" 2>nul && goto moved
            set /a T+=1
            if !T! GEQ 15 goto fail
            ping -n 2 127.0.0.1 >nul
            goto movetry
            :moved

            move "%NEW%" "%APP%" || goto restore

            rem --- clear the boot stamp, then start the new build ---
            if not exist "%SD%" mkdir "%SD%"
            del /q "%BOOT%" >nul 2>nul
            del /q "%RBFLAG%" >nul 2>nul
            start "" "%APP%\\TaskFlow.exe"

            rem --- wait up to ~60s for the new build to report "window is up" ---
            set /a S=0
            :waitboot
            if exist "%BOOT%" goto ok
            set /a S+=1
            if !S! GEQ 60 goto rollback
            ping -n 2 127.0.0.1 >nul
            goto waitboot

            :ok
            rd /s /q "%OLD%" >nul 2>nul
            del /q "%ZIP%" >nul 2>nul
            exit /b 0

            rem --- new build never came up: put the old one back ---
            :rollback
            if not exist "%OLD%" goto ok
            taskkill /F /IM TaskFlow.exe >nul 2>nul
            ping -n 3 127.0.0.1 >nul
            if exist "%APP%" rd /s /q "%APP%"
            move "%OLD%" "%APP%" || exit /b 3
            echo %OLDVER%>"%RBFLAG%"
            start "" "%APP%\\TaskFlow.exe"
            del /q "%ZIP%" >nul 2>nul
            exit /b 2

            :restore
            if exist "%OLD%" if not exist "%APP%" move "%OLD%" "%APP%"
            goto fail

            :fail
            if exist "%NEW%" rd /s /q "%NEW%" >nul 2>nul
            del /q "%ZIP%" >nul 2>nul
            exit /b 1
            """;
}
