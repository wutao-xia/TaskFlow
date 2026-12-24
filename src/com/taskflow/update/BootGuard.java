package com.taskflow.update;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 启动自愈：新版装完能不能起来，由外部脚本盯着。
 *
 * <p>为什么需要它：jpackage 的 app-image 里 runtime 是 jlink 裁剪过的。如果某一版用到了
 * 没被 {@code --add-modules} 收进去的 JDK 模块（比如新增了 java.net.http、java.sql 之外的模块），
 * 或者数据迁移把库写坏，新版会在启动早期直接抛错退出 —— 用户桌面上就剩一个打不开的 exe，
 * 而旧目录已经被替换掉。这类事故一次就能把用户全赶走，所以必须自动退回去。
 *
 * <p>约定：替换脚本在把新目录顶上去、重启之前，先删掉 {@code booted.properties}；
 * 新版本走到主窗口显示后由 {@link #markBooted} 写下这个文件。脚本等一分钟还没等到，
 * 就认定"没起来"，把旧目录换回来并重启，同时写 {@code rollback.flag}，由下次启动说明给用户。
 */
public final class BootGuard {

    private static final String BOOTED = "booted.properties";
    private static final String ROLLBACK_FLAG = "rollback.flag";

    private BootGuard() {
    }

    /** 主窗口已经显示出来了 —— 告诉替换脚本"这版能跑"。顺带回收上一版目录。 */
    public static void markBooted(String version) {
        Path dir = UpdateState.stateDir();
        try {
            Files.createDirectories(dir);
            String text = "version=" + (version == null ? "" : version) + System.lineSeparator()
                    + "time=" + LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                    + System.lineSeparator();
            Files.writeString(dir.resolve(BOOTED), text, StandardCharsets.UTF_8);
        } catch (Exception ignore) {
            // 写不了最多让脚本误判一次，脚本侧还有"旧目录不存在就不回滚"的兜底
        }
        // 能起来了，上一版留着的目录就可以删了（删不掉下次启动再清）
        Updater.dropPreviousCopy();
        // 这一版既然能跑，以前因为"装不上"被拉黑的更低版本就不必再挡着了
        UpdateState.clearSkipIfBelow(version);
    }

    /**
     * 上次更新是否被脚本判定为"起不来"并退回了旧版本。
     * 返回被退回前的旧版本号（可能是空串），没有回滚过返回 null。读一次就清掉，只提示一次。
     */
    public static String takeRollbackNotice() {
        Path f = UpdateState.stateDir().resolve(ROLLBACK_FLAG);
        if (!Files.isRegularFile(f)) {
            return null;
        }
        String v = "";
        try {
            v = Files.readString(f, StandardCharsets.UTF_8).trim();
        } catch (Exception ignore) {
            // 读不出来也照样算"回滚过"
        }
        try {
            Files.deleteIfExists(f);
        } catch (Exception ignore) {
            // 删不掉会导致下次重复提示一次，不是大事
        }
        return v;
    }
}
