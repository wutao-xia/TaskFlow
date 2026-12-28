package com.taskflow.service;

import com.taskflow.core.DomainException;
import com.taskflow.core.Model;
import com.taskflow.core.StateMachine;
import com.taskflow.core.Statuses;
import com.taskflow.core.Times;
import com.taskflow.db.Db;
import com.taskflow.db.TaskDao;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 应用服务层：唯一允许修改任务状态的地方。
 * 每个写操作都在一个事务内完成"改主表 + 记历史 + 联动"，保证不会出现半截数据。
 */
public final class TaskService {

    private final Db db;
    private final TaskDao dao = new TaskDao();
    private StateMachine stateMachine;

    /** 字典缓存：kind -> (code -> 项)，改字典后置空重载，避免每次渲染都查库。 */
    private java.util.Map<String, java.util.Map<String, Model.DictItem>> dictCache;

    public TaskService(Db db) {
        this.db = db;
        this.stateMachine = loadStateMachine();
        reloadDict();
    }

    // ================= 人员名单（委托给 AccountService，同一份 person 表） =================

    private AccountService account;

    /** 人员名单与账号共用一份数据源；惰性创建，避免自动化模式/无登录场景下拿不到。 */
    public AccountService account() {
        if (account == null) {
            account = new AccountService(db);
        }
        return account;
    }

    public void bindAccount(AccountService a) {
        if (a != null) {
            this.account = a;
        }
    }

    public java.util.List<Model.Person> people(boolean includeInactive) {
        return account().people(includeInactive);
    }

    public java.util.List<String> personNames() {
        return account().peopleNames();
    }

    /**
     * 「我自己」的名字（人员名单 id=0 那条）。
     * 新增任务时负责人留空就落成这个名字，所以空字段也永远知道是谁。
     */
    public String selfName() {
        String n = account().selfName();
        return n == null || n.isBlank() ? "我" : n.trim();
    }

    /** 确保自己（id=0）在人员名单里；启动时和改名字时调。 */
    public void ensureSelf(String name) {
        account().ensureSelf(name);
    }

    public long addPerson(String name, String phone, String role) {
        return account().addPerson(name, phone, role);
    }

    public long addPerson(String name, String phone, String role, String department, String gender) {
        return account().addPerson(name, phone, role, department, gender);
    }

    public void updatePerson(long id, String name, String phone, String role, boolean active) {
        account().updatePerson(id, name, phone, role, active);
    }

    public void updatePerson(long id, String name, String phone, String role, String department,
                             String gender, boolean active) {
        account().updatePerson(id, name, phone, role, department, gender, active);
    }

    public boolean removePerson(long id) {
        return account().removePerson(id);
    }

    /** 整理人员名单：去空格、合并同名（历史引用一起改）。 */
    public int normalizePeople() {
        return account().normalizePeople();
    }

    public void ensurePerson(String name) {
        account().ensurePerson(name);
    }

    /** 把历史任务里出现过的负责人/发布人补进名单，返回新增人数。 */
    public int backfillPeople() {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        names.addAll(owners());
        names.addAll(requesters());
        java.util.Set<String> exist = new java.util.HashSet<>(personNames());
        int n = 0;
        for (String nm : names) {
            if (nm == null || nm.isBlank() || exist.contains(nm.trim())) {
                continue;
            }
            account().addPerson(nm.trim());
            exist.add(nm.trim());
            n++;
        }
        return n;
    }

    private StateMachine loadStateMachine() {
        return new StateMachine(db.read(dao::transitions));
    }

    /** 规则改动后重新加载（设置页保存规则时调用）。 */
    public StateMachine reloadStateMachine() {
        this.stateMachine = loadStateMachine();
        return this.stateMachine;
    }

    public StateMachine stateMachine() {
        return stateMachine;
    }

    // ---------------- 字典（项目 / 任务组状态 / 任务状态 / 优先级 / 代码分支） ----------------

    public static final String DICT_PROJECT = "project";
    public static final String DICT_STAGE = "stage";
    public static final String DICT_TASK_STATUS = "task_status";
    public static final String DICT_PRIORITY = "priority";
    public static final String DICT_BRANCH = "branch";
    public static final String DICT_CATEGORY = "category";

    /** 允许用户自由新增/删除的字典类型。任务状态和优先级受 task 表的 CHECK 约束，只能改名改色。 */
    /**
     * 六类字典都允许新增/删除码值。
     * 任务状态与优先级原来受 task 表 CHECK 约束限制，005 迁移已经去掉约束，
     * 业务表只存字典 code，所以现在也能自由维护。
     */
    public boolean dictCanAdd(String kind) {
        return DICT_PROJECT.equals(kind) || DICT_STAGE.equals(kind)
                || DICT_TASK_STATUS.equals(kind) || DICT_PRIORITY.equals(kind)
                || DICT_BRANCH.equals(kind) || DICT_CATEGORY.equals(kind);
    }

    public java.util.Map<String, java.util.Map<String, Model.DictItem>> reloadDict() {
        java.util.Map<String, java.util.Map<String, Model.DictItem>> all = new java.util.HashMap<>();
        for (String kind : List.of(DICT_PROJECT, DICT_STAGE, DICT_TASK_STATUS,
                DICT_PRIORITY, DICT_BRANCH, DICT_CATEGORY)) {
            java.util.Map<String, Model.DictItem> m = new java.util.LinkedHashMap<>();
            // 缓存要含停用项：任务/任务组上还挂着停用的状态时，名字和颜色不能丢
            for (Model.DictItem it : dictAll(kind)) {
                m.put(it.code(), it);
            }
            all.put(kind, m);
        }
        this.dictCache = all;
        return all;
    }

    public List<Model.DictItem> dict(String kind) {
        return db.read(c -> dao.dictItems(c, kind, false));
    }

    /** 含已停用的全部字典项，设置页列表用（业务下拉仍只取启用的）。 */
    public List<Model.DictItem> dictAll(String kind) {
        return db.read(c -> dao.dictItems(c, kind, true));
    }

    /** 启用 / 停用（互斥）。停用后不再出现在业务下拉里，历史数据仍能显示原来的名字。 */
    public void setDictEnabled(long id, boolean enabled) {
        Model.DictItem it = db.read(c -> dao.findDict(c, id));
        if (it == null) {
            throw new DomainException("该配置项不存在");
        }
        if (it.archived() == !enabled) {
            return;
        }
        db.txVoid(c -> dao.archiveDict(c, id, !enabled));
        reloadDict();
    }

    public long createDict(String kind, String name, String color) {
        if (!dictCanAdd(kind)) {
            throw new DomainException("未知的配置类别：" + kind);
        }
        if (name == null || name.isBlank()) {
            throw new DomainException("名称不能为空");
        }
        String code = name.trim();
        long id = db.tx(c -> dao.insertDict(c, kind, code, code, color, nextSort(kind)));
        reloadDict();
        return id;
    }

    public void updateDict(long id, String name, String color, int sortNo) {
        if (name == null || name.isBlank()) {
            throw new DomainException("名称不能为空");
        }
        db.txVoid(c -> dao.updateDict(c, id, name.trim(), color, sortNo));
        reloadDict();
    }

    /** 删除字典项：真正从字典表里删掉，还在被业务数据引用时拒绝，避免把历史记录指空。 */
    public void deleteDict(long id) {
        Model.DictItem it = db.read(c -> dao.findDict(c, id));
        if (it == null) {
            throw new DomainException("该配置项不存在");
        }
        int used = db.read(c -> dao.dictUsage(c, it.kind(), it.code()));
        if (used > 0) {
            throw new DomainException("「" + it.name() + "」正在被 " + used + " 条数据使用，不能删除。"
                    + "可以改名、停用，或先把它从数据里换掉。");
        }
        db.txVoid(c -> dao.deleteDictRow(c, id));
        reloadDict();
    }

    private int nextSort(String kind) {
        int max = 0;
        for (Model.DictItem it : dictAll(kind)) {
            max = Math.max(max, it.sortNo());
        }
        return max + 10;
    }

    /** 取显示名：字典里有就用字典的，没有就回退到内置常量。 */
    public String dictName(String kind, String code, String fallback) {
        Model.DictItem it = dictCache == null ? null
                : dictCache.getOrDefault(kind, java.util.Map.of()).get(code);
        return it == null || it.name() == null || it.name().isBlank() ? fallback : it.name();
    }

    public String dictColor(String kind, String code, String fallback) {
        Model.DictItem it = dictCache == null ? null
                : dictCache.getOrDefault(kind, java.util.Map.of()).get(code);
        return it == null || it.color() == null || it.color().isBlank() ? fallback : it.color();
    }

    /** 任务状态 / 优先级的显示名与颜色。 */
    public String statusName(String code) {
        return dictName(DICT_TASK_STATUS, code, Statuses.label(code));
    }

    public String statusColor(String code) {
        return dictColor(DICT_TASK_STATUS, code, Statuses.color(code));
    }

    public String priorityColor(String code) {
        return dictColor(DICT_PRIORITY, code, "#8b95a5");
    }

    public String stageName(String code) {
        return dictName(DICT_STAGE, code, Statuses.folderStageLabel(code));
    }

    public String stageColor(String code) {
        return dictColor(DICT_STAGE, code, Statuses.folderStageColor(code));
    }

    /** 任务类别的显示名与颜色（字典里没有就直接显示原值）。 */
    public String categoryName(String code) {
        return dictName(DICT_CATEGORY, code, code == null || code.isBlank() ? "未分类" : code);
    }

    public String categoryColor(String code) {
        return dictColor(DICT_CATEGORY, code, "#8b95a5");
    }

    /** 名称反查 id（新建/编辑时下拉框选的是名称）。 */
    public Long dictIdByName(String kind, String name) {
        if (name == null || name.isBlank() || "（不指定）".equals(name)) {
            return null;
        }
        Model.DictItem it = db.read(c -> dao.findDictByName(c, kind, name));
        return it == null ? null : it.id();
    }

    // ---------------- 读 ----------------

    public List<Model.Task> tasks(String keyword) {
        return db.read(c -> dao.tasks(c, keyword));
    }

    /** 列表页主查询：名称 / 发布人 / 计划完成日期区间 / 状态 / 是否含已完成 / 排序。 */
    public List<Model.Task> tasks(TaskDao.Filter filter) {
        return db.read(c -> dao.tasks(c, filter));
    }

    /** 左侧各状态数量。不受"显示已完成"开关影响，但受其余筛选条件影响。 */
    public java.util.Map<String, Integer> statusCounts(TaskDao.Filter filter) {
        return db.read(c -> dao.statusCounts(c, filter));
    }

    public List<String> requesters() {
        return db.read(dao::requesters);
    }

    public List<String> owners() {
        return db.read(dao::owners);
    }

    public Model.Task task(long id) {
        return db.read(c -> dao.findTask(c, id));
    }

    /** 久未更新（且未完成）的任务，days 天为阈值。 */
    public List<Model.Task> staleTasks(int days) {
        return db.read(c -> dao.staleTasks(c, days));
    }

    /**
     * 把若干任务的计划完成日往后顺延 days 天。
     * 没填计划完成日的直接跳过（没有日期就没得顺延，返回实际改动条数）。
     */
    public int postponePlanEnd(List<Long> ids, int days) {
        if (ids == null || ids.isEmpty() || days == 0) {
            return 0;
        }
        int n = 0;
        for (Long id : ids) {
            Model.Task t = task(id);
            if (t == null || isBlank(t.planEnd())) {
                continue;
            }
            java.time.LocalDate d;
            try {
                d = java.time.LocalDate.parse(t.planEnd().trim());
            } catch (RuntimeException e) {
                continue;
            }
            updateTask(t.id(), t.title(), t.description(), t.priority(), t.requester(),
                    t.scheduledAt(), t.place(), d.plusDays(days).toString(), t.branchName(),
                    t.projectId() <= 0 ? null : t.projectId(), t.category());
            n++;
        }
        return n;
    }

    public List<Model.Folder> folders() {
        return db.read(dao::folders);
    }

    public Model.Folder folder(long id) {
        return db.read(c -> dao.findFolder(c, id));
    }

    /** 新建任务组：名称必填，负责人/时间/地点/发布人/所属项目可空，状态手工选（默认未开始）。 */
    public long createFolder(String name, String owner, String scheduledAt, String place,
                             String requester, Long projectId, String stage) {
        if (isBlank(name)) {
            throw new DomainException("任务组名称不能为空");
        }
        return db.tx(c -> dao.insertFolder(c, name.trim(), tn(owner), tn(scheduledAt), tn(place),
                tn(requester), projectId, isBlank(stage) ? "NEW" : stage));
    }

    /** 兼容不带负责人的老调用。 */
    public long createFolder(String name, String scheduledAt, String place, String requester,
                             Long projectId, String stage) {
        return createFolder(name, "", scheduledAt, place, requester, projectId, stage);
    }

    /**
     * 复制任务组：连组内任务一起复制（全部重新落回“待开始”，附件不复制）。
     * 按批次干活的人常常是“上一批复制一份改改就能用”，比重新建组再录入快得多。
     */
    public long duplicateFolder(long id) {
        Model.Folder src = folder(id);
        if (src == null) {
            throw new DomainException("任务组不存在或已被删除");
        }
        return db.tx(c -> {
            long newId = dao.insertFolder(c, src.name() + "（副本）", src.owner(), src.scheduledAt(),
                    src.place(), src.requester(),
                    src.projectId() == 0 ? null : src.projectId(), src.stage());
            List<Model.Task> tasks = dao.tasks(c, new TaskDao.Filter(
                    "", "", "", "", "", id, true, "created", false, "", "", false, false, ""));
            for (Model.Task t : tasks) {
                dao.insertTask(c, new TaskDao.NewTask(newId, null, t.title(), t.description(),
                        t.priority(), t.requester(), t.owner(), t.scheduledAt(), t.place(),
                        t.planEnd(), t.branchName(), t.category(), "TODO"));
            }
            return newId;
        });
    }

    /**
     * 编辑任务组。syncToTasks=true 时把新的时间/地点/发布人/项目覆盖到该任务组下的所有任务
     * （任务组代表这批任务的统一安排；个别任务要保留自己的值就别勾同步）。
     * 负责人是“批次负责人”，默认不覆盖任务上已有的负责人，要覆盖请单独勾选。
     */
    public void updateFolder(long id, String name, String owner, String scheduledAt, String place,
                             String requester, Long projectId, String stage, boolean syncToTasks,
                             boolean syncOwner) {
        if (isBlank(name)) {
            throw new DomainException("任务组名称不能为空");
        }
        String own = tn(owner);
        db.txVoid(c -> {
            dao.updateFolder(c, id, name.trim(), own, tn(scheduledAt), tn(place), tn(requester),
                    projectId, stage);
            if (syncToTasks) {
                dao.syncFolderToTasks(c, id, tn(scheduledAt), tn(place), tn(requester), projectId);
            }
            if (syncOwner && !own.isEmpty()) {
                dao.bulkOwner(c, dao.taskIdsOfFolder(c, id), own, com.taskflow.core.Times.now());
            }
        });
    }

    /** 兼容老调用（不带负责人）：保留库里的负责人，不能因为少传一个参数就把人清掉。 */
    public void updateFolder(long id, String name, String scheduledAt, String place,
                             String requester, Long projectId, String stage, boolean syncToTasks) {
        Model.Folder cur = folder(id);
        String keepOwner = cur == null || cur.owner() == null ? "" : cur.owner();
        updateFolder(id, name, keepOwner, scheduledAt, place, requester, projectId, stage,
                syncToTasks, false);
    }

    /**
     * 删除任务组：组里的任务一起删（进回收站，可逐条恢复），任务组本身归档。
     *
     * <p>以前是「组里还有任务就不许删」，用户明确要求改成一次确认后连任务一起删：
     * 删组本来就是收拾一批活，让人先把任务一条条移走纯属折腾。
     * 任务走软删，删错了还能在回收站里捞回来。
     */
    public void deleteFolder(long id) {
        Model.Folder f = folder(id);
        if (f == null) {
            throw new DomainException("任务组不存在或已删除");
        }
        db.txVoid(c -> {
            dao.softDeleteTasksInFolder(c, id);
            dao.archiveFolder(c, id);
        });
    }

    // ---------------- 任务组阶段自动同步 ----------------

    /** 阶段是否跟着组内任务状态自动走（设置里可关）。 */
    private boolean autoStage = true;

    public void setAutoStage(boolean on) {
        this.autoStage = on;
    }

    public boolean autoStage() {
        return autoStage;
    }

    /**
     * 按组内任务推导阶段：
     * 没有任务或全未开始 → NEW；有测试中/待验收 → TESTING；全部完成 → DONE；其余 → DOING。
     * 已取消的任务不参与判断。
     */
    public String deriveStage(long folderId) {
        List<Model.Task> ts = db.read(c -> dao.tasks(c, new TaskDao.Filter(
                "", "", "", "", "", folderId, true, "created", false, "", "", false, false, "")));
        boolean any = false;
        boolean allDone = true;
        boolean allNew = true;
        boolean testing = false;
        for (Model.Task t : ts) {
            if (Statuses.CANCELED.equals(t.status())) {
                continue;
            }
            any = true;
            if (!Statuses.DONE.equals(t.status())) {
                allDone = false;
            }
            if (!Statuses.TODO.equals(t.status()) && !Statuses.BLOCKED.equals(t.status())) {
                allNew = false;
            }
            if (Statuses.TESTING.equals(t.status()) || Statuses.WAIT_ACCEPT.equals(t.status())) {
                testing = true;
            }
        }
        if (!any || allNew) {
            return "NEW";
        }
        if (allDone) {
            return "DONE";
        }
        if (testing) {
            return "TESTING";
        }
        return "DOING";
    }

    /** 同步单个任务组阶段（自动同步关闭时不动）。返回是否真的改了。 */
    public boolean syncFolderStage(long folderId) {
        if (!autoStage || folderId <= 0) {
            return false;
        }
        Model.Folder f = folder(folderId);
        if (f == null) {
            return false;
        }
        String want = deriveStage(folderId);
        if (want.equals(f.stage())) {
            return false;
        }
        db.txVoid(c -> dao.updateFolderStage(c, folderId, want));
        return true;
    }

    /** 全量同步（启动或打开设置开关时用），返回改动的任务组数。 */
    public int syncAllFolderStages() {
        if (!autoStage) {
            return 0;
        }
        int n = 0;
        for (Model.Folder f : folders()) {
            String want = deriveStage(f.id());
            if (!want.equals(f.stage())) {
                long id = f.id();
                db.txVoid(c -> dao.updateFolderStage(c, id, want));
                n++;
            }
        }
        return n;
    }

    // ---------------- 任务组批量操作 ----------------

    /** 批量改任务组状态（阶段），状态必须来自设置里的任务组状态字典。 */
    public int bulkFolderStage(List<Long> ids, String stage) {
        if (ids == null || ids.isEmpty()) {
            throw new DomainException("先选中要处理的任务组");
        }
        boolean ok = false;
        for (Model.DictItem it : dict(DICT_STAGE)) {
            if (it.code().equals(stage)) {
                ok = true;
                break;
            }
        }
        if (!ok) {
            throw new DomainException("任务组状态不存在：" + stage);
        }
        return db.tx(c -> dao.bulkFolderStage(c, ids, stage));
    }

    /** 批量改任务组所属项目；syncTasks=true 时组内任务一起改。projectId 传 null = 清空项目。 */
    public int bulkFolderProject(List<Long> ids, Long projectId, boolean syncTasks) {
        if (ids == null || ids.isEmpty()) {
            throw new DomainException("先选中要处理的任务组");
        }
        return db.tx(c -> dao.bulkFolderProject(c, ids, projectId, syncTasks));
    }

    /** 批量删除（进回收站）结果：删掉几个组、连带进了回收站多少条任务。 */
    public record FolderDeleteResult(int deleted, int tasksDeleted) {
    }

    /**
     * 批量删除任务组：选中的组全部进回收站，组里的任务一起删（也进回收站，可逐条恢复）。
     *
     * <p>和单个删除同一条规矩——确认框里把「会连带删掉多少任务」说清楚，用户点了确认就直接删，
     * 不再出现“这批里有几个组因为还有任务被跳过”的半成功结果。
     */
    public FolderDeleteResult bulkDeleteFolders(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new DomainException("先选中要删除的任务组");
        }
        return db.tx(c -> {
            int deleted = 0;
            int tasks = 0;
            for (Long id : ids) {
                Model.Folder f = folder(id);
                if (f == null) {
                    continue;
                }
                tasks += dao.softDeleteTasksInFolder(c, id);
                dao.archiveFolder(c, id);
                deleted++;
            }
            return new FolderDeleteResult(deleted, tasks);
        });
    }

    /** 已删除（归档）的任务组，供回收站展示。 */
    public List<Model.Folder> archivedFolders() {        return db.read(dao::archivedFolders);
    }

    /** 从回收站恢复任务组。 */
    public void restoreFolder(long id) {
        db.txVoid(c -> dao.unarchiveFolder(c, id));
    }

    /**
     * 彻底删除已归档任务组。
     * 仅允许删除归档组，且组内不能有未删除任务；附件文件与记录一并清除。
     * 已软删任务和技术笔记不物理删除，由外键 SET NULL 解除与该组的关联。
     */
    public void permanentDeleteFolder(long id) {
        Boolean archived = db.read(c -> dao.isFolderArchived(c, id));
        if (archived == null || !archived) {
            throw new DomainException("只能彻底删除回收站中已删除的任务组");
        }
        int active = db.read(c -> dao.countActiveTasksInFolder(c, id));
        if (active > 0) {
            throw new DomainException("任务组下还有 " + active + " 个未删除任务，请先移走或删除后再彻底删除");
        }
        purgeAttachments(OWNER_FOLDER, id);
        db.txVoid(c -> dao.permanentDeleteFolder(c, id));
    }

    public List<Model.StatusLog> history(long taskId) {
        return db.read(c -> dao.statusLogs(c, taskId));
    }

    public List<Model.Round> rounds(long taskId) {
        return db.read(c -> dao.rounds(c, taskId));
    }

    public List<Model.Issue> issues(long taskId) {
        return db.read(c -> dao.issues(c, taskId));
    }

    public List<Model.Note> notes(long taskId) {
        return db.read(c -> dao.notes(c, taskId));
    }

    public int openIssueCount(long taskId) {
        return db.read(c -> dao.countOpenIssues(c, taskId));
    }

    // ---------------- 写 ----------------

    public long createTask(TaskDao.NewTask raw) {
        if (raw.title() == null || raw.title().isBlank()) {
            throw new DomainException("任务标题不能为空");
        }
        // 提交前统一去掉各文本字段前后的空格（描述只去首尾，内部换行保留）
        TaskDao.NewTask input = new TaskDao.NewTask(raw.folderId(), raw.projectId(),
                raw.title().trim(), trimOrNull(raw.description()), raw.priority(),
                tn(raw.requester()), tn(raw.owner()), tn(raw.scheduledAt()), tn(raw.place()),
                tn(raw.planEnd()), tn(raw.branch()), tn(raw.category()), raw.status());
        // 任务组的「安排时间 / 地点 / 发布人 / 所属项目」是任务属性的默认值：任务自己没填就继承任务组
        TaskDao.NewTask effective = input;
        if (input.folderId() != null) {
            final TaskDao.NewTask cur = input;
            Model.Folder f = db.read(c -> dao.findFolder(c, cur.folderId()));
            if (f != null) {
                String scheduled = isBlank(input.scheduledAt()) ? f.scheduledAt() : input.scheduledAt();
                String place = isBlank(input.place()) ? f.place() : input.place();
                String requester = isBlank(input.requester()) ? f.requester() : input.requester();
                // 负责人同理：任务自己没指派就跟着任务组的负责人走，避免建完一批全是“未指派”
                String owner = isBlank(input.owner()) ? f.owner() : input.owner();
                Long projectId = input.projectId() == null ? f.projectId() : input.projectId();
                effective = new TaskDao.NewTask(input.folderId(), projectId, input.title(),
                        input.description(), input.priority(), requester, owner, scheduled,
                        place, input.planEnd(), input.branch(), input.category(), input.status());
            }
        }
        TaskDao.NewTask in = effective;
        long id = db.tx(c -> dao.insertTask(c, in));
        if (in.folderId() != null) {
            syncFolderStage(in.folderId());
        }
        return id;
    }

    /**
     * 一键复制任务：只复制可编辑的业务字段（标题加“-副本”），
     * 状态重置为待开始，不复制流转记录、测试轮次、问题、附件与实际完成信息。
     */
    public long duplicateTask(long id) {
        Model.Task src = task(id);
        if (src == null) {
            throw new DomainException("任务不存在或已删除");
        }
        String baseTitle = src.title() == null ? "未命名任务" : src.title();
        String copyTitle = baseTitle + "-副本";
        if (copyTitle.length() > 120) {
            copyTitle = copyTitle.substring(0, 120);
        }
        TaskDao.NewTask copy = new TaskDao.NewTask(
                src.folderId() == 0 ? null : src.folderId(),
                src.projectId() == 0 ? null : src.projectId(),
                copyTitle,
                src.description(),
                isBlank(src.priority()) ? "P2" : src.priority(),
                src.requester(),
                src.owner(),
                src.scheduledAt(),
                src.place(),
                src.planEnd(),
                src.branchName(),
                src.category(),
                "TODO");
        return createTask(copy);
    }

    /** 编辑任务基本属性。状态不能从这里改，必须走 changeStatus。 */
    public void updateTask(long id, String title, String description, String priority,
                           String requester, String scheduledAt, String place,
                           String planEnd, String branch, Long projectId, String category) {
        if (isBlank(title)) {
            throw new DomainException("任务标题不能为空");
        }
        db.txVoid(c -> dao.updateTaskFields(c, id, title.trim(), trimOrNull(description), priority,
                tn(requester), tn(scheduledAt), tn(place), tn(planEnd), tn(branch), projectId,
                tn(category)));
    }

    /** 计划开始日：只填计划完成日的任务在时间线上只能画一格，单独维护这一段。 */
    public void setPlanStart(long id, String planStart) {
        Model.Task t = task(id);
        if (t == null) {
            throw new DomainException("任务不存在：#" + id);
        }
        String v = tn(planStart);
        if (!v.isEmpty() && v.length() >= 10) {
            String end = t.planEnd() == null ? "" : t.planEnd().trim();
            if (end.length() >= 10 && v.compareTo(end) > 0) {
                throw new DomainException("计划开始日不能晚于计划完成日（" + end + "）");
            }
        }
        db.txVoid(c -> dao.updatePlanStart(c, id, v));
    }

    /** 任务的计划开始日，没填返回空串。 */
    public String planStart(long id) {
        Model.Task t = task(id);
        return t == null || t.planStart() == null ? "" : t.planStart();
    }

    /** 不带类别的旧调用（类别保持不变）。 */
    public void updateTask(long id, String title, String description, String priority,
                           String requester, String scheduledAt, String place,
                           String planEnd, String branch, Long projectId) {
        Model.Task old = task(id);
        updateTask(id, title, description, priority, requester, scheduledAt, place, planEnd,
                branch, projectId, old == null ? "" : old.category());
    }

    // ---- 附件：任务组和任务都支持多个附件 ----

    public static final String OWNER_FOLDER = "folder";
    public static final String OWNER_TASK = "task";

    /** 数据目录（库文件所在目录），列宽/界面偏好这类本地设置都写在这里。 */
    public java.nio.file.Path dataDir() {
        return db.file().getParent();
    }

    // ---- 全局搜索 / 批量顺延 ----

    /** 全局搜索结果：任务和任务组分开给，界面上分两段展示。 */
    public record Hits(List<Model.Task> tasks, List<Model.Folder> folders) {
        public boolean empty() {
            return tasks.isEmpty() && folders.isEmpty();
        }
    }

    /** 一条关键字同时搜任务和任务组，各取前 50 条，按最近更新排在前面。 */
    public Hits search(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return new Hits(List.of(), List.of());
        }
        String kw = keyword.trim();
        return db.read(c -> new Hits(dao.searchAll(c, kw, 50), dao.searchFolders(c, kw, 50)));
    }

    /** 批量顺延计划完成日（正数往后推、负数往前挪）。返回实际改到条数。 */
    public int bulkPostpone(List<Long> ids, int days) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        if (days == 0) {
            throw new DomainException("顺延天数不能是 0");
        }
        if (Math.abs(days) > 365) {
            throw new DomainException("一次最多顺延 365 天");
        }
        String now = Times.now();
        return db.tx(c -> dao.bulkPostpone(c, ids, days, now));
    }

    /** 批量把计划完成日统一改成某天（排期对齐）。返回实际改到条数。 */
    public int bulkSetPlanEnd(List<Long> ids, String date) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        if (date == null || date.isBlank()) {
            throw new DomainException("请选择计划完成日");
        }
        java.time.LocalDate d;
        try {
            d = java.time.LocalDate.parse(date.trim());
        } catch (RuntimeException e) {
            throw new DomainException("日期格式不对，应为 yyyy-MM-dd");
        }
        String now = Times.now();
        String v = d.toString();
        return db.tx(c -> dao.bulkSetPlanEnd(c, ids, v, now));
    }

    /**
     * 批量设置计划开始日。返回实际改动条数；若有任务因「开始晚于它的计划完成日」被跳过，
     * skipped 会带回数量，让界面能说实话，而不是假装全改了。
     */
    public int bulkSetPlanStart(List<Long> ids, String date, int[] skipped) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        if (date == null || date.isBlank()) {
            throw new DomainException("请选择计划开始日");
        }
        java.time.LocalDate d;
        try {
            d = java.time.LocalDate.parse(date.trim());
        } catch (RuntimeException e) {
            throw new DomainException("日期格式不对，应为 yyyy-MM-dd");
        }
        String now = Times.now();
        String v = d.toString();
        return db.tx(c -> {
            int n = dao.bulkSetPlanStart(c, ids, v, now);
            if (skipped != null && skipped.length > 0) {
                skipped[0] = ids.size() - n;
            }
            return n;
        });
    }

    /** 今天到期的未完成任务数（计划完成 = 今天，未完成也未取消）。 */
    public int dueTodayCount() {
        String today = java.time.LocalDate.now().toString();
        return db.read(c -> {
            try (java.sql.PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*) FROM task WHERE is_deleted = 0"
                    + " AND substr(COALESCE(plan_end,''),1,10) = ?"
                    + " AND status NOT IN ('DONE','CANCELED')")) {
                ps.setString(1, today);
                try (java.sql.ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    /** 附件落盘目录：数据目录下的 attachments（不存在就建）。 */
    public Path attachmentsDir() {
        Path dir = db.file().getParent().resolve("attachments");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new DomainException("创建附件目录失败: " + e.getMessage(), e);
        }
        return dir;
    }

    /** 上传一个附件：原始文件复制进数据目录，原文件删了也不影响。返回新附件。 */
    public Model.Attachment addAttachment(String ownerKind, long ownerId, Path src) {
        if (!Files.isRegularFile(src)) {
            throw new DomainException("文件不存在或不是文件: " + src);
        }
        String name = src.getFileName().toString();
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) {
            ext = name.substring(dot);
        }
        String stored = ownerKind + "-" + ownerId + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + ext;
        try {
            Files.copy(src, attachmentsDir().resolve(stored), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new DomainException("复制附件失败: " + e.getMessage(), e);
        }
        long size = 0;
        try {
            size = Files.size(attachmentsDir().resolve(stored));
        } catch (IOException ignored) {
            // 拿不到大小就当 0，不影响附件本身
        }
        String now = Times.now();
        long finalSize = size;
        return db.tx(c -> new Model.Attachment(
                dao.insertAttachment(c, ownerKind, ownerId, name, stored, finalSize, now),
                ownerKind, ownerId, name, stored, finalSize, now));
    }

    public List<Model.Attachment> attachments(String ownerKind, long ownerId) {
        return db.read(c -> dao.attachments(c, ownerKind, ownerId));
    }

    // ---------------- 通知历史 ----------------

    /** 记一条“弹过的提醒”，让错过的提醒事后还能翻回来。 */
    public void logNotify(long taskId, String kind, String message) {
        final String k = kind == null ? "" : kind;
        final String m = message == null ? "" : message;
        try {
            db.txVoid(c -> dao.insertNotify(c, taskId, k, m, Times.now()));
        } catch (RuntimeException ignore) {
            // 记历史失败不能影响提醒本身弹出来
        }
    }

    public List<TaskDao.NotifyRow> recentNotifications(int limit) {
        return db.read(c -> dao.recentNotify(c, limit));
    }

    // ---------------- 附件中心 / 孤儿文件 ----------------

    public List<Model.Attachment> allAttachments() {
        return db.read(dao::allAttachments);
    }

    /**
     * 磁盘上存在、但数据库里没有登记的文件。
     *
     * <p>正常流程不该有：附件删了只是软标记、文件保留；只有“业务记录被物理删除”
     * 或复制文件后写库失败，才会留下这种没人认领的文件。
     */
    public List<java.nio.file.Path> strayAttachmentFiles() {
        java.util.Set<String> known = new java.util.HashSet<>(db.read(dao::allStoredNames));
        java.util.List<java.nio.file.Path> out = new java.util.ArrayList<>();
        java.nio.file.Path dir = attachmentsDir();
        if (!java.nio.file.Files.isDirectory(dir)) {
            return out;
        }
        try (java.util.stream.Stream<java.nio.file.Path> s = java.nio.file.Files.list(dir)) {
            s.filter(java.nio.file.Files::isRegularFile).forEach(p -> {
                if (!known.contains(p.getFileName().toString())) {
                    out.add(p);
                }
            });
        } catch (java.io.IOException ignore) {
            // 目录读不了就当没有孤儿，不打断界面
        }
        out.sort(java.util.Comparator.comparing(p -> p.getFileName().toString()));
        return out;
    }

    /** 删掉孤儿文件，返回实际删除个数。 */
    public int deleteStrayAttachmentFiles() {
        int n = 0;
        for (java.nio.file.Path p : strayAttachmentFiles()) {
            try {
                java.nio.file.Files.deleteIfExists(p);
                n++;
            } catch (java.io.IOException ignore) {
                // 被占用就跳过，下次再清
            }
        }
        return n;
    }

    /**
     * 数据库里还登记着、磁盘上文件已经不见了的附件。
     *
     * <p>和孤儿文件正好相反：孤儿是「有文件没记录」，这里是「有记录没文件」。
     * 换机器只拷了数据库没拷 attachments 目录、手工误删、杀软隔离都会造成这种记录，
     * 界面上不点开根本看不出来，所以附件中心要把它们单独点出来。
     */
    public List<Model.Attachment> missingAttachments() {
        List<Model.Attachment> out = new java.util.ArrayList<>();
        for (Model.Attachment a : allAttachments()) {
            if (!java.nio.file.Files.isRegularFile(attachmentFile(a))) {
                out.add(a);
            }
        }
        return out;
    }

    /** 清掉文件已经不在的附件记录本身（只删登记行，不动磁盘）。返回删除条数。 */
    public int deleteMissingAttachmentRecords(List<Model.Attachment> rows) {
        int n = 0;
        for (Model.Attachment a : rows) {
            try {
                db.txVoid(c -> dao.deleteAttachmentRow(c, a.id()));
                n++;
            } catch (RuntimeException ignore) {
                // 单条失败不影响其它，下次再清
            }
        }
        return n;
    }

    // ---------------- 检查清单 ----------------

    public List<Model.Check> checks(long taskId) {
        return db.read(c -> dao.checks(c, taskId));
    }

    public long addCheck(long taskId, String title) {
        String t = title == null ? "" : title.trim();
        if (t.isEmpty()) {
            throw new DomainException("清单内容不能为空");
        }
        if (t.length() > 200) {
            throw new DomainException("清单内容太长（最多 200 字）");
        }
        String now = Times.now();
        return db.tx(c -> dao.insertCheck(c, taskId, t, now));
    }

    public void setCheckDone(long checkId, boolean done) {
        db.txVoid(c -> dao.setCheckDone(c, checkId, done));
    }

    public void deleteCheck(long checkId) {
        db.txVoid(c -> dao.deleteCheck(c, checkId));
    }

    /** 列表页用：任务 id → {总数, 已完成数}。 */
    public java.util.Map<Long, int[]> checkProgress() {
        return db.read(dao::checkProgress);
    }

    // ---------------- 单条任务提醒 ----------------

    /** 规范化提醒时间：接受 2026-12-24 09:00 / 2026-12-24 9:00 / 2026-12-24。 */
    public static String normalizeRemindAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String s = raw.trim().replace('T', ' ').replace('/', '-');
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:\\s+(\\d{1,2}):(\\d{2}))?$").matcher(s);
        if (!m.matches()) {
            throw new DomainException("提醒时间格式应为 2026-12-24 09:00 或 2026-12-24");
        }
        try {
            java.time.LocalDate d = java.time.LocalDate.of(Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            int hh = m.group(4) == null ? 9 : Integer.parseInt(m.group(4));
            int mm = m.group(5) == null ? 0 : Integer.parseInt(m.group(5));
            if (hh > 23 || mm > 59) {
                throw new DomainException("提醒时间的小时/分钟超出范围");
            }
            return String.format("%s %02d:%02d", d, hh, mm);
        } catch (java.time.DateTimeException e) {
            throw new DomainException("提醒时间不是有效日期");
        }
    }

    public void setRemind(long taskId, String at, String note) {
        String norm = normalizeRemindAt(at);
        String now = Times.now();
        db.txVoid(c -> dao.setRemind(c, taskId, norm, note, now));
    }

    public String remindAt(long taskId) {
        return db.read(c -> dao.remindAt(c, taskId));
    }

    public java.util.Map<Long, String> remindMap() {
        return db.read(dao::remindMap);
    }

    /** 到点未提醒的任务（按提醒时间升序）；now 传空则用当前时间。 */
    public List<Model.Task> dueReminders(String now) {
        String at = now == null || now.isBlank() ? Times.now() : now;
        List<Long> ids = db.read(c -> dao.dueRemindTaskIds(c, at));
        List<Model.Task> out = new java.util.ArrayList<>();
        for (Long id : ids) {
            Model.Task t = db.read(c -> dao.findTask(c, id));
            if (t != null) {
                out.add(t);
            }
        }
        return out;
    }

    public void markRemindFired(long taskId) {
        String now = Times.now();
        db.txVoid(c -> dao.markRemindFired(c, taskId, now));
    }

    /** 任务被彻底删除时清掉提醒行，避免残留。 */
    public void dropRemind(long taskId) {
        db.txVoid(c -> dao.deleteRemind(c, taskId));
    }

    // ---------------- 任务模板 ----------------

    public List<Model.Template> templates() {
        return db.read(dao::templates);
    }

    public long saveTemplate(Model.Template t) {
        if (t.name() == null || t.name().isBlank()) {
            throw new DomainException("模板名称不能为空");
        }
        if (t.title() == null || t.title().isBlank()) {
            throw new DomainException("模板里的任务标题不能为空");
        }
        String now = Times.now();
        return db.tx(c -> dao.insertTemplate(c, t, now));
    }

    public void deleteTemplate(long id) {
        db.txVoid(c -> dao.deleteTemplate(c, id));
    }

    /** 按模板建任务（含预置清单），返回新任务 id。 */
    public long createFromTemplate(long templateId, Long folderId, String me) {
        Model.Template tpl = null;
        for (Model.Template t : templates()) {
            if (t.id() == templateId) {
                tpl = t;
                break;
            }
        }
        if (tpl == null) {
            throw new DomainException("模板不存在，可能已被删除");
        }
        String planEnd = tpl.offsetDays() == 0 ? ""
                : java.time.LocalDate.now().plusDays(tpl.offsetDays()).toString();
        TaskDao.NewTask raw = new TaskDao.NewTask(folderId, null,
                tpl.title(), tpl.description(), tpl.priority(),
                tpl.requester() == null || tpl.requester().isBlank() ? me : tpl.requester(),
                tpl.owner(), "", "", planEnd, "", tpl.category(), Statuses.TODO);
        long taskId = createTask(raw);
        for (String line : tpl.checks().split("\\r?\\n")) {
            String s = line.trim();
            if (!s.isEmpty()) {
                addCheck(taskId, s);
            }
        }
        return taskId;
    }

    // ---------------- 保存的筛选视图 ----------------

    public List<Model.FilterView> filterViews() {
        return db.read(dao::filterViews);
    }

    public long saveFilterView(String name, java.util.Map<String, String> spec) {
        if (name == null || name.isBlank()) {
            throw new DomainException("视图名称不能为空");
        }
        String now = Times.now();
        String encoded = encodeSpec(spec);
        return db.tx(c -> dao.insertFilterView(c, name.trim(), encoded, now));
    }

    public void deleteFilterView(long id) {
        db.txVoid(c -> dao.deleteFilterView(c, id));
    }

    /** 把 key=value&key=value 解回 Map；转义规则见 encodeSpec。 */
    public static java.util.Map<String, String> decodeSpec(String spec) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        if (spec == null || spec.isEmpty()) {
            return out;
        }
        StringBuilder cur = new StringBuilder();
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (int i = 0; i < spec.length(); i++) {
            char ch = spec.charAt(i);
            if (ch == '\\' && i + 1 < spec.length()) {
                cur.append(spec.charAt(++i));
            } else if (ch == '&') {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        parts.add(cur.toString());
        for (String p : parts) {
            int eq = p.indexOf('=');
            if (eq > 0) {
                out.put(p.substring(0, eq), p.substring(eq + 1));
            }
        }
        return out;
    }

    public static String encodeSpec(java.util.Map<String, String> spec) {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : spec.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=').append(
                    e.getValue().replace("\\", "\\\\").replace("&", "\\&").replace("=", "\\="));
        }
        return sb.toString();
    }


    /** 任务 id → 附件文件名列表（列表页“附件”列与提示用）。 */
    public java.util.Map<Long, List<String>> attachmentNames(String ownerKind) {
        return db.read(c -> {
            java.util.Map<Long, List<String>> out = new java.util.HashMap<>();
            for (Model.Attachment a : dao.attachmentsOfKind(c, ownerKind)) {
                out.computeIfAbsent(a.ownerId(), k -> new java.util.ArrayList<>()).add(a.fileName());
            }
            return out;
        });
    }

    /** 附件的实际磁盘位置。 */
    public Path attachmentFile(Model.Attachment a) {
        return attachmentsDir().resolve(a.stored());
    }

    /**
     * 从附件列表移除：只打移除标记并保留磁盘文件，不做物理删除。
     * 任务/任务组本身也是软删除，附件是用户的原始资料，误移除后仍可从数据目录找回。
     */
    public void removeAttachment(long id) {
        db.txVoid(c -> dao.markAttachmentRemoved(c, id, Times.now()));
    }

    /**
     * 物理删除业务记录时才调用：删掉该记录下的全部附件行（含界面已移除的），
     * 并尽力删除磁盘文件。数据库行先在事务里删除，文件在事务提交后清理，
     * 即使个别文件被占用删不掉，也只会留下磁盘垃圾，不会让数据库回滚出“已删行但文件还在”的不一致。
     */
    public void purgeAttachments(String ownerKind, long ownerId) {
        List<String> stored = db.read(c -> dao.allAttachmentStoredNames(c, ownerKind, ownerId));
        db.txVoid(c -> dao.deleteAttachmentsByOwner(c, ownerKind, ownerId));
        Path dir = attachmentsDir();
        for (String name : stored) {
            if (name == null || name.isBlank()) {
                continue;
            }
            try {
                Files.deleteIfExists(dir.resolve(name));
            } catch (IOException ignored) {
                // 文件被占用或无权限时保留文件，不影响业务记录的物理删除
            }
        }
    }

    public void deleteTask(long taskId) {
        long[] f = new long[1];
        db.txVoid(c -> {
            Model.Task t = dao.findTask(c, taskId);
            if (t != null) {
                f[0] = t.folderId();
            }
            dao.softDelete(c, taskId);
        });
        syncFolderStage(f[0]);
    }

    // ---------------- 回收站 ----------------

    public List<Model.DeletedTask> deletedTasks(String keyword) {
        return db.read(c -> dao.deletedTasks(c, keyword, 500));
    }

    public int deletedTaskCount() {
        return db.read(dao::countDeletedTasks);
    }

    /**
     * 恢复已删除任务。返回是否真的恢复了：
     * 任务已经被彻底删除、或 id 根本不存在时返回 false，
     * 调用方不能一律按“成功”提示用户。
     */
    public boolean restoreTask(long taskId) {
        long[] f = new long[1];
        int[] touched = new int[1];
        db.txVoid(c -> {
            touched[0] = dao.restoreTask(c, taskId, Times.now());
            if (touched[0] > 0) {
                // 恢复后重新算组阶段（刚恢复的任务多半是未完成，组就不能还是“已完成”）
                Model.Task t = dao.findTask(c, taskId);
                if (t != null) {
                    f[0] = t.folderId();
                }
            }
        });
        if (touched[0] > 0) {
            syncFolderStage(f[0]);
        }
        return touched[0] > 0;
    }

    /**
     * 彻底删除任务：先清附件记录与磁盘文件，再物理删主记录（子表由外键级联）。
     * 不可恢复，调用方必须做二次确认。
     */
    public void permanentDeleteTask(long taskId) {
        purgeAttachments(OWNER_TASK, taskId);
        db.txVoid(c -> {
            // 清单是任务的从属数据，物理删除时一起清，别留下孤儿行
            dao.deleteChecksByTask(c, taskId);
            dao.permanentDeleteTask(c, taskId);
        });
    }

    /**
     * 清空回收站：彻底删掉所有已删除任务，再把能彻底删的已归档任务组一起删掉。
     * 返回 {任务数, 删掉的任务组数, 没删掉的组数（组里还有没删的任务）}。
     * 不可恢复，调用方必须先做二次确认。
     */
    public int[] emptyRecycleBin() {
        int tasks = 0;
        while (true) {
            // deletedTasks 有查询上限，删完一批再取一批，直到取空
            List<Model.DeletedTask> batch = deletedTasks("");
            if (batch.isEmpty()) {
                break;
            }
            int done = 0;
            for (Model.DeletedTask t : batch) {
                try {
                    permanentDeleteTask(t.id());
                    done++;
                } catch (RuntimeException ignored) {
                    // 附件文件删不掉之类的个别失败：跳过，下一轮再看它还在不在
                }
            }
            tasks += done;
            if (done == 0) {
                // 一条都删不动就别死循环了，剩下的交给用户手工处理
                break;
            }
        }
        int folders = 0;
        int skipped = 0;
        for (Model.Folder f : archivedFolders()) {
            try {
                permanentDeleteFolder(f.id());
                folders++;
            } catch (RuntimeException ignored) {
                skipped++;
            }
        }
        return new int[]{tasks, folders, skipped};
    }

    /**
     * 状态流转唯一入口。
     * 事务里做三件事：改 task.status（含时间联动）→ 写 task_status_log → 按动作做联动
     * （进入提测自动开新一轮；进入修复即返工，返工计数 +1）。
     */
    public void changeStatus(long taskId, String action, String remark) {
        long[] folderRef = new long[1];
        db.txVoid(c -> {
            Model.Task task = dao.findTask(c, taskId);
            if (task == null) {
                throw new DomainException("任务不存在或已删除");
            }
            folderRef[0] = task.folderId();
            Model.Transition t = stateMachine.resolve(task.status(), action);

            if (t.needRemark() && isBlank(remark)) {
                throw new com.taskflow.core.NeedRemarkException("「" + t.label() + "」必须填写原因");
            }

            if (Statuses.DONE.equals(t.to())) {
                int open = dao.countOpenIssues(c, taskId);
                if (open > 0 && isBlank(remark)) {
                    throw new com.taskflow.core.NeedRemarkException(
                            "还有 " + open + " 个问题未关闭；若确认完成，请填写理由");
                }
            }

            String now = Times.now();
            dao.updateStatus(c, taskId, t.to(), now);
            dao.insertStatusLog(c, taskId, task.status(), t.to(), action, remark, now);

            if (Statuses.FIXING.equals(t.to())) {
                dao.increaseRework(c, taskId);
            }
            // 只要进入"测试中"就开一轮提测：首次提测、修复后再次提测都算
            if (Statuses.TESTING.equals(t.to())) {
                dao.insertRound(c, taskId, dao.nextRoundNo(c, taskId), now);
            }
            // 从测试中离开，就把那一轮的结果落下来：否则「第 1 轮」永远挂着「测试中」
            if (Statuses.TESTING.equals(task.status())) {
                if (Statuses.WAIT_ACCEPT.equals(t.to())) {
                    dao.closePendingRound(c, taskId, "PASS");
                } else if (Statuses.FIXING.equals(t.to())) {
                    dao.closePendingRound(c, taskId, "FAIL");
                } else {
                    // 阻塞 / 终止也算离开测试：这一轮没测完，落「未完成」，别挂着假装还在测
                    dao.closePendingRound(c, taskId, "ABORTED");
                }
            }
        });
        syncFolderStage(folderRef[0]);
        spawnNextIfRecurring(taskId);
    }

    /**
     * 右键"标记"直接改状态：不走状态机规则，只把台账纠正过来。
     * 仍然写一条流转记录（action=MARK），并做必要的联动：
     * 进入修复按返工 +1，进入测试自动开一轮提测（否则后面记不了测试问题）。
     */
    public void markStatus(long taskId, String to, String remark) {
        long[] folderRef = new long[1];
        db.txVoid(c -> {
            Model.Task task = dao.findTask(c, taskId);
            if (task == null) {
                throw new DomainException("任务不存在或已删除");
            }
            folderRef[0] = task.folderId();
            if (to == null || to.isBlank() || to.equals(task.status())) {
                return;
            }
            String now = Times.now();
            dao.updateStatus(c, taskId, to, now);
            dao.insertStatusLog(c, taskId, task.status(), to, "MARK",
                    isBlank(remark) ? "右键标记" : remark, now);
            if (Statuses.FIXING.equals(to)) {
                dao.increaseRework(c, taskId);
            }
            if (Statuses.TESTING.equals(to)) {
                dao.insertRound(c, taskId, dao.nextRoundNo(c, taskId), now);
            }
            if (Statuses.TESTING.equals(task.status())) {
                if (Statuses.WAIT_ACCEPT.equals(to)) {
                    dao.closePendingRound(c, taskId, "PASS");
                } else if (Statuses.FIXING.equals(to)) {
                    dao.closePendingRound(c, taskId, "FAIL");
                } else {
                    dao.closePendingRound(c, taskId, "ABORTED");
                }
            }
        });
        syncFolderStage(folderRef[0]);
        spawnNextIfRecurring(taskId);
    }

    /** 手工判定某一轮的结果（部分通过只能人来定）。 */
    public void setRoundResult(long roundId, String result) {
        if (result == null || result.isBlank()) {
            throw new DomainException("结果不能为空");
        }
        db.txVoid(c -> dao.updateRoundResult(c, roundId, result));
    }

    /** 记这一轮谁测的、在哪测的（空字符串表示清掉）。 */
    public void setRoundTester(long roundId, String tester, String env) {
        db.txVoid(c -> dao.updateRoundTester(c, roundId, tester, env));
    }

    /** 有多少轮「任务都验收/完成了，却还空着结果」——这些能安全补记成通过。 */
    public int pendingRoundsOfClosedTasks() {
        return db.tx(c -> dao.countBackfillRounds(c));
    }

    /** 把上面那些轮次补记成通过；中间几轮当时过没过无从得知，不动。 */
    public int backfillRoundsOfClosedTasks() {
        return db.tx(c -> dao.backfillPassedRounds(c));
    }

    /** 按状态历史能确定、但还空着结果的轮次有几条。 */
    public int calibratableRounds() {
        return db.tx(c -> dao.roundResultPlan(c).size());
    }

    /** 按状态历史把那些轮次的结果写实（→待验收=通过，→修复中=不通过）。 */
    public int calibrateRoundResults() {
        return db.tx(c -> {
            java.util.Map<Long, String> plan = dao.roundResultPlan(c);
            return dao.applyRoundResultPlan(c, plan);
        });
    }

    // ---------------- 循环任务 ----------------

    public static final String RECUR_NONE = "NONE";

    public static final java.util.List<String> RECUR_RULES =
            java.util.List.of("NONE", "DAILY", "WEEKLY", "MONTHLY", "QUARTERLY", "YEARLY");

    public static String recurLabel(String rule) {
        if (rule == null) {
            return "不重复";
        }
        switch (rule.trim().toUpperCase()) {
            case "DAILY": return "每天";
            case "WEEKLY": return "每周";
            case "MONTHLY": return "每月";
            case "QUARTERLY": return "每季度";
            case "YEARLY": return "每年";
            default: return "不重复";
        }
    }

    /** 设定或取消重复规则：传空 / NONE 即取消。 */
    public void setRecur(long taskId, String rule) {
        String r = rule == null ? "" : rule.trim().toUpperCase();
        if (r.isEmpty()) {
            r = RECUR_NONE;
        }
        final String v = r;
        db.txVoid(c -> dao.setRecur(c, taskId, v));
    }

    public String recurRule(long taskId) {
        return db.read(c -> dao.recurRule(c, taskId));
    }

    private static java.time.LocalDate recurAdvance(java.time.LocalDate d, String rule) {
        switch (rule.trim().toUpperCase()) {
            case "DAILY": return d.plusDays(1);
            case "WEEKLY": return d.plusWeeks(1);
            case "MONTHLY": return d.plusMonths(1);
            case "QUARTERLY": return d.plusMonths(3);
            case "YEARLY": return d.plusYears(1);
            default: return d;
        }
    }

    /**
     * 完成一条循环任务后自动生成下一次：计划完成日按规则顺推，
     * 如果推出来已经是过去（拖了很久才完成），就一直推到不早于今天。
     *
     * <p>返回新任务 id；不是循环任务 / 还没完成 / 今天已经生成过，都返回 0。
     */
    public long spawnNextIfRecurring(long taskId) {
        Model.Task t = task(taskId);
        if (t == null || !Statuses.DONE.equals(t.status())) {
            return 0;
        }
        String rule = recurRule(taskId);
        if (isBlank(rule) || RECUR_NONE.equalsIgnoreCase(rule)) {
            return 0;
        }
        java.time.LocalDate today = java.time.LocalDate.now();
        String spawnedAt = db.read(c -> dao.recurDoneAt(c, taskId));
        if (spawnedAt != null && spawnedAt.startsWith(today.toString())) {
            return 0; // 今天已经生成过一条，别重复堆任务
        }
        java.time.LocalDate base = null;
        if (!isBlank(t.planEnd()) && t.planEnd().length() >= 10) {
            try {
                base = java.time.LocalDate.parse(t.planEnd().substring(0, 10));
            } catch (RuntimeException ignore) {
                base = null;
            }
        }
        if (base == null) {
            base = today;
        }
        java.time.LocalDate next = recurAdvance(base, rule);
        int guard = 0;
        while (next.isBefore(today) && guard++ < 400) {
            next = recurAdvance(next, rule);
        }
        long newId = createTask(new TaskDao.NewTask(
                t.folderId(), t.projectId() == 0 ? null : t.projectId(), t.title(), t.description(),
                t.priority(), t.requester(), t.owner(), "", t.place(), next.toString(),
                t.branchName(), t.category()));
        setRecur(newId, rule);
        db.txVoid(c -> dao.setRecurDoneAt(c, taskId, Times.now()));
        return newId;
    }

    // ---------------- 流转规则（设置页维护） ----------------

    /** 全部流转规则（含停用），供设置页表格展示。 */
    public List<Model.TransitionRule> transitionRules() {
        return db.read(dao::listTransitionRules);
    }

    /** 可作为源/目标状态的码值：任务状态字典（含停用项）+ 内置状态，去重。 */
    public java.util.Set<String> statusCodesForTransition() {
        java.util.LinkedHashSet<String> codes = new java.util.LinkedHashSet<>();
        for (Model.DictItem d : dictAll(DICT_TASK_STATUS)) {
            codes.add(d.code());
        }
        for (String s : Statuses.BOARD) {
            codes.add(s);
        }
        codes.add(Statuses.BLOCKED);
        codes.add(Statuses.CANCELED);
        return codes;
    }

    /**
     * 上移 / 下移一条流转规则：按当前显示顺序整理成 10、20、30…，
     * 详情页操作按钮的先后顺序就跟着变。
     */
    public boolean moveTransition(String fromStatus, String action, int delta) {
        java.util.List<Model.TransitionRule> list = new java.util.ArrayList<>(transitionRules());
        int i = -1;
        for (int k = 0; k < list.size(); k++) {
            if (list.get(k).fromStatus().equals(fromStatus) && list.get(k).action().equals(action)) {
                i = k;
                break;
            }
        }
        if (i < 0) {
            return false;
        }
        int j = i + delta;
        if (j < 0 || j >= list.size()) {
            return false;
        }
        java.util.Collections.swap(list, i, j);
        db.txVoid(c -> {
            for (int k = 0; k < list.size(); k++) {
                Model.TransitionRule r = list.get(k);
                Model.TransitionRule updated = new Model.TransitionRule(r.fromStatus(), r.action(),
                        r.toStatus(), r.label(), r.needRemark(), r.enabled(), (k + 1) * 10, null);
                dao.updateTransition(c, r.fromStatus(), r.action(), updated);
            }
        });
        reloadStateMachine();
        return true;
    }

    /** 直接把顺序整体归一成 10、20、30…（老数据 sort_no 都是 0 时清一下）。 */
    public void normalizeTransitionOrder() {
        java.util.List<Model.TransitionRule> list = transitionRules();
        db.txVoid(c -> {
            for (int k = 0; k < list.size(); k++) {
                Model.TransitionRule r = list.get(k);
                if (r.sortNo() == (k + 1) * 10) {
                    continue;
                }
                Model.TransitionRule updated = new Model.TransitionRule(r.fromStatus(), r.action(),
                        r.toStatus(), r.label(), r.needRemark(), r.enabled(), (k + 1) * 10, null);
                dao.updateTransition(c, r.fromStatus(), r.action(), updated);
            }
        });
    }

    /**
     * 新增或更新一条流转规则。oldFrom/oldAction 为 null 表示新增；
     * 否则按旧主键更新（源状态和动作编码本身也允许修改）。保存后立即重载状态机。
     */
    public void saveTransition(String oldFrom, String oldAction,
                               String fromStatus, String action, String toStatus, String label,
                               boolean needRemark, boolean enabled, int sortNo) {
        String from = trimToEmpty(fromStatus);
        String act = trimToEmpty(action).toUpperCase(java.util.Locale.ROOT);
        String to = trimToEmpty(toStatus);
        String name = trimToEmpty(label);
        if (from.isEmpty() || act.isEmpty() || to.isEmpty() || name.isEmpty()) {
            throw new DomainException("源状态、动作编码、目标状态和按钮名称都不能为空");
        }
        if (!com.taskflow.core.StateMachine.WILDCARD.equals(from)
                && !statusCodesForTransition().contains(from)) {
            throw new DomainException("源状态不合法：" + from);
        }
        if (!statusCodesForTransition().contains(to)) {
            throw new DomainException("目标状态不合法：" + to);
        }
        if (!act.matches("[A-Z][A-Z0-9_]*")) {
            throw new DomainException("动作编码需以字母开头，只能包含大写字母、数字和下划线，例如 SUBMIT_TEST");
        }

        boolean isNew = oldFrom == null || oldAction == null;
        String oldF = trimToEmpty(oldFrom);
        String oldA = trimToEmpty(oldAction);
        Model.TransitionRule rule = new Model.TransitionRule(
                from, act, to, name, needRemark, enabled, sortNo, null);

        db.txVoid(c -> {
            if (isNew) {
                if (dao.transitionExists(c, from, act)) {
                    throw new DomainException("已存在相同「源状态 + 动作编码」的规则");
                }
                dao.insertTransition(c, rule, Times.now());
            } else {
                boolean keyChanged = !from.equals(oldF) || !act.equals(oldA);
                if (keyChanged && dao.transitionExists(c, from, act)) {
                    throw new DomainException("已存在相同「源状态 + 动作编码」的规则");
                }
                int n = dao.updateTransition(c, oldF, oldA, rule);
                if (n == 0) {
                    throw new DomainException("规则不存在或已被删除");
                }
            }
        });
        reloadStateMachine();
    }

    public void deleteTransition(String fromStatus, String action) {
        db.txVoid(c -> dao.deleteTransition(c, fromStatus, action));
        reloadStateMachine();
    }

    public void setTransitionEnabled(String fromStatus, String action, boolean enabled) {
        db.txVoid(c -> dao.setTransitionEnabled(c, fromStatus, action, enabled));
        reloadStateMachine();
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    public long addIssue(long taskId, long roundId, String title, String detail,
                         String severity, String reporter) {
        if (isBlank(title)) {
            throw new DomainException("问题标题不能为空");
        }
        return db.tx(c -> dao.insertIssue(c, taskId, roundId, title, detail, severity, reporter, Times.now()));
    }

    /** 问题状态流转（含复测失败重开，重开时 reopen_count +1 并写日志）。 */
    public void moveIssue(long issueId, long taskId, String fromStatus, String toStatus, String remark) {        if ("REOPENED".equals(toStatus) && isBlank(remark)) {
            throw new DomainException("重开问题必须说明新的现象或原因");
        }
        db.txVoid(c -> {
            String now = Times.now();
            boolean reopened = "REOPENED".equals(toStatus);
            dao.updateIssueStatus(c, issueId, fromStatus, toStatus, now, reopened);
            dao.insertIssueLog(c, issueId, fromStatus, toStatus, remark, now);
        });
    }

    /** 一条测试问题的处理记录（新的在前），「重开 N 次」点进去看的就是它。 */
    public java.util.List<Model.IssueLog> issueLogs(long issueId) {
        return db.read(c -> dao.issueLogs(c, issueId));
    }

    public long addNote(Long taskId, String title, String category, String symptom,
                        String rootCause, String solution, int timeCostMin) {
        if (isBlank(title)) {
            throw new DomainException("笔记标题不能为空");
        }
        return db.tx(c -> dao.insertNote(c, taskId, title, category, symptom, rootCause, solution, timeCostMin));
    }

    // ---------------- 批量操作 ----------------

    /** 批量标记状态：和单条「标记」同语义（任意状态可跳，写流水、按目标状态做联动）。 */
    public int bulkMarkStatus(List<Long> ids, String to, String remark) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        if (isBlank(to)) {
            throw new DomainException("请选择要标记的状态");
        }
        java.util.Set<Long> touched = new java.util.LinkedHashSet<>();
        int n = db.tx(c -> {
            String now = Times.now();
            int k = 0;
            for (long id : ids) {
                Model.Task task = dao.findTask(c, id);
                if (task == null || to.equals(task.status())) {
                    continue;
                }
                touched.add(task.folderId());
                dao.updateStatus(c, id, to, now);
                dao.insertStatusLog(c, id, task.status(), to, "MARK",
                        isBlank(remark) ? "批量标记" : remark, now);
                if (Statuses.FIXING.equals(to)) {
                    dao.increaseRework(c, id);
                }
                if (Statuses.TESTING.equals(to)) {
                    dao.insertRound(c, id, dao.nextRoundNo(c, id), now);
                }
                k++;
            }
            return k;
        });
        touched.forEach(this::syncFolderStage);
        return n;
    }

    public int bulkAssign(List<Long> ids, String owner) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String v = owner == null ? "" : owner.trim();
        return db.tx(c -> {
            dao.bulkOwner(c, ids, v, Times.now());
            return ids.size();
        });
    }

    /** 批量改优先级：值来自「优先级」字典（用户可自定义），这里只拦空值。 */
    public int bulkPriority(List<Long> ids, String priority) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String v = priority == null ? "" : priority.trim();
        if (v.isEmpty()) {
            throw new DomainException("请选择优先级");
        }
        return db.tx(c -> dao.bulkPriority(c, ids, v, Times.now()));
    }

    public int bulkCategory(List<Long> ids, String category) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String v = category == null ? "" : category.trim();
        return db.tx(c -> {
            dao.bulkCategory(c, ids, v, Times.now());
            return ids.size();
        });
    }

    public int bulkDelete(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        return db.tx(c -> {
            dao.bulkSoftDelete(c, ids, Times.now());
            return ids.size();
        });
    }

    /** 批量移到任务组；folderId 为 0/null 表示移出（变成未分组）。 */
    public int bulkMoveFolder(List<Long> ids, Long folderId) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        Long target = folderId == null || folderId <= 0 ? null : folderId;
        return db.tx(c -> {
            dao.bulkFolder(c, ids, target, Times.now());
            return ids.size();
        });
    }

    // ---------------- 统计 ----------------

    public java.util.Map<String, Integer> groupCount(TaskDao.Filter f, String dimension) {
        return db.read(c -> dao.groupCount(c, f, dimension));
    }

    public int overdueCount() {
        return db.read(dao::overdueCount);
    }

    /** 每个任务组的逾期条数（未完成、计划日已过），任务组页用来标红。 */
    public java.util.Map<Long, Integer> overdueByFolder() {
        return db.read(dao::overdueByFolder);
    }

    // ---------------- 备份与恢复 ----------------

    /** 备份目录：默认数据目录下的 backups，可在设置里改成自定义目录。 */
    public Path backupDir() {
        Path root = db.file().getParent();
        com.taskflow.core.BackupOpts.ensure(root);
        String custom = com.taskflow.core.BackupOpts.customDir();
        Path dir = custom == null || custom.isBlank() ? root.resolve("backups") : Path.of(custom);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new DomainException("创建备份目录失败: " + e.getMessage(), e);
        }
        return dir;
    }

    /**
     * 最近一次备份的时间：扫备份目录里最新的 taskflow-yyyyMMdd-HHmmss.zip。
     * 没有备份、目录不存在或文件名不合规都返回 null（界面据此提示“还没有备份”）。
     */
    public java.time.LocalDateTime lastBackupAt() {
        Path dir;
        try {
            dir = backupDir();
        } catch (RuntimeException e) {
            return null;
        }
        if (!Files.isDirectory(dir)) {
            return null;
        }
        java.time.format.DateTimeFormatter fmt =
                java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
        try (java.util.stream.Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString())
                    .filter(n -> n.startsWith("taskflow-") && n.endsWith(".zip"))
                    .map(n -> n.substring("taskflow-".length(), n.length() - 4))
                    .filter(n -> n.length() == 15)
                    .map(n -> {
                        try {
                            return java.time.LocalDateTime.parse(n, fmt);
                        } catch (RuntimeException ex) {
                            return null;
                        }
                    })
                    .filter(java.util.Objects::nonNull)
                    .max(java.util.Comparator.naturalOrder())
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 备份为 backups/taskflow-yyyyMMdd-HHmmss.zip，内含 taskflow.db 与 attachments/ 全部附件，
     * 只保留最近 keep 份。数据库用 VACUUM INTO 拿一致快照（直接复制可能拿到残页）。
     * 附件包含已在界面“移除”但仍保留在磁盘上的文件，备份即完整数据目录快照。
     */
    public Path backupNow(int keep) {
        String stamp = java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path dir = backupDir();
        Path zip = dir.resolve("taskflow-" + stamp + ".zip");
        Path tmpDb = dir.resolve(".vacuum-" + stamp + "-" + UUID.randomUUID().toString().substring(0, 8) + ".tmp");

        // VACUUM INTO 不能在事务里跑，所以走 read（自动提交）
        db.read(c -> {
            try (java.sql.Statement st = c.createStatement()) {
                st.execute("VACUUM INTO '" + tmpDb.toAbsolutePath().toString().replace("'", "''") + "'");
            }
            return null;
        });

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            putZipFile(zos, "taskflow.db", tmpDb);
            Path attDir = attachmentsDir();
            if (Files.isDirectory(attDir)) {
                try (var walk = Files.walk(attDir)) {
                    List<Path> files = walk.filter(Files::isRegularFile).toList();
                    for (Path f : files) {
                        String entry = "attachments/" + attDir.relativize(f).toString().replace('\\', '/');
                        putZipFile(zos, entry, f);
                    }
                }
            }
        } catch (IOException e) {
            try {
                Files.deleteIfExists(zip);
            } catch (IOException ignored) {
                // 半成品备份删掉即可
            }
            throw new DomainException("写入备份压缩包失败: " + e.getMessage(), e);
        } finally {
            try {
                Files.deleteIfExists(tmpDb);
            } catch (IOException ignored) {
                // 临时快照清理失败不影响备份结果
            }
        }

        pruneBackups(keep);
        return zip;
    }

    private static void putZipFile(ZipOutputStream zos, String entryName, Path file) throws IOException {
        zos.putNextEntry(new ZipEntry(entryName));
        Files.copy(file, zos);
        zos.closeEntry();
    }

    /** 启动时的自动备份：同一天只做一次。返回本次是否真的备份了。 */
    public boolean autoBackupDaily() {
        String today = java.time.LocalDate.now().toString().replace("-", "");
        Path dir = backupDir();
        try (var s = Files.list(dir)) {
            boolean exists = s.anyMatch(p -> p.getFileName().toString().contains("-" + today + "-"));
            if (exists) {
                return false;
            }
        } catch (IOException ignored) {
            // 列不出目录就照常备份一次
        }
        backupNow(10);
        return true;
    }

    /**
     * 设置里配的「定时备份」：到了设定时刻、当天还没跑过，就备份一次。
     * 返回本次备份文件；不需要备份时返回 null。由界面上的定时器周期性调用。
     */
    public Path scheduledBackupIfDue() {
        backupDir(); // 顺带完成 BackupOpts 初始化
        if (!com.taskflow.core.BackupOpts.scheduleEnabled()) {
            return null;
        }
        String today = java.time.LocalDate.now().toString();
        if (today.equals(com.taskflow.core.BackupOpts.lastAutoDate())) {
            return null;
        }
        java.time.LocalTime now = java.time.LocalTime.now();
        java.time.LocalTime at = java.time.LocalTime.of(
                com.taskflow.core.BackupOpts.hour(), com.taskflow.core.BackupOpts.minute());
        if (now.isBefore(at)) {
            return null;
        }
        Path zip = backupNow(10);
        com.taskflow.core.BackupOpts.markAutoBackupRun(today);
        return zip;
    }

    /** 正式备份：新版 .zip（含附件）或旧版单库 .db；排除 VACUUM/解压临时文件。 */    private static boolean isBackupFile(Path p) {
        String n = p.getFileName().toString();
        if (n.startsWith(".") || n.contains(".tmp")) {
            return false;
        }
        return n.endsWith(".zip") || n.endsWith(".db");
    }

    /** 备份总容量软上限：超过后从最旧备份开始删，至少保留最新一份。默认 2GB。 */
    public static final long MAX_BACKUP_BYTES = 2L * 1024 * 1024 * 1024;

    public void pruneBackups(int keep) {
        pruneBackups(keep, MAX_BACKUP_BYTES);
    }

    /**
     * 备份清理两道闸：先按份数保留最新 keep 份，再按总容量上限从最旧开始删。
     * 无论如何至少保留最新一份，避免一次清理把唯一备份也删掉。
     */
    public void pruneBackups(int keep, long maxBytes) {
        Path dir = backupDir();
        try (var s = Files.list(dir)) {
            List<Path> files = s.filter(TaskService::isBackupFile)
                    .sorted((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString()))
                    .collect(java.util.stream.Collectors.toList());
            if (files.isEmpty()) {
                return;
            }
            int retainCount = Math.max(1, keep);

            // 第一道：份数
            for (int i = retainCount; i < files.size(); i++) {
                Files.deleteIfExists(files.get(i));
            }
            List<Path> retained = new java.util.ArrayList<>(
                    files.subList(0, Math.min(retainCount, files.size())));

            // 第二道：总容量，从最旧（列表尾部）开始删，直到不超上限或只剩最新一份
            long total = 0;
            for (Path p : retained) {
                total += sizeOf(p);
            }
            int idx = retained.size() - 1;
            while (total > maxBytes && idx > 0) {
                Path old = retained.get(idx);
                long sz = sizeOf(old);
                Files.deleteIfExists(old);
                total -= sz;
                idx--;
            }
        } catch (IOException ignored) {
            // 清理失败不影响备份本身
        }
    }

    private static long sizeOf(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0L;
        }
    }

    /** 当前备份目录占用字节数（含恢复前安全副本）。 */
    public long backupUsageBytes() {
        Path dir = backupDir();
        try (var s = Files.list(dir)) {
            return s.filter(TaskService::isBackupFile).mapToLong(TaskService::sizeOf).sum();
        } catch (IOException e) {
            return 0L;
        }
    }

    /** 备份列表（新的在前）。 */
    public List<Path> backups() {
        try (var s = Files.list(backupDir())) {
            return s.filter(TaskService::isBackupFile)
                    .sorted((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * 用某个备份覆盖当前库。执行前会先把当前库（先 checkpoint 合并 WAL）另存一份，
     * 免得恢复错了连当前数据都没了。zip 备份还会把 attachments/ 内附件还原回数据目录
     * （只覆盖同名文件，不删除备份之后新增的附件，宁多勿丢）。返回覆盖前那份安全副本的路径。
     */
    public Path restoreFrom(Path backup) {
        if (backup == null || !Files.isRegularFile(backup)) {
            throw new DomainException("备份文件不存在: " + backup);
        }
        String stamp = java.time.LocalDateTime.now().format(
                java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path safety = backupDir().resolve("before-restore-" + stamp + ".db");
        boolean zip = backup.getFileName().toString().toLowerCase().endsWith(".zip");
        Path extractedDb = zip ? backupDir().resolve(".restore-" + stamp + ".tmp") : null;

        try {
            Path dbSource = backup;
            if (zip) {
                extractDbAndAttachments(backup, extractedDb);
                dbSource = extractedDb;
            }

            // 先 checkpoint 把 WAL 合并进主库，再复制安全副本，否则副本可能漏掉最新提交
            db.close();
            // Windows 上 SQLite 关连接后文件句柄不是立刻释放，直接 copy 会偶发
            // “另一个程序正在使用此文件”，还原就白点了。这里统一带重试。
            copyWithRetry(db.file(), safety);
            copyWithRetry(dbSource, db.file());
            // 顺手把 -wal / -shm 删掉，否则新库会读到旧日志
            deleteWithRetry(db.file().resolveSibling(db.file().getFileName() + "-wal"));
            deleteWithRetry(db.file().resolveSibling(db.file().getFileName() + "-shm"));
        } catch (IOException e) {
            // 数据库文件可能已经被换掉一半，先把连接状态恢复回来，别让界面接着用坏状态
            try {
                db.init();
                reloadDict();
                reloadStateMachine();
            } catch (RuntimeException ignored) {
                // 恢复失败就算了，原始异常更重要
            }
            throw new DomainException("恢复失败：" + restoreErrorHint(e), e);
        } finally {
            if (extractedDb != null) {
                try {
                    Files.deleteIfExists(extractedDb);
                } catch (IOException ignored) {
                    // 临时解压文件清理失败不影响恢复
                }
            }
        }
        db.init();
        reloadDict();
        reloadStateMachine();
        return safety;
    }

    /**
     * 把还原时的文件错误翻译成人能懂的话。
     *
     * <p>「另一个程序正在使用此文件，进程无法访问」这种原文，用户看了不知道能做什么。
     */
    private static String restoreErrorHint(IOException e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        String low = m.toLowerCase();
        if (m.contains("另一个程序正在使用") || low.contains("being used by another process")
                || m.contains("拒绝访问") || low.contains("access is denied")) {
            return "数据库文件正被占用或没有写权限。\n\n"
                    + "常见原因：还开着另一个 TaskFlow 窗口；杀毒软件正在扫描数据目录；"
                    + "数据目录放在同步盘里被锁定。\n"
                    + "请关掉其它窗口、暂停扫描后，再点一次「还原」。\n\n"
                    + "原始信息：" + m;
        }
        return m;
    }

    /** 覆盖复制，遇到 Windows 文件占用重试若干次；全失败才抛。 */
    private static void copyWithRetry(Path src, Path dst) throws IOException {
        IOException last = null;
        for (int i = 0; i < 10; i++) {
            try {
                Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException e) {
                last = e;
                try {
                    Thread.sleep(150L * (i + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw last;
                }
            }
        }
        throw last;
    }

    /** 删除文件，被占用时重试；一直删不掉就不管（-wal 留着也只是多占点地方）。 */
    private static void deleteWithRetry(Path p) {
        for (int i = 0; i < 6; i++) {
            try {
                Files.deleteIfExists(p);
                return;
            } catch (IOException e) {
                try {
                    Thread.sleep(120L * (i + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** 从备份 zip 解出 taskflow.db 到 targetDb，并把 attachments/ 还原到附件目录。 */
    private void extractDbAndAttachments(Path zip, Path targetDb) throws IOException {
        Path attDir = attachmentsDir().toAbsolutePath().normalize();
        boolean dbFound = false;
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.isDirectory()) {
                    continue;
                }
                String name = e.getName().replace('\\', '/');
                if ("taskflow.db".equals(name)) {
                    try (InputStream in = zf.getInputStream(e)) {
                        Files.copy(in, targetDb, StandardCopyOption.REPLACE_EXISTING);
                    }
                    dbFound = true;
                } else if (name.startsWith("attachments/") && name.length() > "attachments/".length()) {
                    String relative = name.substring("attachments/".length());
                    Path target = attDir.resolve(relative).normalize();
                    // 防 zip slip：解压目标必须仍在附件目录内
                    if (!target.startsWith(attDir)) {
                        continue;
                    }
                    Files.createDirectories(target.getParent());
                    try (InputStream in = zf.getInputStream(e)) {
                        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    } catch (IOException ex) {
                        // 单个附件被占用/无权限时不阻断数据库恢复，保留其余文件
                        System.out.println("[TaskFlow] 还原附件失败（跳过）: " + relative + " - " + ex.getMessage());
                    }
                }
            }
        }
        if (!dbFound) {
            throw new IOException("备份包中缺少 taskflow.db，可能不是有效的 TaskFlow 备份");
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** 去掉前后空格，null 原样返回（描述这类允许为空又不参与判空的字段用它）。 */
    private static String trimOrNull(String s) {
        return s == null ? null : s.trim();
    }

    /** 去掉前后空格，null 归一成空串（发布人/地点/分支/类别这类字段写库统一成“没填”）。 */
    private static String tn(String s) {
        return s == null ? "" : s.trim();
    }
}


