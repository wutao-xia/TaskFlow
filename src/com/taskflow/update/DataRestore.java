package com.taskflow.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 更新后的数据衔接。
 *
 * <p>背景：数据库放在数据目录（默认「文档\TaskFlow」），跟程序目录是分开的，
 * 覆盖安装本身碰不到它。但「碰不到」不等于「一定没事」——更新途中断电、杀进程、
 * 新版本第一次开库时迁移失败，都可能让用户看到一片空白然后以为数据丢了。
 *
 * <p>所以流程是这样：装之前记下备份位置（{@link UpdateState#markPendingRestore}），
 * 新版本第一次启动、**在打开数据库之前**走一遍 {@link #applyIfPending}：
 * <ul>
 *   <li>库还在、能通过 quick_check —— 数据本来就是好的，不动它，只把标记清掉；</li>
 *   <li>库没了 / 是 0 字节 / 自检不通过 —— 把坏的改名留证（不删），再把更新前那份备份拷回来。</li>
 * </ul>
 *
 * <p>为什么不是"一律覆盖"：用户可能在更新后已经用了几天（安装包留着、点了稍后），
 * 这时再拿几天前的备份盖回去，等于把新数据抹了。先验再补，才是能长期留着的做法。
 */
public final class DataRestore {

    public enum Outcome {
        /** 这次启动跟更新无关。 */
        NONE,
        /** 有更新标记，库是好的，没动数据。 */
        INTACT,
        /** 库有问题，已经从备份恢复。 */
        RESTORED,
        /** 恢复没做成，原因写在 detail 里。 */
        FAILED
    }

    public record Result(Outcome outcome, Path backup, String detail) {
        public boolean restored() {
            return outcome == Outcome.RESTORED;
        }

        public boolean failed() {
            return outcome == Outcome.FAILED;
        }
    }

    private DataRestore() {
    }

    /** 新版本第一次启动时调用，必须在打开数据库之前。 */
    public static Result applyIfPending(Path dataDir) {
        String pending = UpdateState.pendingBackup();
        if (pending == null || pending.isBlank()) {
            return new Result(Outcome.NONE, null, "");
        }
        Path backup = Path.of(pending);
        String version = UpdateState.pendingVersion();
        log("restore: pending backup=" + backup + " version=" + version);

        if (!Files.isRegularFile(backup)) {
            UpdateState.clearPendingRestore();
            log("restore: backup file missing, skipped");
            return new Result(Outcome.FAILED, backup, "更新前的备份文件已经不在了");
        }
        if (dataDir == null) {
            UpdateState.clearPendingRestore();
            return new Result(Outcome.FAILED, backup, "拿不到数据目录");
        }

        Path db = dataDir.resolve("taskflow.db");
        String problem = null;
        try {
            if (!Files.exists(db)) {
                problem = "更新后没有找到数据库文件";
            } else if (Files.size(db) == 0) {
                problem = "更新后的数据库是空文件";
            } else if (!quickCheck(db)) {
                problem = "更新后的数据库自检不通过";
            }
        } catch (Exception e) {
            problem = "检查数据库时出错：" + e.getMessage();
        }

        if (problem == null) {
            UpdateState.clearPendingRestore();
            if (version != null && !version.isBlank()) {
                UpdateState.setUpdatedTo(version);
            }
            log("restore: db ok, nothing to do");
            return new Result(Outcome.INTACT, backup, "数据完好");
        }

        try {
            Files.createDirectories(dataDir);
            // 坏的那个不删，改个名留着——用户可能还想用工具抢救里面剩下的行
            if (Files.exists(db)) {
                String stamp = LocalDateTime.now()
                        .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
                Path broken = dataDir.resolve("taskflow.db.broken-" + stamp);
                Files.move(db, broken, StandardCopyOption.REPLACE_EXISTING);
                log("restore: moved broken db to " + broken);
            }
            Files.copy(backup, db, StandardCopyOption.REPLACE_EXISTING);
            UpdateState.clearPendingRestore();
            if (version != null && !version.isBlank()) {
                UpdateState.setUpdatedTo(version);
            }
            log("restore: restored from backup (" + problem + ")");
            return new Result(Outcome.RESTORED, backup, problem);
        } catch (Exception e) {
            UpdateState.clearPendingRestore();
            log("restore: failed " + e);
            return new Result(Outcome.FAILED, backup, "恢复失败：" + e.getMessage());
        }
    }

    /** SQLite 自带的完整性检查，比"文件存在"可靠得多（半截写入的库文件看着也在）。 */
    private static boolean quickCheck(Path db) {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("PRAGMA quick_check")) {
            return rs.next() && "ok".equalsIgnoreCase(String.valueOf(rs.getString(1)).trim());
        } catch (Exception e) {
            return false;
        }
    }

    private static void log(String msg) {
        try {
            Path dir = UpdateState.stateDir();
            Files.createDirectories(dir);
            String line = LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                    + "  " + msg + System.lineSeparator();
            Files.writeString(dir.resolve("update.log"), line, java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignore) {
            // 日志写不了不影响恢复判断
        }
    }
}
