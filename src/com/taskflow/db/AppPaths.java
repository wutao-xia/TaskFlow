package com.taskflow.db;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 数据目录。默认 %USERPROFILE%\Documents\TaskFlow，可用 -Dtaskflow.data.dir 覆盖（测试/便携模式）。
 * 注意：绝不能用 AppContext.BaseDirectory 类似的"程序所在目录"，
 * 那会随安装位置/临时解压目录变化，导致数据"凭空消失"。
 */
public final class AppPaths {

    private final Path root;

    public AppPaths() {
        String override = System.getProperty("taskflow.data.dir");
        if (override != null && !override.isBlank()) {
            root = Path.of(override);
        } else {
            // 「工作区」：设置里切到另一个数据目录后，这里记着上次选的那个。
            // 记在用户配置目录而不是数据目录里，否则换目录时指针会跟着一起搬走。
            String saved = savedWorkspace();
            root = saved.isEmpty()
                    ? Path.of(System.getProperty("user.home"), "Documents", "TaskFlow")
                    : Path.of(saved);
        }
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建数据目录: " + root, e);
        }
        // attachments 和 backups 不在启动时预建：
        // 它们各自在真正用到时按需创建（TaskService.attachmentsDir / backupDir），
        // 启动就预建会让「数据目录可读但不可写」这种情况直接起不来；
        // 而且历史上这里建的 "backup" 目录根本没人用（真正用的是 backups）。
    }

    /** 记录「当前工作区」的小文件位置（不放在数据目录里）。 */
    public static Path pointerFile() {
        String base = System.getenv("LOCALAPPDATA");
        Path dir = (base == null || base.isBlank())
                ? Path.of(System.getProperty("user.home"), ".taskflow")
                : Path.of(base, "TaskFlow");
        return dir.resolve("active-workspace.txt");
    }

    /** 上次选的工作区；没设过或读不出来就返回空串。 */
    public static String savedWorkspace() {
        try {
            Path p = pointerFile();
            if (!Files.isRegularFile(p)) {
                return "";
            }
            String s = Files.readString(p).trim();
            return s;
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** 记住工作区目录；写入失败返回 false（切不了就维持原样，不能把程序搞崩）。 */
    public static boolean saveWorkspace(String dir) {
        if (dir == null || dir.isBlank()) {
            return false;
        }
        try {
            Path p = pointerFile();
            Files.createDirectories(p.getParent());
            Files.writeString(p, dir.trim());
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** 是否被 -Dtaskflow.data.dir 强制指定（这种模式下不允许在界面里切工作区）。 */
    public static boolean overridden() {
        String o = System.getProperty("taskflow.data.dir");
        return o != null && !o.isBlank();
    }

    public Path root() {
        return root;
    }

    public Path dbFile() {
        return root.resolve("taskflow.db");
    }

    public Path attachmentsDir() {
        return root.resolve("attachments");
    }

    public Path backupDir() {
        return root.resolve("backup");
    }
}
