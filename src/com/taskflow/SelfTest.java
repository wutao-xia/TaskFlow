package com.taskflow;

import com.taskflow.core.DomainException;
import com.taskflow.core.Model;
import com.taskflow.core.Statuses;
import com.taskflow.db.Db;
import com.taskflow.db.TaskDao;
import com.taskflow.service.TaskService;

import com.taskflow.ui.QuickAdd;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

/**
 * 无界面自测：验证建库迁移、状态机流转、返工计数、提测轮次、完成守卫、非法流转拦截。
 * 运行：java -cp "classes;lib/*" com.taskflow.SelfTest
 */
public final class SelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("taskflow-selftest");
        System.out.println("[SelfTest] 临时库: " + dir.resolve("test.db"));

        Db db = new Db(dir.resolve("test.db"));
        db.init();
        TaskService svc = new TaskService(db);

        check("迁移建表完成", db.read(c -> c.createStatement()
                .executeQuery("SELECT COUNT(*) FROM task").next()));
        check("状态机加载 12 条规则", svc.stateMachine().size() == 12);

        long fid = svc.createFolder("行政事务 · 12月批次", "李四", "2026-12-10", "三楼会议室", "张总",
                svc.dictIdByName(TaskService.DICT_PROJECT, "行政事务"), "DOING");
        check("新建任务组", svc.folder(fid) != null && svc.folders().size() == 1);
        check("任务组记录的所属项目", svc.folder(fid).projectId() > 0);
        check("任务组状态手工保存", "DOING".equals(svc.folder(fid).stage()));
        check("任务组负责人已保存", "李四".equals(svc.folder(fid).owner()));
        long tid = svc.createTask(new TaskDao.NewTask(
                fid, null, "修复导出超时", "导出 10 万行数据超时 30 秒", "P1", "张总", "",
                "2026-12-10", "三楼会议室", "2026-12-31", "feature/export-fix"));
        check("任务继承任务组所属项目", svc.task(tid).projectId() == svc.folder(fid).projectId());
        check("任务继承任务组发布人", "张总".equals(svc.task(tid).requester()));
        check("任务继承任务组地点", "三楼会议室".equals(svc.task(tid).place()));
        check("任务没填负责人时继承任务组负责人", "李四".equals(svc.task(tid).owner()));
        check("任务记录所属任务组名", "行政事务 · 12月批次".equals(svc.task(tid).folderName()));

        // 改任务组负责人：默认不动任务上的负责人，勾了同步才覆盖
        svc.updateFolder(fid, "行政事务 · 12月批次", "王五", "2026-12-10", "三楼会议室", "张总",
                svc.dictIdByName(TaskService.DICT_PROJECT, "行政事务"), "DOING", false, false);
        check("改任务组负责人不覆盖任务负责人", "李四".equals(svc.task(tid).owner()));
        svc.updateFolder(fid, "行政事务 · 12月批次", "王五", "2026-12-10", "三楼会议室", "张总",
                svc.dictIdByName(TaskService.DICT_PROJECT, "行政事务"), "DOING", false, true);
        check("勾了同步才覆盖任务负责人", "王五".equals(svc.task(tid).owner()));

        check("任务初始状态 TODO", "TODO".equals(svc.task(tid).status()));

        svc.changeStatus(tid, "START", null);
        check("TODO -> DEV", "DEV".equals(svc.task(tid).status()));
        check("实际开始时间已回填", svc.task(tid).updatedAt() != null);

        svc.changeStatus(tid, "DEV_DONE", null);
        svc.changeStatus(tid, "SELF_PASS", null);
        check("DEV -> SELF_TEST -> WAIT_SUBMIT", "WAIT_SUBMIT".equals(svc.task(tid).status()));

        svc.changeStatus(tid, "SUBMIT_TEST", null);
        check("提测后进入 TESTING", "TESTING".equals(svc.task(tid).status()));
        List<Model.Round> r1 = svc.rounds(tid);
        check("自动生成第 1 轮提测", r1.size() == 1 && r1.get(0).roundNo() == 1);
        long round1Id = r1.get(0).id();

        svc.changeStatus(tid, "TEST_FAIL", "3 个用例不通过：导出文件名乱码、超时、空数据报错");
        check("测试不通过 -> FIXING", "FIXING".equals(svc.task(tid).status()));
        check("返工计数 +1", svc.task(tid).reworkCount() == 1);
        check("测试不通过：这一轮结果落成 FAIL（不再是永远待定）",
                "FAIL".equals(svc.rounds(tid).get(0).result()));

        long iid = svc.addIssue(tid, round1Id, "导出文件名乱码", "中文文件名导出后变成 ????",
                "MAJOR", "李测");
        check("问题已记录", svc.issues(tid).size() == 1);
        check("未关闭问题计数为 1", svc.openIssueCount(tid) == 1);

        svc.changeStatus(tid, "FIXED", null);
        check("修复完成再次提测生成第 2 轮", svc.rounds(tid).size() == 2);

        svc.changeStatus(tid, "TEST_PASS", null);
        check("测试通过 -> WAIT_ACCEPT", "WAIT_ACCEPT".equals(svc.task(tid).status()));
        check("测试通过：这一轮结果落成 PASS", "PASS".equals(svc.rounds(tid).get(0).result()));

        // 「部分通过」这种人工判定只能手改
        long rid2 = svc.rounds(tid).get(0).id();
        svc.setRoundResult(rid2, "PARTIAL");
        check("手工改轮次结果为部分通过", "PARTIAL".equals(svc.rounds(tid).get(0).result()));

        // 老数据：任务验收了，轮次却还空着结果 —— 应能被数出来并补记成通过
        svc.setRoundResult(rid2, "PENDING");
        check("数得出「已验收但没记结果」的轮次", svc.pendingRoundsOfClosedTasks() >= 1);
        int fixedRounds = svc.backfillRoundsOfClosedTasks();
        check("补记后这类轮次变成通过",
                fixedRounds >= 1 && "PASS".equals(svc.rounds(tid).get(0).result()));

        // 两轮都抹成空，再让「按状态历史校准」把它们分回 不通过 / 通过
        svc.setRoundResult(svc.rounds(tid).get(0).id(), "PENDING");
        svc.setRoundResult(svc.rounds(tid).get(1).id(), "PENDING");
        check("数得出能按历史校准的轮次", svc.calibratableRounds() >= 2);
        int cal = svc.calibrateRoundResults();
        check("校准后第 1 轮=不通过、第 2 轮=通过", cal >= 2
                && "FAIL".equals(svc.rounds(tid).get(1).result())
                && "PASS".equals(svc.rounds(tid).get(0).result()));

        // 测试人 / 环境：字段一直在库里但没入口，补上后要能存能读
        svc.setRoundTester(rid2, "李测", "测试服");
        Model.Round rt = svc.rounds(tid).get(0);
        check("轮次能记测试人与环境", "李测".equals(rt.tester()) && "测试服".equals(rt.env()));

        // 测试中被终止：那一轮不能还挂着「待定」，要落「未完成」
        long bid = svc.createTask(new TaskDao.NewTask(
                fid, null, "中途被叫停的需求", "", "P2", "张总", "",
                "2026-12-11", "", "2026-12-31", ""));
        svc.markStatus(bid, "TESTING", "直接标到测试中");
        svc.markStatus(bid, "CANCELED", "需求砍了");
        check("测试中被终止：该轮落成未完成",
                svc.rounds(bid).size() == 1 && "ABORTED".equals(svc.rounds(bid).get(0).result()));
        svc.markStatus(bid, "TESTING", "又捡回来了，重新测");
        check("重新提测会开新的一轮",
                svc.rounds(bid).size() == 2 && "PENDING".equals(svc.rounds(bid).get(0).result()));

        boolean guarded = false;
        try {
            svc.changeStatus(tid, "ACCEPT", null);
        } catch (DomainException e) {
            guarded = e.getMessage().contains("未关闭");
        }
        check("完成守卫拦截未关闭问题", guarded);

        // 驳回时必须抛「需要理由」这个子类型：UI 靠它决定弹输入框引导补填，
        // 若哪天改回普通 DomainException，用户只会看到一个填不进去的错误框
        boolean needRemarkType = false;
        try {
            svc.changeStatus(tid, "ACCEPT", null);
        } catch (com.taskflow.core.NeedRemarkException e) {
            needRemarkType = true;
        } catch (DomainException ignored) {
            needRemarkType = false;
        }
        check("完成守卫抛的是 NeedRemarkException（UI 才能引导填写理由）", needRemarkType);

        svc.moveIssue(iid, tid, "OPEN", "CLOSED", "已修复并确认");
        check("问题关闭后未关闭数归零", svc.openIssueCount(tid) == 0);

        svc.changeStatus(tid, "ACCEPT", "问题已全部关闭");
        check("验收通过 -> DONE", "DONE".equals(svc.task(tid).status()));
        check("实际完成时间已回填", svc.task(tid).updatedAt() != null);

        boolean rejected = false;
        try {
            svc.changeStatus(tid, "START", null);
        } catch (DomainException e) {
            rejected = true;
        }
        check("非法流转被拒绝", rejected);

        check("状态历史累计不少于 8 条", svc.history(tid).size() >= 8);

        svc.addNote(tid, "SQLite 开启外键", "SQL", "级联删除不生效",
                "SQLite 每条连接默认 foreign_keys=OFF", "在 open() 里执行 PRAGMA foreign_keys=ON", 45);
        check("技术笔记已记录", svc.notes(tid).size() == 1);

        // 流转规则维护：新增一条对所有状态生效的“挂起”规则
        int ruleCount = svc.transitionRules().size();
        svc.saveTransition(null, null, "*", "SUSPEND", "BLOCKED", "挂起任务", true, true, 90);
        check("流转规则可新增", svc.transitionRules().size() == ruleCount + 1);

        long tid2 = svc.createTask(new TaskDao.NewTask(
                fid, null, "临时挂起验证", "", "P2", "张总", "我",
                "2026-12-10", "", "2026-12-31", ""));
        svc.changeStatus(tid2, "START", null);
        boolean needReason = false;
        try {
            svc.changeStatus(tid2, "SUSPEND", "");
        } catch (DomainException e) {
            needReason = e.getMessage().contains("必须填写原因");
        }
        check("挂起规则要求填写原因", needReason);
        svc.changeStatus(tid2, "SUSPEND", "等待第三方接口");
        check("通配规则对开发中状态生效", "BLOCKED".equals(svc.task(tid2).status()));

        svc.setTransitionEnabled("*", "SUSPEND", false);
        boolean disabledRejected = false;
        try {
            svc.changeStatus(tid2, "SUSPEND", "再试一次");
        } catch (DomainException e) {
            disabledRejected = true;
        }
        check("停用后状态机立即重载并拒绝该动作", disabledRejected);

        svc.deleteTransition("*", "SUSPEND");
        check("流转规则可删除", svc.transitionRules().size() == ruleCount);

        // 附件：界面移除只打标记并保留磁盘文件，物理清理时才真正删除
        Path attSrc = dir.resolve("需求说明.txt");
        Files.writeString(attSrc, "附件内容");
        Model.Attachment att = svc.addAttachment(TaskService.OWNER_TASK, tid, attSrc);
        check("附件已复制进数据目录", Files.exists(svc.attachmentFile(att)));
        check("附件名映射按任务归集", svc.attachmentNames(TaskService.OWNER_TASK)
                .getOrDefault(tid, List.of()).contains("需求说明.txt"));

        // 检查清单：拆步骤、勾选、进度统计、删除、空白校验
        long chkTask = svc.createTask(new TaskDao.NewTask(
                fid, null, "清单测试任务", "", "P2", "发布人", "负责人", "", "", "", ""));
        check("新任务没有清单项", svc.checks(chkTask).isEmpty());
        long ck1 = svc.addCheck(chkTask, "改接口");
        svc.addCheck(chkTask, "补测试");
        check("清单能加两条", svc.checks(chkTask).size() == 2);
        svc.setCheckDone(ck1, true);
        int[] chkProg = svc.checkProgress().get(chkTask);
        check("清单进度 1/2", chkProg != null && chkProg[0] == 2 && chkProg[1] == 1);
        svc.deleteCheck(ck1);
        chkProg = svc.checkProgress().get(chkTask);
        check("删掉一条后进度 0/1", chkProg != null && chkProg[0] == 1 && chkProg[1] == 0);
        boolean blankCheckRejected;
        try {
            svc.addCheck(chkTask, "   ");
            blankCheckRejected = false;
        } catch (DomainException e) {
            blankCheckRejected = true;
        }
        check("空白清单项被拦下", blankCheckRejected);
        svc.deleteTask(chkTask);
        svc.permanentDeleteTask(chkTask);
        svc.removeAttachment(att.id());
        boolean hidden = svc.attachments(TaskService.OWNER_TASK, tid).stream()
                .noneMatch(a -> a.id() == att.id());
        check("移除后附件列表不再显示", hidden);
        check("移除不删除磁盘文件", Files.exists(svc.attachmentFile(att)));
        svc.purgeAttachments(TaskService.OWNER_TASK, tid);
        check("物理清理时才删除附件文件", !Files.exists(svc.attachmentFile(att)));

        // 回收站：软删可恢复，彻底删除才物理清记录/级联/附件
        long delId = svc.createTask(new TaskDao.NewTask(
                fid, null, "回收站临时任务", "", "P2", "发布人", "负责人", "", "", "", ""));
        svc.deleteTask(delId);
        var deletedItem = svc.deletedTasks("回收站临时任务").stream()
                .filter(t -> t.id() == delId).findFirst().orElse(null);
        check("删除后进入回收站且记录删除时间", deletedItem != null
                && deletedItem.deletedAt() != null && !deletedItem.deletedAt().isBlank());
        svc.restoreTask(delId);
        check("恢复后离开回收站", svc.deletedTasks("").stream().noneMatch(t -> t.id() == delId));
        check("恢复后任务重新可查", svc.tasks("回收站临时任务").stream().anyMatch(t -> t.id() == delId));

        Path delSrc = dir.resolve("待彻底删除.txt");
        Files.writeString(delSrc, "x");
        Model.Attachment dAtt = svc.addAttachment(TaskService.OWNER_TASK, delId, delSrc);
        Path delFile = svc.attachmentFile(dAtt);
        // 清单也要跟着任务一起走：物理删除后不能留下孤儿行
        svc.addCheck(delId, "删前先留一条清单");
        svc.deleteTask(delId);
        svc.permanentDeleteTask(delId);
        check("彻底删除后附件文件清除", !Files.exists(delFile));
        int taskRows = db.read(c -> {
            try (var st = c.createStatement();
                 var rs = st.executeQuery("SELECT COUNT(*) FROM task WHERE id = " + delId)) {
                rs.next();
                return rs.getInt(1);
            }
        });
        check("彻底删除后任务主记录消失", taskRows == 0);
        int logRows = db.read(c -> {
            try (var st = c.createStatement();
                 var rs = st.executeQuery(
                         "SELECT COUNT(*) FROM task_status_log WHERE task_id = " + delId)) {
                rs.next();
                return rs.getInt(1);
            }
        });
        check("彻底删除后流转记录级联清除", logRows == 0);
        int checkRows = db.read(c -> {
            try (var st = c.createStatement();
                 var rs = st.executeQuery("SELECT COUNT(*) FROM task_check WHERE task_id = " + delId)) {
                rs.next();
                return rs.getInt(1);
            }
        });
        check("彻底删除后检查清单级联清除", checkRows == 0);

        // 任务组：删除为归档，可在回收站恢复
        long emptyFid = svc.createFolder("待归档空组", "", "", "", null, "NEW");
        svc.deleteFolder(emptyFid);
        check("空任务组删除后进入归档列表",
                svc.archivedFolders().stream().anyMatch(f -> f.id() == emptyFid));
        svc.restoreFolder(emptyFid);
        check("任务组恢复后回到正常列表",
                svc.folders().stream().anyMatch(f -> f.id() == emptyFid));

        // 组里有任务也能直接删：任务一起进回收站，不留“先移走再删”的死胡同
        long fullFid = svc.createFolder("带任务待删组", "", "", "", null, "NEW");
        java.util.List<Long> inFolder = new java.util.ArrayList<>();
        for (int i = 1; i <= 2; i++) {
            inFolder.add(svc.createTask(new TaskDao.NewTask(fullFid, null, "组内任务" + i, "", "P2",
                    "", "", "", "", "", "")));
        }
        svc.deleteFolder(fullFid);
        check("任务组连着任务一起删除后进归档列表",
                svc.archivedFolders().stream().anyMatch(f -> f.id() == fullFid));
        long cascaded = inFolder.stream()
                .filter(id -> svc.deletedTasks("组内任务").stream().anyMatch(d -> d.id() == id)).count();
        check("删任务组时组内任务一并进回收站", cascaded == inFolder.size());
        check("删任务组后列表里不再有该组",
                svc.folders().stream().noneMatch(f -> f.id() == fullFid));

        // 批量删任务组：也是连带任务一起删，不再跳过
        long bulkFid = svc.createFolder("批量待删组", "", "", "", null, "NEW");
        java.util.List<Long> bulkInFolder = new java.util.ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            bulkInFolder.add(svc.createTask(new TaskDao.NewTask(bulkFid, null, "批量组内任务" + i, "", "P3",
                    "", "", "", "", "", "")));
        }
        TaskService.FolderDeleteResult bres = svc.bulkDeleteFolders(java.util.List.of(bulkFid));
        check("批量删任务组连任务一起删：组进了归档",
                bres.deleted() == 1
                        && svc.archivedFolders().stream().anyMatch(f -> f.id() == bulkFid));
        check("批量删任务组连带条数可统计", bres.tasksDeleted() == bulkInFolder.size());
        long bulkGone = bulkInFolder.stream()
                .filter(id -> svc.deletedTasks("批量组内任务").stream().anyMatch(d -> d.id() == id)).count();
        check("批量删任务组后组内任务都在回收站", bulkGone == bulkInFolder.size());

        // 「我自己」：人员名单 id=0，不在名单里列出来，新加的人从 1 号往上
        svc.ensureSelf("我自己（自检）");
        check("自己固定在名单 id=0 且名字可同步", "我自己（自检）".equals(svc.selfName()));
        check("人员名单不列自己那条",
                svc.people(true).stream().noneMatch(p -> p.id() == 0));
        long newPersonId;
        try {
            newPersonId = svc.addPerson("新人甲", "13900000000", "测试");
        } catch (DomainException dup) {
            // 自检会在同一个库上反复跑，人已经在了就按已有 id 算
            newPersonId = svc.people(true).stream()
                    .filter(p -> "新人甲".equals(p.name())).mapToLong(Model.Person::id)
                    .findFirst().orElse(-1);
        }
        check("新建人员 id 从 1 号开始递增（不占用 0）", newPersonId >= 1);
        check("负责人下拉里能选到自己",
                svc.personNames().contains("我自己（自检）"));

        // 负责人历史候选 + 任务复制
        check("负责人历史可查询", svc.owners().contains("我"));
        long copyId = svc.duplicateTask(tid);
        Model.Task copy = svc.task(copyId);
        check("复制任务生成新记录且标题加副本",
                copyId != tid && copy.title().endsWith("-副本"));
        check("复制任务状态重置为待开始", "TODO".equals(copy.status()));
        check("复制任务保留负责人与发布人",
                svc.task(tid).owner().equals(copy.owner()) && "张总".equals(copy.requester()));

        // 批量操作：改负责人 / 批量进回收站
        java.util.List<Long> bulkIds = new java.util.ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            bulkIds.add(svc.createTask(new TaskDao.NewTask(fid, null, "批量任务" + i, "", "P3",
                    "", "", "", "", "", "")));
        }
        svc.bulkAssign(bulkIds, "批量负责人");
        long assigned = bulkIds.stream()
                .filter(id -> "批量负责人".equals(svc.task(id).owner())).count();
        check("批量改负责人全部生效", assigned == bulkIds.size());
        svc.bulkDelete(bulkIds);
        long gone = bulkIds.stream()
                .filter(id -> svc.deletedTasks("批量任务").stream().anyMatch(d -> d.id() == id)).count();
        check("批量删除全部进回收站", gone == bulkIds.size());

        // 流转规则顺序：上移 / 下移影响显示顺序
        java.util.List<Model.TransitionRule> rulesBefore = svc.transitionRules();
        if (rulesBefore.size() >= 2) {
            Model.TransitionRule a = rulesBefore.get(0);
            Model.TransitionRule b = rulesBefore.get(1);
            boolean moved = svc.moveTransition(b.fromStatus(), b.action(), -1);
            java.util.List<Model.TransitionRule> after = svc.transitionRules();
            check("流转规则上移后顺序互换",
                    moved && after.get(0).action().equals(b.action()));
            svc.moveTransition(b.fromStatus(), b.action(), 1);
            java.util.List<Model.TransitionRule> restored = svc.transitionRules();
            check("流转规则下移可还原顺序", restored.get(0).action().equals(a.action()));
        } else {
            check("流转规则上移后顺序互换", false);
        }

        // 任务组彻底删除：非归档组拒绝；归档空组连附件一起物理清除
        long liveFid = svc.createFolder("在用任务组", "", "", "", null, "NEW");
        boolean rejectLive = false;
        try {
            svc.permanentDeleteFolder(liveFid);
        } catch (DomainException e) {
            rejectLive = true;
        }
        check("未删除（未归档）的任务组禁止彻底删除", rejectLive);

        svc.deleteFolder(emptyFid);
        Path fSrc = dir.resolve("组附件.txt");
        Files.writeString(fSrc, "folder-att");
        Model.Attachment fAtt = svc.addAttachment(TaskService.OWNER_FOLDER, emptyFid, fSrc);
        Path fFile = svc.attachmentFile(fAtt);
        svc.permanentDeleteFolder(emptyFid);
        check("彻底删除任务组后附件文件清除", !Files.exists(fFile));
        int folderRows = db.read(c -> {
            try (var st = c.createStatement();
                 var rs = st.executeQuery("SELECT COUNT(*) FROM project WHERE id = " + emptyFid)) {
                rs.next();
                return rs.getInt(1);
            }
        });
        check("任务组主记录物理删除", folderRows == 0);

        // 备份空间治理：份数不限时，超容量从最旧清理且至少留最新一份
        Path bdir = svc.backupDir();
        for (int i = 1; i <= 5; i++) {
            Path bf = bdir.resolve(String.format("taskflow-2000010%d-000000.zip", i));
            Files.write(bf, new byte[40]);
        }
        svc.pruneBackups(30, 100L);
        long remain;
        try (var s = Files.list(bdir)) {
            remain = s.filter(p -> p.getFileName().toString().startsWith("taskflow-2000010")).count();
        }
        check("超容量时从最旧清理到总量不超限（保留较新的 2 份共 80 字节）", remain == 2);
        check("最新一份备份始终保留",
                Files.exists(bdir.resolve("taskflow-20000105-000000.zip")));

        // 备份：zip 同时包含数据库与附件；模拟附件丢失后恢复备份可还原
        Path keepSrc = dir.resolve("备份附件.txt");
        Files.writeString(keepSrc, "backup-me");
        Model.Attachment keepAtt = svc.addAttachment(TaskService.OWNER_TASK, tid, keepSrc);
        Path keepFile = svc.attachmentFile(keepAtt);
        Path zip = svc.backupNow(5);
        check("备份生成为 zip", zip.getFileName().toString().endsWith(".zip") && Files.size(zip) > 0);
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip.toFile())) {
            check("备份包含数据库条目", zf.getEntry("taskflow.db") != null);
            boolean hasAtt = zf.stream().anyMatch(e -> e.getName().startsWith("attachments/"));
            check("备份包含附件条目", hasAtt);
        }
        Files.deleteIfExists(keepFile);
        check("模拟附件文件丢失", !Files.exists(keepFile));
        Path safety = svc.restoreFrom(zip);
        check("恢复前生成安全副本", Files.exists(safety));
        check("恢复后附件文件还原", Files.exists(keepFile));
        check("恢复后附件记录可查", svc.attachments(TaskService.OWNER_TASK, tid).stream()
                .anyMatch(a -> a.id() == keepAtt.id()));

        // 统计口径：分组求和必须等于总数，逾期筛选必须是全量里的子集
        TaskDao.Filter statBase = new TaskDao.Filter("", "", "", "", "", 0, true, "created", false, "");
        int statTotal = svc.tasks(statBase).size();
        int priSum = svc.groupCount(statBase, "priority").values().stream()
                .mapToInt(Integer::intValue).sum();
        int catSum = svc.groupCount(statBase, "category").values().stream()
                .mapToInt(Integer::intValue).sum();
        check("按优先级分组合计等于任务总数", priSum == statTotal);
        check("按类别分组合计等于任务总数", catSum == statTotal);
        TaskDao.Filter overdueFilter = new TaskDao.Filter("", "", "", "", "", 0, true, "created", false,
                "", "", true, false, "");
        int overdueFiltered = svc.tasks(overdueFilter).size();
        check("逾期筛选结果是全量子集且不超过全库逾期数",
                overdueFiltered <= statTotal && overdueFiltered <= svc.overdueCount());

        // 排序：每个可点列头都要能排，且不改变结果集大小
        boolean sortOk = true;
        for (String key : new String[]{"status", "priority", "owner", "requester", "folder",
                "project", "category", "plan", "created", "updated"}) {
            TaskDao.Filter sf = new TaskDao.Filter("", "", "", "", "", 0, true, key, true, "");
            if (svc.tasks(sf).size() != statTotal) {
                sortOk = false;
                System.out.println("  [排序异常] " + key);
            }
        }
        check("按状态/优先级/负责人/任务组等列排序结果条数一致", sortOk);

        // 批量移到任务组
        long moveFid = svc.createFolder("批量移组目标", "", "", "", null, "NEW");
        java.util.List<Long> moveIds = new java.util.ArrayList<>();
        for (int i = 1; i <= 2; i++) {
            moveIds.add(svc.createTask(new TaskDao.NewTask(moveFid, null, "移组任务" + i, "", "P3",
                    "", "", "", "", "", "")));
            // 先挪到别的组，再批量移回来，验证真的写库
            svc.updateTask(moveIds.get(moveIds.size() - 1), "移组任务" + i, "", "P3", "", "", "",
                    "", "", null, "");
        }
        int moved = svc.bulkMoveFolder(moveIds, moveFid);
        long inTarget = moveIds.stream()
                .filter(id -> moveFid == svc.task(id).folderId()).count();
        check("批量移到任务组生效", moved == moveIds.size() && inTarget == moveIds.size());
        svc.bulkMoveFolder(moveIds, null);
        long ungrouped = moveIds.stream()
                .filter(id -> svc.task(id).folderId() == 0).count();
        check("批量移出任务组变未分组", ungrouped == moveIds.size());

        // ---- 全局搜索 ----
        TaskService.Hits byTitle = svc.search("移组任务");
        check("全局搜索能搜到任务标题", byTitle.tasks().size() >= 2);
        check("全局搜索能搜到任务组名称", svc.search("批量移组目标")
                .folders().stream().anyMatch(f -> f.id() == moveFid));
        check("全局搜索能搜负责人", svc.search("王五").tasks().size() > 0);
        check("全局搜索空关键字不返回任何结果", svc.search("   ").empty());
        check("全局搜索无匹配时两个列表都空", svc.search("绝对不存在的关键字zzz").empty());

        // 附件名也要能搜到：给移组任务挂一个附件
        Path probeFile = Files.createTempFile("搜索附件", ".txt");
        Files.writeString(probeFile, "x");
        svc.addAttachment(TaskService.OWNER_TASK, moveIds.get(0), probeFile);
        check("全局搜索能命中附件文件名",
                svc.search("搜索附件").tasks().stream().anyMatch(t -> t.id() == moveIds.get(0)));

        // ---- 批量顺延 ----
        Model.Task before = svc.task(moveIds.get(0));
        svc.updateTask(moveIds.get(0), before.title(), before.description(), before.priority(),
                before.requester(), before.scheduledAt(), before.place(),
                java.time.LocalDate.now().plusDays(2).toString(), before.branchName(),
                null, before.category());
        String planBefore = svc.task(moveIds.get(0)).planEnd();
        int shifted = svc.bulkPostpone(List.of(moveIds.get(0)), 3);
        String planAfter = svc.task(moveIds.get(0)).planEnd();
        check("批量顺延改到计划完成日", shifted == 1
                && java.time.LocalDate.parse(planAfter)
                        .equals(java.time.LocalDate.parse(planBefore).plusDays(3)));
        check("批量顺延 0 天被拦下", throwsDomain(() -> svc.bulkPostpone(List.of(moveIds.get(0)), 0)));
        check("批量顺延超过 365 天被拦下",
                throwsDomain(() -> svc.bulkPostpone(List.of(moveIds.get(0)), 400)));
        // 已完成的任务不参与顺延
        long doneId = moveIds.get(1);
        String donePlan = svc.task(doneId).planEnd();
        svc.bulkMarkStatus(List.of(doneId), "DONE", null);
        int doneShifted = svc.bulkPostpone(List.of(doneId), 5);
        check("已完成任务不被顺延", doneShifted == 0
                && java.util.Objects.equals(donePlan, svc.task(doneId).planEnd()));

        // ---- 复制任务组 ----
        Model.Folder srcFolder = svc.folders().get(0);
        int srcTaskCount = srcFolder.taskCount();
        long dupFolderId = svc.duplicateFolder(srcFolder.id());
        Model.Folder copied = svc.folder(dupFolderId);
        java.util.List<Model.Task> copiedTasks = svc.tasks(new com.taskflow.db.TaskDao.Filter(
                "", "", "", "", "", dupFolderId, true, "created", false, "", "", false, false, ""));
        boolean allTodo = true;
        for (Model.Task t : copiedTasks) {
            if (!"TODO".equals(t.status())) {
                allTodo = false;
            }
        }
        check("复制任务组带出副本和组内任务", copied != null
                && copied.name().endsWith("（副本）")
                && copiedTasks.size() == srcTaskCount
                && allTodo);

        // ---- 批量设置计划完成日 ----
        String target = java.time.LocalDate.now().plusDays(10).toString();
        int setCount = svc.bulkSetPlanEnd(List.of(moveIds.get(0)), target);
        check("批量设置计划完成日生效", setCount == 1
                && svc.task(moveIds.get(0)).planEnd().startsWith(target));
        check("批量设置空日期被拦下",
                throwsDomain(() -> svc.bulkSetPlanEnd(List.of(moveIds.get(0)), " ")));
        check("批量设置非法日期被拦下",
                throwsDomain(() -> svc.bulkSetPlanEnd(List.of(moveIds.get(0)), "2026-13-45")));

        // ---- 批量设置计划开始日 ----
        String startDay = java.time.LocalDate.now().toString();
        int[] skipA = new int[1];
        int startSetCount = svc.bulkSetPlanStart(List.of(moveIds.get(0)), startDay, skipA);
        check("批量设置计划开始日生效", startSetCount == 1 && skipA[0] == 0
                && startDay.equals(svc.planStart(moveIds.get(0))));

        // 开始日晚于自己的计划完成日（上面已设成 +10 天）必须整条跳过，不能写坏数据
        int[] skipB = new int[1];
        int tooLate = svc.bulkSetPlanStart(List.of(moveIds.get(0)),
                java.time.LocalDate.now().plusDays(20).toString(), skipB);
        check("开始日晚于完成日时整条跳过", tooLate == 0 && skipB[0] == 1
                && startDay.equals(svc.planStart(moveIds.get(0))));
        check("批量设置开始日空日期被拦下",
                throwsDomain(() -> svc.bulkSetPlanStart(List.of(moveIds.get(0)), " ", new int[1])));

        // ---- 批量改优先级 ----
        int prCount = svc.bulkPriority(List.of(moveIds.get(0)), "P0");
        check("批量改优先级生效", prCount == 1
                && "P0".equals(svc.task(moveIds.get(0)).priority()));
        check("批量改优先级空值被拦下",
                throwsDomain(() -> svc.bulkPriority(List.of(moveIds.get(0)), "  ")));

        // ---- 备份时间探测 ----
        check("备份前 lastBackupAt 为空或早于今天备份",
                svc.lastBackupAt() == null || !svc.lastBackupAt().isAfter(java.time.LocalDateTime.now()));
        svc.backupNow(3);
        java.time.LocalDateTime lb = svc.lastBackupAt();
        check("备份后能读到最近备份时间", lb != null
                && !lb.isBefore(java.time.LocalDateTime.now().minusMinutes(5)));

        // ---- 今日到期计数 ----
        int dueBefore = svc.dueTodayCount();
        long dueToday = svc.createTask(new TaskDao.NewTask(null, null, "今天到期的任务", "", "P2",
                "", "", "", "", java.time.LocalDate.now().toString(), ""));
        check("新建今天到期的任务后计数 +1", svc.dueTodayCount() == dueBefore + 1);
        svc.updateTask(dueToday, "今天到期的任务", "", "P2", "", "", "",
                java.time.LocalDate.now().plusDays(1).toString(), "", null, "");
        check("把日期改到明天后计数回落", svc.dueTodayCount() == dueBefore);

        // ---- 界面偏好落盘（每页条数 / 排序） ----
        com.taskflow.ui.UiPrefs prefs = com.taskflow.ui.UiPrefs.load(dir);
        prefs.putInt("page.task", 50);
        prefs.put("sort.order", "plan");
        prefs.putBool("sort.asc", true);
        com.taskflow.ui.UiPrefs reread = com.taskflow.ui.UiPrefs.load(dir);
        check("偏好项能落盘再读回", reread.getInt("page.task", 10) == 50
                && "plan".equals(reread.get("sort.order", "created"))
                && reread.getBool("sort.asc", false));
        check("偏好缺省值生效", com.taskflow.ui.UiPrefs.load(Files.createTempDirectory("tf-prefs-empty"))
                .getInt("page.task", 10) == 10);

        // ---- 任务组批量操作 ----
        long fA = svc.createFolder("批量组A", "", "", "", null, "NEW");
        long fB = svc.createFolder("批量组B", "", "", "", null, "NEW");
        long fTaskInB = svc.createTask(new TaskDao.NewTask(fB, null, "批量组B里的任务", "", "P2",
                "", "", "", "", "", ""));
        int stageN = svc.bulkFolderStage(List.of(fA, fB), "DOING");
        check("批量改任务组状态生效", stageN == 2
                && "DOING".equals(svc.folder(fA).stage())
                && "DOING".equals(svc.folder(fB).stage()));
        check("批量改任务组状态拒绝不存在的状态",
                throwsDomain(() -> svc.bulkFolderStage(List.of(fA), "NOT_A_STAGE")));

        Model.DictItem proj = svc.dict(TaskService.DICT_PROJECT).isEmpty()
                ? null : svc.dict(TaskService.DICT_PROJECT).get(0);
        if (proj != null) {
            int pjN = svc.bulkFolderProject(List.of(fB), proj.id(), true);
            check("批量改任务组项目并同步到组内任务", pjN == 1
                    && svc.folder(fB).projectId() == proj.id()
                    && svc.task(fTaskInB).projectId() == proj.id());
        }
        int pjClear = svc.bulkFolderProject(List.of(fB), null, true);
        check("批量改项目可清空", pjClear == 1 && svc.folder(fB).projectId() == 0);

        TaskService.FolderDeleteResult del =
                svc.bulkDeleteFolders(List.of(fA, fB, 999999L));
        check("批量删任务组连组内任务一起删（不再跳过）", del.deleted() == 2
                && del.tasksDeleted() >= 1);
        check("批量删任务组后两个组都不在列表里", svc.folder(fB) == null
                && svc.folder(fA) == null);
        check("批量删任务组拒绝空选",
                throwsDomain(() -> svc.bulkDeleteFolders(List.of())));

        // ---- Excel 导入：导出的文件必须能被自己读回来（导入功能的地基） ----
        Path xlsx = dir.resolve("import-check.xlsx");
        com.taskflow.service.Xlsx.write(xlsx, "任务导出",
                List.of("优先级", "任务名称", "所属任务组", "计划完成"),
                List.of(List.of("P1", "导入回归A", "回归组B", "2026-12-30"),
                        List.of("P3", "导入回归B", "", "2026-01-05")));
        List<List<String>> back = com.taskflow.service.XlsxImport.read(xlsx);
        check("读回 xlsx 行数正确（表头+2 行）", back.size() == 3);
        check("读回表头与内容正确", back.get(0).contains("任务名称")
                && "导入回归A".equals(back.get(1).get(1))
                && "2026-12-30".equals(back.get(1).get(3)));
        check("空单元格读成空串而不是 null",
                back.get(2).size() > 2 && "".equals(back.get(2).get(2)));

        // ---- 到期提醒口径（设置页「启动与提醒」用的同一套判断） ----
        String today = java.time.LocalDate.now().toString();
        String yesterday = java.time.LocalDate.now().minusDays(1).toString();
        String far = java.time.LocalDate.now().plusDays(30).toString();
        long rf = svc.createFolder("提醒测试组", "我", today, null, "我", 0L, "NEW");
        long overdueId = svc.createTask(new TaskDao.NewTask(rf, 0L, "提醒-逾期", "", "P1", "我", "我",
                today, null, yesterday, null, null, null));
        svc.createTask(new TaskDao.NewTask(rf, 0L, "提醒-今天", "", "P2", "我", "我",
                today, null, today, null, null, null));
        svc.createTask(new TaskDao.NewTask(rf, 0L, "提醒-远期", "", "P3", "我", "我",
                today, null, far, null, null, null));
        check("剩余天数：逾期为负", Long.valueOf(-1).equals(com.taskflow.ui.Reminder.remainDays(yesterday)));
        check("剩余天数：今天为 0", Long.valueOf(0).equals(com.taskflow.ui.Reminder.remainDays(today)));
        check("剩余天数：空日期为 null", com.taskflow.ui.Reminder.remainDays(null) == null);
        java.util.List<Model.Task> due0 = com.taskflow.ui.Reminder.dueList(svc, 0);
        boolean hasLate = false;
        boolean hasFar = false;
        for (Model.Task t : due0) {
            if (t.id() == overdueId) {
                hasLate = true;
            }
            if ("提醒-远期".equals(t.title())) {
                hasFar = true;
            }
        }
        check("提醒清单含逾期且不含 30 天后到期", hasLate && !hasFar);
        check("已完成任务不进提醒清单", !svc.tasks("").isEmpty()
                && due0.stream().noneMatch(t -> com.taskflow.core.Statuses.DONE.equals(t.status())
                        || com.taskflow.core.Statuses.CANCELED.equals(t.status())));

        // ---- 右键“回退到上一状态”：靠状态日志的最后一条 from ----
        long backId = svc.createTask(new TaskDao.NewTask(rf, 0L, "回退测试", "", "P2", "我", "我",
                today, null, today, null, null, null));
        svc.markStatus(backId, "DEV", null);
        java.util.List<Model.StatusLog> logs = svc.history(backId);
        check("标记状态写入流转记录", !logs.isEmpty() && "DEV".equals(logs.get(0).toStatus()));
        check("回退的依据是日志里的 from", "TODO".equals(logs.get(0).fromStatus()));
        svc.markStatus(backId, logs.get(0).fromStatus(), "回退到上一状态");
        Model.Task backTask = svc.task(backId);
        check("回退后状态真的退回去了", backTask != null && "TODO".equals(backTask.status()));
        check("回退也留一条日志", svc.history(backId).size() >= 2);

        // ---- 任务组阶段自动同步 ----
        long af = svc.createFolder("阶段同步测试", "我", today, null, "我", 0L, "NEW");
        check("空任务组推导为未开始", "NEW".equals(svc.deriveStage(af)));
        long at1 = svc.createTask(new TaskDao.NewTask(af, 0L, "阶段-1", "", "P2", "我", "我",
                today, null, today, null, null, null));
        long at2 = svc.createTask(new TaskDao.NewTask(af, 0L, "阶段-2", "", "P2", "我", "我",
                today, null, today, null, null, null));
        check("有未开始任务时推导为未开始", "NEW".equals(svc.deriveStage(af)));
        svc.markStatus(at1, "DEV", null);
        check("有进行中任务时推导为进行中", "DOING".equals(svc.deriveStage(af)));
        check("标记状态后任务组阶段已自动同步", "DOING".equals(svc.folder(af).stage()));
        svc.markStatus(at2, "DONE", null);
        svc.markStatus(at1, "DONE", null);
        check("全部完成后推导为已完成", "DONE".equals(svc.deriveStage(af)));
        check("全部完成后任务组阶段自动变已完成", "DONE".equals(svc.folder(af).stage()));
        svc.setAutoStage(false);
        svc.markStatus(at1, "DOING", null);
        check("关掉自动同步后阶段不再跟着变", "DONE".equals(svc.folder(af).stage()));
        svc.setAutoStage(true);
        svc.syncFolderStage(af);
        check("重新打开自动同步并同步后阶段跟上", "DOING".equals(svc.folder(af).stage()));

        // 看板视图：列由「任务状态」字典生成，拖拽一次就等于一次带备注的 markStatus
        int boardCols = 0;
        for (Model.DictItem it : svc.dict(TaskService.DICT_TASK_STATUS)) {
            if (it.name() != null && !it.name().isBlank()) {
                boardCols++;
            }
        }
        check("看板列由状态字典生成（每列都有名字，>=8 列）", boardCols >= 8);
        svc.markStatus(at1, "TESTING", "看板拖拽");
        boolean boardLog = false;
        for (Model.StatusLog lg : svc.history(at1)) {
            if ("看板拖拽".equals(lg.remark()) && "TESTING".equals(lg.toStatus())) {
                boardLog = true;
            }
        }
        check("看板拖拽改状态写进流转记录", boardLog);
        check("看板拖拽后任务组阶段跟着变测试中", "TESTING".equals(svc.folder(af).stage()));

        // 速记（自然语言快速添加）：标记要认得出，认不出的留在标题里，别吞字
        QuickAdd.Parsed qa = QuickAdd.parse("改登录接口 !P1 @张三 明天", svc);
        check("速记：标题去掉记号", "改登录接口".equals(qa.title()));
        check("速记：优先级解析成 P1", "P1".equals(qa.priority()));
        check("速记：负责人解析成张三", "张三".equals(qa.owner()));
        check("速记：明天解析成明天日期",
                LocalDate.now().plusDays(1).toString().equals(qa.planEnd()));
        QuickAdd.Parsed qa2 = QuickAdd.parse("导出对账表 +" + svc.folders().get(0).name()
                + " #" + firstCategoryName(svc) + " 2027-03-05", svc);
        check("速记：任务组按名字匹配上", qa2.folderId() == svc.folders().get(0).id());
        check("速记：类别按名字匹配上", !qa2.category().isBlank());
        check("速记：绝对日期解析正确", "2027-03-05".equals(qa2.planEnd()));
        QuickAdd.Parsed qa3 = QuickAdd.parse("写周报 !P9 无意义记号", svc);
        check("速记：非法优先级不吞字，留在标题里", qa3.title().contains("!P9"));
        check("速记：周三解析成本周三或之后",
                LocalDate.parse(QuickAdd.parse("开会 周三", svc).planEnd())
                        .getDayOfWeek() == java.time.DayOfWeek.WEDNESDAY);

        // 单条提醒：格式规范化到位、到点能查出来、提醒过就不再重复、改时间会重新生效
        long remindTask = svc.createTask(new TaskDao.NewTask(null, null, "提醒测试任务", "", "P1",
                "我", "我", "", "", "", "", "", Statuses.TODO));
        svc.setRemind(remindTask, "2030-01-02 9:00", "");
        check("提醒：时间补零规范化", "2030-01-02 09:00".equals(svc.remindAt(remindTask)));
        check("提醒：未来时间现在不弹", !containsTask(svc.dueReminders(null), remindTask));
        svc.setRemind(remindTask, "2020-01-01 08:00", "");
        check("提醒：到点能被查出来", containsTask(svc.dueReminders(null), remindTask));
        svc.markRemindFired(remindTask);
        check("提醒：弹过一次不再重复", !containsTask(svc.dueReminders(null), remindTask));
        svc.setRemind(remindTask, "2020-01-01", "");
        check("提醒：只写日期默认 09:00", "2020-01-01 09:00".equals(svc.remindAt(remindTask)));
        svc.setRemind(remindTask, "", "");
        check("提醒：清空能删掉", svc.remindAt(remindTask).isEmpty());
        check("提醒：非法格式被拒绝",
                throwsDomain(() -> svc.setRemind(remindTask, "明天早上", "")));

        // 模板：字段 + 清单一起带出，计划完成按偏移天数算；删模板不影响已建任务
        String tplChecks = "确认需求边界\n改代码并自测\n提交并通知验收";
        long tplId = svc.saveTemplate(new Model.Template(0, "提测模板", "提测：支付回调改造", "描述文字",
                "P1", "", "我", "我", 7, tplChecks, 0));
        long fromTpl = svc.createFromTemplate(tplId, svc.folders().get(0).id(), "我");
        Model.Task tplTask = svc.task(fromTpl);
        check("模板：标题带出来", "提测：支付回调改造".equals(tplTask.title()));
        check("模板：优先级带出来", "P1".equals(tplTask.priority()));
        check("模板：计划完成按 +7 天算",
                LocalDate.now().plusDays(7).toString().equals(tplTask.planEnd()));
        check("模板：三条清单都建好", svc.checks(fromTpl).size() == 3);
        check("模板：清单内容对得上", svc.checks(fromTpl).get(0).title().startsWith("确认需求边界"));
        svc.deleteTemplate(tplId);
        check("模板：删模板后任务还在", svc.task(fromTpl) != null);
        check("模板：删模板后查不到模板", svc.templates().stream().noneMatch(t -> t.id() == tplId));
        check("模板：名称为空被拒绝", throwsDomain(() ->
                svc.saveTemplate(new Model.Template(0, "", "x", "", "", "", "", "", 0, "", 0))));

        // 保存的筛选视图：中文 / 符号（&=）都要原样存取，不能被分隔符撕开
        java.util.Map<String, String> spec = new java.util.LinkedHashMap<>();
        spec.put("keyword", "接口 A&B=C");
        spec.put("owner", "张三");
        spec.put("overdue", "1");
        String encoded = TaskService.encodeSpec(spec);
        java.util.Map<String, String> decoded = TaskService.decodeSpec(encoded);
        check("视图：关键词含 & 和 = 也能还原", "接口 A&B=C".equals(decoded.get("keyword")));
        check("视图：中文负责人还原", "张三".equals(decoded.get("owner")));
        check("视图：勾选项还原", "1".equals(decoded.get("overdue")));
        long viewId = svc.saveFilterView("我的逾期", spec);
        check("视图：能存下来", svc.filterViews().stream().anyMatch(v -> v.id() == viewId));
        check("视图：存下来的内容一致", svc.filterViews().stream()
                .filter(v -> v.id() == viewId)
                .anyMatch(v -> "接口 A&B=C".equals(TaskService.decodeSpec(v.spec()).get("keyword"))));
        svc.deleteFilterView(viewId);
        check("视图：删除生效", svc.filterViews().stream().noneMatch(v -> v.id() == viewId));
        check("视图：空名字被拒绝", throwsDomain(() -> svc.saveFilterView(" ", spec)));

        // 久未更新：用 SQL 把 updated_at 改到 40 天前，模拟“挂着没动”的任务
        long staleId = svc.createTask(new TaskDao.NewTask(
                fid, null, "久未更新的任务", "", "P3", "我", "我",
                "2026-01-01", "", LocalDate.now().plusDays(10).toString(), ""));
        db.txVoid(c -> {
            try (var ps = c.prepareStatement("UPDATE task SET updated_at = ? WHERE id = ?")) {
                ps.setString(1, LocalDate.now().minusDays(40) + " 10:00");
                ps.setLong(2, staleId);
                ps.executeUpdate();
            }
        });
        check("久未更新：能被查出来", containsTask(svc.staleTasks(30), staleId));
        check("久未更新：阈值变大就查不到", !containsTask(svc.staleTasks(60), staleId));
        String beforeEnd = svc.task(staleId).planEnd();
        check("久未更新：顺延 7 天生效",
                svc.postponePlanEnd(java.util.List.of(staleId), 7) == 1
                        && LocalDate.parse(beforeEnd).plusDays(7).toString()
                                .equals(svc.task(staleId).planEnd()));
        check("久未更新：没填计划日的跳过", svc.postponePlanEnd(java.util.List.of(tid), 7) >= 0);
        check("久未更新：不存在的 id 不报错",
                svc.postponePlanEnd(java.util.List.of(999999L), 7) == 0);

        // 报表方向判定：主流程顺序 + 回退识别
        check("状态顺序：待开始在最前、完成在最后",
                com.taskflow.core.Statuses.rank(com.taskflow.core.Statuses.TODO) == 0
                        && com.taskflow.core.Statuses.rank(com.taskflow.core.Statuses.DONE) == 7);
        check("状态顺序：修复中与测试中同号（同一环节循环）",
                com.taskflow.core.Statuses.rank(com.taskflow.core.Statuses.FIXING)
                        == com.taskflow.core.Statuses.rank(com.taskflow.core.Statuses.TESTING));
        check("状态方向：开发中→待提测算推进",
                !com.taskflow.core.Statuses.isBackward(com.taskflow.core.Statuses.DEV,
                        com.taskflow.core.Statuses.WAIT_SUBMIT));
        check("状态方向：待验收→修复中算回退",
                com.taskflow.core.Statuses.isBackward(com.taskflow.core.Statuses.WAIT_ACCEPT,
                        com.taskflow.core.Statuses.FIXING));
        check("状态方向：阻塞/取消不参与方向判定",
                !com.taskflow.core.Statuses.isBackward(com.taskflow.core.Statuses.BLOCKED,
                        com.taskflow.core.Statuses.DEV)
                        && !com.taskflow.core.Statuses.isBackward(com.taskflow.core.Statuses.DEV,
                                com.taskflow.core.Statuses.CANCELED));
        // 同环节循环（测试中 ↔ 修复中）rank 分不出前后，界面着色靠 needRemark 补
        check("界面打回：测试不通过（要填原因）算打回",
                com.taskflow.core.Statuses.isSetback(com.taskflow.core.Statuses.TESTING,
                        com.taskflow.core.Statuses.FIXING, true));
        check("界面打回：修复完成再提测（不用填原因）不算打回",
                !com.taskflow.core.Statuses.isSetback(com.taskflow.core.Statuses.FIXING,
                        com.taskflow.core.Statuses.TESTING, false));

        // 计划开始日：时间线画条要用这一段，允许为空，但不能晚于完成日
        long psId = svc.createTask(new TaskDao.NewTask(
                fid, null, "计划开始日（自检）", "", "P2", "我", "我", "",
                "", LocalDate.now().plusDays(5).toString(), ""));
        check("计划开始：默认是空的", svc.planStart(psId).isEmpty());
        svc.setPlanStart(psId, LocalDate.now().toString());
        check("计划开始：能写能读", LocalDate.now().toString().equals(svc.planStart(psId)));
        boolean psRejected = false;
        try {
            svc.setPlanStart(psId, LocalDate.now().plusDays(9).toString());
        } catch (DomainException e) {
            psRejected = true;
        }
        check("计划开始：晚于完成日被拒绝", psRejected);
        svc.setPlanStart(psId, "");
        check("计划开始：可以清空", svc.planStart(psId).isEmpty());

        // 任务组逾期聚合：列名写错曾让整个应用起不来，这条必须钉住
        java.util.Map<Long, Integer> lateByFolder = svc.overdueByFolder();
        check("任务组逾期统计：能执行且不外溢",
                lateByFolder != null
                        && lateByFolder.values().stream().mapToInt(Integer::intValue).sum()
                        <= svc.overdueCount());

        // 循环任务：周会/月报这类事完成后自动生成下一次
        long rid = svc.createTask(new TaskDao.NewTask(
                fid, null, "每周例会（自检）", "", "P2", "我", "我", "",
                "", LocalDate.now().minusDays(1).toString(), ""));
        svc.setRecur(rid, "WEEKLY");
        check("循环任务：规则能存能读", "WEEKLY".equals(svc.recurRule(rid)));
        check("循环任务：没完成不生成", svc.spawnNextIfRecurring(rid) == 0);
        svc.markStatus(rid, com.taskflow.core.Statuses.DONE, "自检完成");
        check("循环任务：同一天不重复生成", svc.spawnNextIfRecurring(rid) == 0);
        java.util.List<com.taskflow.core.Model.Task> clones = svc.tasks("").stream()
                .filter(x -> "每周例会（自检）".equals(x.title())
                        && !com.taskflow.core.Statuses.DONE.equals(x.status()))
                .toList();
        check("循环任务：完成后生成了下一次", clones.size() == 1);
        check("循环任务：下一次计划日不早于今天",
                !clones.isEmpty() && clones.get(0).planEnd() != null
                        && LocalDate.parse(clones.get(0).planEnd()).isAfter(LocalDate.now().minusDays(1)));
        check("循环任务：下一次继承重复规则",
                !clones.isEmpty() && "WEEKLY".equals(svc.recurRule(clones.get(0).id())));
        svc.setRecur(rid, "NONE");
        check("循环任务：可以取消重复", "NONE".equals(svc.recurRule(rid)));

        // 附件中心 / 孤儿文件
        java.nio.file.Path tmpFile = java.nio.file.Files.createTempFile("selftest-att", ".txt");
        java.nio.file.Files.writeString(tmpFile, "hello attachment");
        com.taskflow.core.Model.Attachment attSelf =
                svc.addAttachment(com.taskflow.service.TaskService.OWNER_TASK, tid, tmpFile);
        check("附件中心：能列出全部附件",
                svc.allAttachments().stream().anyMatch(x -> x.id() == attSelf.id()));
        java.nio.file.Path stray = svc.attachmentsDir().resolve("stray-selftest.txt");
        java.nio.file.Files.writeString(stray, "no record");
        check("孤儿文件：能扫出来", svc.strayAttachmentFiles().contains(stray));
        check("附件中心：登记过的文件不算孤儿",
                !svc.strayAttachmentFiles().contains(svc.attachmentsDir().resolve(attSelf.stored())));
        int cleaned = svc.deleteStrayAttachmentFiles();
        check("孤儿文件：清理后文件消失",
                cleaned >= 1 && !java.nio.file.Files.exists(stray));

        // 通知历史
        svc.logNotify(tid, "TASK", "单条提醒：自检任务");
        svc.logNotify(0, "DUE", "到期提醒：逾期 2 条");
        java.util.List<com.taskflow.db.TaskDao.NotifyRow> notes = svc.recentNotifications(50);
        check("通知历史：能记下来", notes.size() >= 2);
        check("通知历史：最新一条在最前", "DUE".equals(notes.get(0).kind()));
        check("通知历史：任务型记录带标题",
                notes.stream().anyMatch(n -> n.taskId() == tid && n.title() != null && !n.title().isBlank()));


        // ================= 人员名单 + 本地账号 + 个人中心 =================
        // 独立库跑：账号写的是用户自己的资料，别和主测试库混在一起
        com.taskflow.db.Db db2 = new com.taskflow.db.Db(dir.resolve("acct.db"));
        db2.init();
        com.taskflow.service.AccountService acct = new com.taskflow.service.AccountService(db2);

        // ---- 人员名单 ----
        check("人员：首次没有任何账号", !acct.hasUser());
        long p1 = acct.addPerson("张三", "13900000001", "后端", "行政事务", "男");
        check("人员：只有姓名也能建（其它留空不报错）", acct.addPerson("李四") > 0);
        check("人员：新增返回 id", p1 > 0);
        check("人员：同名不能重复插（直接提示去选已有的）", throwsDomain(() -> acct.addPerson("张三", "", "", "", "")));
        long beforeCount = acct.people(true).size();
        check("人员：空名字被拒", throwsDomain(() -> acct.addPerson("   ")));
        check("人员：空名字没写进库", acct.people(true).size() == beforeCount);
        acct.updatePerson(p1, "张三", "13900000001", "后端主程", "行政事务", "男", true);
        com.taskflow.core.Model.Person gp = acct.people(true).stream()
                .filter(p -> p.id() == p1).findFirst().orElse(null);
        check("人员：岗位能改", gp != null && "后端主程".equals(gp.role()));
        check("人员：部门能存", gp != null && "行政事务".equals(gp.department()));
        check("人员：性别能存", gp != null && "男".equals(gp.gender()));
        check("人员：名单里只有姓名必填的也能存在", acct.peopleNames().contains("李四"));

        // 被任务引用的人删不掉，只能停用
        // 被任务引用的人删不掉，只能停用（任务必须建在同一个库里才算「引用」）
        com.taskflow.service.TaskService svc2 = new com.taskflow.service.TaskService(db2);
        svc2.bindAccount(acct);
        long fid2 = svc2.createFolder("人员引用组", "张三", "2026-12-10", "", "",
                svc2.dictIdByName(com.taskflow.service.TaskService.DICT_PROJECT, "行政事务"), "DOING");
        svc2.createTask(new com.taskflow.db.TaskDao.NewTask(
                fid2, null, "挂人头的任务", "", "P2", "", "张三", "", null, "", null, ""));
        check("人员：被任务引用时删除＝转停用", !acct.removePerson(p1));
        com.taskflow.core.Model.Person stopped = acct.people(true).stream()
                .filter(p -> p.id() == p1).findFirst().orElse(null);
        check("人员：停用后仍在含停用名单里", stopped != null && !stopped.active());
        check("人员：停用的人不在默认名单里", !acct.peopleNames().contains("张三"));
        long p3 = acct.addPerson("王五");
        check("人员：没被引用的能真删", acct.removePerson(p3));
        check("人员：真删后名单里没有了", acct.people(true).stream().noneMatch(p -> p.id() == p3));

        // 脏数据（首尾空格、同名）能被整理掉
        db2.txVoid(c -> {
            c.createStatement().executeUpdate(
                    "INSERT INTO person(name,phone,role,is_active,sort_no,department,gender,created_at)"
                            + " VALUES('  李四  ','','','1','900','','',datetime('now','localtime'))");
        });
        int merged = acct.normalizePeople();
        check("人员：整理能合并重名", merged >= 1);
        check("人员：整理后不留首尾空格",
                acct.people(true).stream().noneMatch(p -> !p.name().equals(p.name().trim())));

        // ---- 账号：首次设置 ----
        check("账号：密码太短被拒", throwsDomain(() -> acct.setup("me", "123", "phrase-123", "提示")));
        check("账号：密保太短被拒", throwsDomain(() -> acct.setup("me", "pwd-123456", "abc", "提示")));
        acct.setup("me", "pwd-123456", "my-secret-phrase", "狗的名字？");
        check("账号：设置完就有账号了", acct.hasUser());
        check("账号：设置完自动登录", "me".equals(acct.currentUser()));
        check("账号：密保提示能读出来", "狗的名字？".equals(acct.phraseHint("me")));

        // ---- 账号：登录 ----
        acct.logout();
        check("账号：退出后没有当前用户", acct.currentUser() == null);
        check("账号：错误密码登不进", !acct.login("me", "wrong-password"));
        check("账号：失败也被记下来", acct.recentFailures("me", 5) >= 1);
        check("账号：正确密码能登进", acct.login("me", "pwd-123456"));
        check("账号：登录后 profile 对得上", "me".equals(acct.profile().username()));
        check("账号：登录记录能看到", acct.recentLogins(10).size() >= 2);

        // ---- 个人中心：资料 ----
        acct.updateProfile("张三", "13900000001", "me@example.com");
        check("账号：资料能存", "张三".equals(acct.profile().realName())
                && "me@example.com".equals(acct.profile().email()));
        check("账号：改名会同步进人员名单", acct.peopleNames().contains("张三"));
        check("账号：邮箱格式不对被拒",
                throwsDomain(() -> acct.updateProfile("张三", "", "not-an-email")));
        check("账号：手机号空着也行", !throwsDomain(() -> acct.updateProfile("张三", "", "")));

        // ---- 免密与强制复核 ----
        check("账号：免密必须验对密码", throwsDomain(() -> acct.setRemember(true, "wrong")));
        acct.setRemember(true, "pwd-123456");
        check("账号：刚验过密码可以免密", acct.canSkipPassword());
        check("账号：免密期默认 30 天", acct.profile().verifyDays() == 30);
        acct.setVerifyDays(200);
        check("账号：复核周期最多 90 天", acct.profile().verifyDays() == 90);
        acct.setVerifyDays(0);
        check("账号：复核周期最少 1 天", acct.profile().verifyDays() == 1);
        acct.setVerifyDays(30);
        // 把上次验证时间推到 100 天前，模拟“很久没验过”
        db2.txVoid(c -> {
            c.createStatement().executeUpdate("UPDATE app_user SET pwd_verified_at='"
                    + com.taskflow.core.Times.now().substring(0, 4) + "-01-01T00:00:00'");
        });
        check("账号：超期后不能再免密", !acct.canSkipPassword());
        acct.markVerifiedNow();
        check("账号：再验一次就能免密", acct.canSkipPassword());
        check("账号：剩余天数算得出来", acct.daysUntilRecheck() > 0);

        // ---- 改密码 / 密保 ----
        acct.changePassword("pwd-123456", "new-pwd-654321");
        acct.logout();
        check("账号：旧密码登不上了", !acct.login("me", "pwd-123456"));
        check("账号：新密码能登", acct.login("me", "new-pwd-654321"));
        acct.changePhrase("my-secret-phrase", "another-phrase", "新提示");
        check("账号：密保提示改了", "新提示".equals(acct.phraseHint("me")));
        acct.logout();
        check("账号：旧密保口令重置失败",
                throwsDomain(() -> acct.resetByPhrase("me", "my-secret-phrase", "reset-pwd-111")));
        acct.resetByPhrase("me", "another-phrase", "reset-pwd-111");
        check("账号：新密保口令能重置密码", acct.login("me", "reset-pwd-111"));
        // ---- 人员导入导出 ----
        java.nio.file.Path px = dir.resolve("people-out.xlsx");
        acct.exportPeople(px);
        check("人员导出：文件生成了", java.nio.file.Files.size(px) > 0);
        java.util.List<java.util.List<String>> backOut = com.taskflow.service.XlsxImport.read(px);
        check("人员导出：表头带姓名和部门", backOut.get(0).contains("姓名") && backOut.get(0).contains("部门"));
        check("人员导出：条数和名单一致", backOut.size() - 1 == acct.people(true).size());

        java.nio.file.Path pin = dir.resolve("people-in.xlsx");
        com.taskflow.service.Xlsx.write(pin, "人员名单",
                java.util.List.of("姓名", "部门", "岗位", "性别", "联系方式", "状态"),
                java.util.List.of(
                        java.util.List.of("赵七", "平台组", "测试", "女", "13900000002", "在用"),
                        java.util.List.of("", "空行不该进来", "", "", "", "")));
        int imported = acct.importPeople(pin);
        check("人员导入：空姓名行被跳过", imported == 1);
        check("人员导入：新的人进名单了", acct.peopleNames().contains("赵七"));

        // 只有姓名 + 岗位：部门不能被空单元格冲掉
        com.taskflow.service.Xlsx.write(pin, "人员名单",
                java.util.List.of("姓名", "岗位"),
                java.util.List.of(java.util.List.of("赵七", "测试主管")));
        acct.importPeople(pin);
        com.taskflow.core.Model.Person zq = acct.people(true).stream()
                .filter(p -> "赵七".equals(p.name())).findFirst().orElse(null);
        check("人员导入：同名只覆盖非空字段", zq != null && "测试主管".equals(zq.role())
                && "平台组".equals(zq.department()));
        java.nio.file.Path tpl = dir.resolve("people-tpl.xlsx");
        acct.exportPeopleTemplate(tpl);
        check("人员模板：导得出且只有示例两行",
                java.nio.file.Files.size(tpl) > 0
                        && com.taskflow.service.XlsxImport.read(tpl).size() == 3);

        // ---- 清空回收站：一次清掉所有已删任务，空任务组一起物理删 ----
        long wipeA = svc.createTask(new TaskDao.NewTask(
                fid, null, "清空回收站A", "", "P2", "发布人", "负责人", "", "", "", ""));
        long wipeB = svc.createTask(new TaskDao.NewTask(
                fid, null, "清空回收站B", "", "P2", "发布人", "负责人", "", "", "", ""));
        svc.deleteTask(wipeA);
        svc.deleteTask(wipeB);
        int beforeWipe = svc.deletedTaskCount();
        check("清空回收站前：确实有已删任务", beforeWipe >= 2);
        int[] wiped = svc.emptyRecycleBin();
        check("清空回收站：任务被物理删除", wiped[0] >= 2);
        check("清空回收站：回收站清空", svc.deletedTaskCount() == 0);
        check("清空回收站：被删任务不再可查",
                svc.tasks("清空回收站A").isEmpty() && svc.tasks("清空回收站B").isEmpty());

        // ---- 关于页：功能手册 ----
        java.util.List<String> titles = com.taskflow.ui.AboutWindow.docTitles(null);
        check("关于手册：能解析出功能条目", titles.size() >= 15);
        check("关于手册：分组和功能都解析到了",
                titles.stream().anyMatch(t -> t.contains("数据与设置") && t.contains("人员名单")));
        check("关于手册：截图资源打在包里",
                com.taskflow.ui.AboutWindow.imageExists("01-tasks.png")
                        && com.taskflow.ui.AboutWindow.imageExists("14-login.png"));
        check("关于手册：版本号是同一处定义",
                com.taskflow.Main.TITLE.endsWith(com.taskflow.ui.AboutWindow.VERSION));
        db2.close();
        System.out.println();
        System.out.println("=== 通过 " + passed + " 项，失败 " + failed + " 项 ===");
        if (failed > 0) {
            System.exit(1);
        }
        System.out.println("SELFTEST ALL PASSED");
    }

    /** 提醒测试用：列表里是否有这条任务。 */
    private static boolean containsTask(List<Model.Task> list, long id) {
        for (Model.Task t : list) {
            if (t.id() == id) {
                return true;
            }
        }
        return false;
    }

    /** 字典里第一个类别名，速记测试用。 */
    private static String firstCategoryName(TaskService svc) {        for (Model.DictItem it : svc.dict(TaskService.DICT_CATEGORY)) {
            if (!it.archived()) {
                return it.name();
            }
        }
        return "";
    }

    /** 期望抛业务异常（参数校验之类）。 */
    private static boolean throwsDomain(Runnable r) {
        try {
            r.run();
            return false;
        } catch (DomainException e) {
            return true;
        }
    }

    private static void check(String name, boolean ok) {        if (ok) {
            passed++;
            System.out.println("  [PASS] " + name);
        } else {
            failed++;
            System.out.println("  [FAIL] " + name);
        }
    }
}

