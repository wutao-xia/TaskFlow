package com.taskflow.core;

import java.util.List;

/** 领域数据载体，全部为不可变 record，与数据库行一一对应。 */
public final class Model {

    private Model() {
    }

    /**
     * 任务组。stage 现在完全由用户手工设置，
     * 取值来自字典 dict_item(kind='stage')，不再按下面任务自动推算。
     */
    public record Folder(
            long id,
            String name,
            String scheduledAt,
            String place,
            String requester,
            long projectId,
            String projectName,
            int taskCount,
            int openCount,
            String stage,
            String owner) {

        /** 兼容老调用点：没有负责人信息时按未指定处理。 */
        public Folder(long id, String name, String scheduledAt, String place, String requester,
                      long projectId, String projectName, int taskCount, int openCount, String stage) {
            this(id, name, scheduledAt, place, requester, projectId, projectName, taskCount,
                    openCount, stage, "");
        }
    }

    public record Task(
            long id,
            long folderId,
            String folderName,
            long projectId,
            String projectName,
            String title,
            String description,
            String status,
            String priority,
            String requester,
            String owner,
            String scheduledAt,
            String place,
            String planStart,
            String planEnd,
            String branchName,
            int reworkCount,
            int openIssues,
            boolean overdue,
            String createdAt,
            String updatedAt,
            String category) {
    }

    /** 可维护的字典项：项目 / 任务组状态 / 任务状态 / 优先级 / 类别 / 代码分支。 */
    public record DictItem(
            long id,
            String kind,
            String code,
            String name,
            String color,
            int sortNo,
            boolean archived,
            String createdAt) {
    }

    /**
     * 附件：任务组或任务上挂的文件。文件本体已复制到数据目录 attachments/ 下，
     * stored 是相对该目录的落盘文件名，fileName 是用户上传时的原文件名。
     */
    public record Attachment(
            long id,
            String ownerKind,
            long ownerId,
            String fileName,
            String stored,
            long size,
            String createdAt) {
    }

    /** 回收站里的已删除任务（只带列表需要的字段）。 */
    public record DeletedTask(
            long id,
            String title,
            String owner,
            String requester,
            String folderName,
            String deletedAt) {
    }
    public record StatusLog(            long id,
            String fromStatus,
            String toStatus,
            String action,
            String remark,
            String occurredAt) {
    }

    /**
     * 人员名单里的一条：负责人、发布人都从这里选，避免同一个名字写出七八种写法。
     * 除姓名外都是选填 —— 名单先用起来，部门/岗位/性别以后慢慢补也不挡录入。
     */
    public record Person(
            long id,
            String name,
            String department,
            String role,
            String gender,
            String phone,
            boolean active,
            int sortNo) {
    }

    /**
     * 个人中心里的账号资料。
     * remember=true 表示开启免密登录；但每 verifyDays 天必须重新输一次密码（强制复核）。
     */
    public record Profile(
            String username,
            String realName,
            String phone,
            String email,
            boolean remember,
            String verifiedAt,
            int verifyDays) {
    }

    public record Check(
            long id,
            long taskId,
            String title,
            boolean done,
            int sortNo,
            String createdAt) {
    }

    /** 单条任务的自定义提醒。firedAt 为空表示还没提醒过。 */
    public record Remind(
            long taskId,
            String remindAt,
            String note,
            String firedAt) {
    }

    /** 任务模板：字段 + 预置清单 + 计划完成偏移天数。 */
    public record Template(
            long id,
            String name,
            String title,
            String description,
            String priority,
            String category,
            String owner,
            String requester,
            int offsetDays,
            String checks,
            int sortNo) {
    }

    /** 保存下来的筛选视图：spec 为 key=value&key=value。 */
    public record FilterView(
            long id,
            String name,
            String spec,
            int sortNo) {
    }

    public record Round(            long id,
            long taskId,
            int roundNo,
            String submittedAt,
            String tester,
            String env,
            String result,
            String remark) {
    }

    public record Issue(
            long id,
            long taskId,
            long roundId,
            String title,
            String detail,
            String severity,
            String status,
            String reporter,
            int reopenCount,
            String foundAt) {
    }

    /** 一条测试问题的处理记录：谁把它从什么状态推到什么状态、为什么。 */
    public record IssueLog(
            long id,
            long issueId,
            String fromStatus,
            String toStatus,
            String remark,
            String occurredAt) {
    }

    public record Note(
            long id,
            long taskId,
            String title,
            String category,
            String symptom,
            String rootCause,
            String solution,
            int timeCostMin,
            String createdAt) {
    }

    public record Transition(
            String from,
            String action,
            String to,
            String label,
            boolean needRemark) {
    }

    /** 设置页维护用的完整流转规则：在状态机五元组之外带启用、排序与创建时间。 */
    public record TransitionRule(
            String fromStatus,
            String action,
            String toStatus,
            String label,
            boolean needRemark,
            boolean enabled,
            int sortNo,
            String createdAt) {
    }

    /** 看板上一列的数据 */
    public record Column(String status, String label, String color, List<Task> tasks) {
    }
}




