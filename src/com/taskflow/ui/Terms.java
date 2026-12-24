package com.taskflow.ui;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 界面术语：让这套台账不止能记“开发任务”。
 *
 * <p>把“任务 / 任务组 / 项目 / 状态 / 优先级 / 类别 / 分支 / 发布人 / 负责人 / 计划完成”
 * 这些天天挂在界面上的词做成可配置项，字段名和库结构不用动：
 * <ul>
 *   <li>做生产管理：任务→工单、任务组→产线、类别→工序、分支→工段；</li>
 *   <li>做项目实施：任务→事项、任务组→项目阶段、分支→模块；</li>
 *   <li>做行政台账：任务→事项、任务组→批次、类别→事项类型。</li>
 * </ul>
 * 术语只影响显示，不影响任何状态码和存储，所以随时能改回来。
 */
public final class Terms {

    /** 术语键 → 默认值（顺序也决定设置页里的排列顺序）。 */
    public static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("task", "任务");
        DEFAULTS.put("folder", "任务组");
        DEFAULTS.put("project", "项目");
        DEFAULTS.put("status", "状态");
        DEFAULTS.put("stage", "任务组状态");
        DEFAULTS.put("priority", "优先级");
        DEFAULTS.put("category", "类别");
        DEFAULTS.put("branch", "标签");
        DEFAULTS.put("requester", "发布人");
        DEFAULTS.put("owner", "负责人");
        DEFAULTS.put("plan", "计划完成");
    }

    private final UiPrefs prefs;

    private Terms(UiPrefs prefs) {
        this.prefs = prefs;
    }

    public static Terms of(UiPrefs prefs) {
        return new Terms(prefs);
    }

    public String task() {
        return get("task");
    }

    public String folder() {
        return get("folder");
    }

    public String project() {
        return get("project");
    }

    public String status() {
        return get("status");
    }

    public String stage() {
        return get("stage");
    }

    public String priority() {
        return get("priority");
    }

    public String category() {
        return get("category");
    }

    public String branch() {
        return get("branch");
    }

    public String requester() {
        return get("requester");
    }

    public String owner() {
        return get("owner");
    }

    public String plan() {
        return get("plan");
    }

    /** 取一项术语：没配过或配成空串都回落到默认值。 */
    public String get(String key) {
        String def = DEFAULTS.getOrDefault(key, key);
        if (prefs == null) {
            return def;
        }
        String v = prefs.get("term." + key, def);
        return v == null || v.isBlank() ? def : v;
    }

    /** 恢复全部默认：逐个删键，不留空值。 */
    public static void reset(UiPrefs prefs) {
        if (prefs == null) {
            return;
        }
        for (String key : DEFAULTS.keySet()) {
            prefs.put("term." + key, null);
        }
    }
}
