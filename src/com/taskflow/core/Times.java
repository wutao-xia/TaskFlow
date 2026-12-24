package com.taskflow.core;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** 时间统一用本地 ISO 秒级字符串存储，展示时再格式化。 */
public final class Times {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private Times() {
    }

    public static String now() {
        return LocalDateTime.now().format(ISO);
    }

    /** 解析库里存的 ISO 时间；格式不对就当没有（返回 null），由调用方决定怎么兜底。 */
    public static LocalDateTime parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim().replace(' ', 'T');
        try {
            return LocalDateTime.parse(s.length() >= 19 ? s.substring(0, 19) : s, ISO);
        } catch (Exception e) {
            return null;
        }
    }

    public static String display(String raw) {
        if (raw == null || raw.isBlank()) {
            return "-";
        }
        String s = raw.replace(' ', 'T');
        try {
            if (s.length() >= 16) {
                return LocalDateTime.parse(s.substring(0, Math.min(19, s.length()))).format(DISPLAY);
            }
            return raw;
        } catch (Exception e) {
            return raw.length() > 16 ? raw.substring(0, 16) : raw;
        }
    }

    /** 带年份的完整时间，回收站这类“可能跨年”的地方用。 */
    public static String fullDisplay(String raw) {
        if (raw == null || raw.isBlank()) {
            return "-";
        }
        String s = raw.replace(' ', 'T');
        try {
            if (s.length() >= 16) {
                return LocalDateTime.parse(s.substring(0, Math.min(19, s.length()))).format(FULL);
            }
            return raw;
        } catch (Exception e) {
            return raw.length() > 16 ? raw.substring(0, 16) : raw;
        }
    }
}
