package com.taskflow.core;

import java.util.List;

/** 状态常量与展示元数据。状态字符串与 status_transition 表、task.status 的 CHECK 约束保持一致。 */
public final class Statuses {

    public static final String TODO = "TODO";
    public static final String DEV = "DEV";
    public static final String SELF_TEST = "SELF_TEST";
    public static final String WAIT_SUBMIT = "WAIT_SUBMIT";
    public static final String TESTING = "TESTING";
    public static final String FIXING = "FIXING";
    public static final String WAIT_ACCEPT = "WAIT_ACCEPT";
    public static final String DONE = "DONE";
    public static final String BLOCKED = "BLOCKED";
    public static final String CANCELED = "CANCELED";

    public static final List<String> BOARD = List.of(
            TODO, DEV, SELF_TEST, WAIT_SUBMIT, TESTING, FIXING, WAIT_ACCEPT, DONE);

    private Statuses() {
    }

    /**
     * 主流程上的顺序：数越大越靠后。FIXING 与 TESTING 同号，因为“修复完成转回测试”
     * 是同一环节内的循环，不该算回退；BLOCKED / CANCELED 不在主流程上，返回 -1。
     *
     * <p>报表要按“向前 / 回退”区分，就得有这么一把尺子，否则只能把任何状态变化
     * 一律当推进（回退也会被算成干活）。
     */
    public static int rank(String s) {
        if (s == null) return -1;
        switch (s) {
            case TODO: return 0;
            case DEV: return 1;
            case SELF_TEST: return 2;
            case WAIT_SUBMIT: return 3;
            case TESTING: return 4;
            case FIXING: return 4;
            case WAIT_ACCEPT: return 6;
            case DONE: return 7;
            default: return -1;
        }
    }

    /** 这次状态变化算不算“往回退”：两端都在主流程上，且终点比起点更靠前。 */
    public static boolean isBackward(String from, String to) {
        int a = rank(from);
        int b = rank(to);
        return a >= 0 && b >= 0 && b < a;
    }

    /**
     * 界面上的「打回」：真正回退，或同一环节内的倒退（测试中 → 修复中）。
     *
     * <p>为什么不直接用 {@link #isBackward}：它把 TESTING 和 FIXING 算作同一档
     * （报表里「修复完成再提测」不算回退，这个设计是对的），于是
     * 「测试不通过 → 修复中」在它眼里也不是回退，按钮会着成推进色 —— 那才是要出事的地方。
     * 同档之间谁前谁后光看 rank 分不出来，所以这里借 needRemark 判定：
     * 同环节内需要填原因的必是打回（测试不通过），不需要的必是往前（修复完成再提测）。
     */
    public static boolean isSetback(String from, String to, boolean needRemark) {
        if (isBackward(from, to)) {
            return true;
        }
        int a = rank(from);
        int b = rank(to);
        return a >= 0 && a == b && !from.equals(to) && needRemark;
    }

    /**
     * 状态的中性说法。
     *
     * <p>这套码值（DEV / SELF_TEST / TESTING…）是按软件研发流程定的，但台账本身是通用的：
     * 装修、生产、行政都用「谁在办、办完没有、交给谁确认」这三件事。
     * 所以码值一个都不动（动了就是改表 + 毁历史），只把显示名换成任何行业都读得懂的词。
     * 想改回研发口径，设置 ▸ 任务状态 里改名字就行。
     */
    public static String label(String s) {
        if (s == null) return "-";
        switch (s) {
            case TODO: return "待开始";
            case DEV: return "进行中";
            case SELF_TEST: return "自查中";
            case WAIT_SUBMIT: return "待提交";
            case TESTING: return "检查中";
            case FIXING: return "返工中";
            case WAIT_ACCEPT: return "待确认";
            case DONE: return "已完成";
            case BLOCKED: return "阻塞";
            case CANCELED: return "已取消";
            default: return s;
        }
    }

    public static String color(String s) {
        if (s == null) return "#9aa3af";
        switch (s) {
            case TODO: return "#9aa3af";
            case DEV: return "#4b6bff";
            case SELF_TEST: return "#7c5cff";
            case WAIT_SUBMIT: return "#f59e0b";
            case TESTING: return "#0ea5e9";
            case FIXING: return "#e5484d";
            case WAIT_ACCEPT: return "#14b8a6";
            case DONE: return "#22a06b";
            case BLOCKED: return "#6b7280";
            case CANCELED: return "#c0c4cc";
            default: return "#9aa3af";
        }
    }

    /** 任务组的阶段：由下面任务的状态自动推导，不手工设置。 */
    public static final List<String> FOLDER_STAGES = List.of("NEW", "DOING", "TESTING", "DONE");

    public static String folderStageLabel(String s) {
        if (s == null) return "-";
        switch (s) {
            case "NEW": return "未开始";
            case "DOING": return "进行中";
            case "TESTING": return "检查中";
            case "DONE": return "已完成";
            default: return s;
        }
    }

    public static String folderStageColor(String s) {
        if (s == null) return "#9aa3af";
        switch (s) {
            case "NEW": return "#8b95a5";
            case "DOING": return "#2f6fed";
            case "TESTING": return "#d97706";
            case "DONE": return "#16a34a";
            default: return "#9aa3af";
        }
    }

    public static String severityLabel(String s) {
        if (s == null) return "-";
        switch (s) {
            case "BLOCKER": return "阻塞";
            case "CRITICAL": return "严重";
            case "MAJOR": return "重要";
            case "MINOR": return "一般";
            case "SUGGEST": return "建议";
            default: return s;
        }
    }

    public static String severityColor(String s) {
        if (s == null) return "#9aa3af";
        switch (s) {
            case "BLOCKER": return "#b42318";
            case "CRITICAL": return "#e5484d";
            case "MAJOR": return "#f59e0b";
            case "MINOR": return "#0ea5e9";
            case "SUGGEST": return "#8b95a5";
            default: return "#9aa3af";
        }
    }

    public static String issueStatusLabel(String s) {
        if (s == null) return "-";
        switch (s) {
            case "OPEN": return "待处理";
            case "FIXING": return "处理中";
            case "FIXED": return "已处理";
            case "WAIT_RETEST": return "待复查";
            case "CLOSED": return "已关闭";
            case "REOPENED": return "重新打开";
            case "WONTFIX": return "不处理";
            default: return s;
        }
    }
}




