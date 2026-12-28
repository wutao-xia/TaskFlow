package com.taskflow.db;

import com.taskflow.core.Model;
import com.taskflow.core.Times;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 所有 SQL 只出现在这里。上层（Service / UI）不接触 JDBC。
 * 所有方法都接收调用方传入的 Connection，以便 Service 把它们编进同一个事务。
 */
public final class TaskDao {

    /** 新建任务入参 */
    public record NewTask(
            Long folderId,
            Long projectId,
            String title,
            String description,
            String priority,
            String requester,
            String owner,
            String scheduledAt,
            String place,
            String planEnd,
            String branch,
            String category,
            String status) {

        /** 不指定初始状态：默认 TODO。 */
        public NewTask(Long folderId, Long projectId, String title, String description, String priority,
                       String requester, String owner, String scheduledAt, String place,
                       String planEnd, String branch, String category) {
            this(folderId, projectId, title, description, priority, requester, owner,
                    scheduledAt, place, planEnd, branch, category, "TODO");
        }

        /** 老调用方的兼容构造：不传类别时按空处理。 */
        public NewTask(Long folderId, Long projectId, String title, String description, String priority,
                       String requester, String owner, String scheduledAt, String place,
                       String planEnd, String branch) {
            this(folderId, projectId, title, description, priority, requester, owner,
                    scheduledAt, place, planEnd, branch, "", "TODO");
        }
    }

    /** 列表查询条件。status 为空表示不限状态，folderId 为 0 表示不限任务组。 */
    public record Filter(
            String keyword,
            String requester,
            String dateFrom,
            String dateTo,
            String status,
            long folderId,
            boolean includeDone,
            String orderBy,
            boolean asc,
            String category,
            String branch,
            boolean onlyOverdue,
            boolean withNotes,
            String owner) {

        /** 老调用方：不带分支 / 逾期 / 笔记搜索。 */
        public Filter(String keyword, String requester, String dateFrom, String dateTo, String status,
                      long folderId, boolean includeDone, String orderBy, boolean asc, String category) {
            this(keyword, requester, dateFrom, dateTo, status, folderId, includeDone, orderBy, asc,
                    category, "", false, false, "");
        }

        public Filter(String keyword, String requester, String dateFrom, String dateTo, String status,
                      long folderId, boolean includeDone, String orderBy, boolean asc, String category,
                      String branch, boolean onlyOverdue) {
            this(keyword, requester, dateFrom, dateTo, status, folderId, includeDone, orderBy, asc,
                    category, branch, onlyOverdue, false, "");
        }

        public static Filter all() {
            return new Filter("", "", "", "", "", 0, true, "created", false, "");
        }

        /** 老调用方的兼容构造：不带类别筛选。 */
        public Filter(String keyword, String requester, String dateFrom, String dateTo, String status,
                      long folderId, boolean includeDone, String orderBy, boolean asc) {
            this(keyword, requester, dateFrom, dateTo, status, folderId, includeDone, orderBy, asc, "");
        }
    }

    private static final String TASK_SELECT =
            "SELECT t.id, COALESCE(t.project_id,0), COALESCE(p.name,'未分类'), "
          + "       COALESCE(t.biz_project_id,0), COALESCE(bp.name,''), t.title, "
          + "       COALESCE(t.description,''), t.status, t.priority, COALESCE(t.requester,''), "
          + "       COALESCE(t.owner,''), COALESCE(t.scheduled_at,''), COALESCE(t.place,''), "
          + "       COALESCE(t.plan_start,''), COALESCE(t.plan_end,''), "
          + "       COALESCE(t.branch_name,''), t.rework_count, "
          + "       (SELECT COUNT(*) FROM test_issue i WHERE i.task_id = t.id AND i.is_deleted = 0 "
          + "          AND i.status NOT IN ('CLOSED','WONTFIX')) AS open_issues, "
          + "       CASE WHEN t.plan_end IS NOT NULL AND t.plan_end <> '' "
          + "                 AND t.plan_end < date('now','localtime') "
          + "                 AND t.status NOT IN ('DONE','CANCELED') "
          + "            THEN 1 ELSE 0 END AS overdue, "
          + "       t.created_at, t.updated_at, COALESCE(t.category,'') "
          + "FROM task t LEFT JOIN project p ON p.id = t.project_id "
          + "     LEFT JOIN dict_item bp ON bp.id = t.biz_project_id "
          + "WHERE t.is_deleted = 0";

    // ---------------- 任务组 ----------------

    /** 任务组列表，带任务总数、未完成数、所属项目、负责人与手工设置的状态。 */
    public List<Model.Folder> folders(Connection c) throws SQLException {
        List<Model.Folder> out = new ArrayList<>();
        String sql = "SELECT p.id, p.name, COALESCE(p.scheduled_at,''), COALESCE(p.place,''), "
                   + "       COALESCE(p.requester,''), "
                   + "       COALESCE(p.biz_project_id,0), COALESCE(bp.name,''), "
                   + "       COALESCE(NULLIF(p.stage,''),'NEW'), "
                   + "       (SELECT COUNT(*) FROM task f WHERE f.project_id = p.id AND f.is_deleted = 0), "
                   + "       (SELECT COUNT(*) FROM task f WHERE f.project_id = p.id AND f.is_deleted = 0 "
                   + "          AND f.status <> 'DONE'), "
                   + "       COALESCE(p.owner,'') "
                   + "FROM project p LEFT JOIN dict_item bp ON bp.id = p.biz_project_id "
                   + "WHERE p.archived = 0 ORDER BY p.id DESC";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Model.Folder(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getLong(6), rs.getString(7),
                        rs.getInt(9), rs.getInt(10), rs.getString(8), rs.getString(11)));
            }
        }
        return out;
    }

    public Model.Folder findFolder(Connection c, long id) throws SQLException {
        for (Model.Folder f : folders(c)) {
            if (f.id() == id) {
                return f;
            }
        }
        return null;
    }

    // ---- 检查清单：任务拆出来的小步骤 ----

    public List<Model.Check> checks(Connection c, long taskId) throws SQLException {
        String sql = "SELECT id, task_id, title, done, sort_no, created_at FROM task_check "
                   + "WHERE task_id = ? ORDER BY sort_no, id";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                List<Model.Check> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new Model.Check(
                            rs.getLong("id"),
                            rs.getLong("task_id"),
                            rs.getString("title"),
                            rs.getInt("done") == 1,
                            rs.getInt("sort_no"),
                            rs.getString("created_at")));
                }
                return out;
            }
        }
    }

    public long insertCheck(Connection c, long taskId, String title, String createdAt)
            throws SQLException {
        String sql = "INSERT INTO task_check(task_id, title, done, sort_no, created_at) "
                   + "VALUES(?, ?, 0, "
                   + "(SELECT COALESCE(MAX(sort_no), 0) + 1 FROM task_check WHERE task_id = ?), ?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setString(2, title);
            ps.setLong(3, taskId);
            ps.setString(4, createdAt);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    public void setCheckDone(Connection c, long id, boolean done) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE task_check SET done = ? WHERE id = ?")) {
            ps.setInt(1, done ? 1 : 0);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    public void deleteCheck(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM task_check WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /**
     * 列表页一次性取所有任务的清单进度，避免每行查一次库。
     *
     * <p>finished 必须按「done=1 的条数」数，不能直接 SUM(done)：
     * 库里被外部工具写成 2 之类的值时会算成 2 条，界面上就出现「6/3」这种进度超总数。
     */
    public java.util.Map<Long, int[]> checkProgress(Connection c) throws SQLException {
        java.util.Map<Long, int[]> out = new java.util.HashMap<>();
        String sql = "SELECT task_id, COUNT(*) AS total, "
                + "SUM(CASE WHEN done = 1 THEN 1 ELSE 0 END) AS finished "
                + "FROM task_check GROUP BY task_id";
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.put(rs.getLong("task_id"),
                        new int[]{rs.getInt("total"), rs.getInt("finished")});
            }
        }
        return out;
    }

    /** 任务被彻底删除时连清单一起清掉。 */
    public void deleteChecksByTask(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM task_check WHERE task_id = ?")) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        }
    }

    // ---- 单条任务提醒 ----

    /** 任务的提醒时间（yyyy-MM-dd HH:mm），没有返回空串。 */
    public String remindAt(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT remind_at FROM task_remind WHERE task_id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : "";
            }
        }
    }

    /** 一次性取全部提醒（列表/详情用），key 为 task_id。 */
    public java.util.Map<Long, String> remindMap(Connection c) throws SQLException {
        java.util.Map<Long, String> out = new java.util.HashMap<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT task_id, remind_at FROM task_remind")) {
            while (rs.next()) {
                out.put(rs.getLong(1), rs.getString(2));
            }
        }
        return out;
    }

    public void deleteRemind(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM task_remind WHERE task_id = ?")) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        }
    }

    /** 设置提醒：先删后插，避免依赖 upsert 语法；重新设置会清掉 fired_at。 */
    public void setRemind(Connection c, long taskId, String at, String note, String createdAt)
            throws SQLException {
        deleteRemind(c, taskId);
        if (at == null || at.isBlank()) {
            return;
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO task_remind(task_id, remind_at, note, fired_at, created_at) "
                        + "VALUES(?,?,?,NULL,?)")) {
            ps.setLong(1, taskId);
            ps.setString(2, at.trim());
            ps.setString(3, note == null ? "" : note);
            ps.setString(4, createdAt);
            ps.executeUpdate();
        }
    }

    /** 到点且还没提醒过的任务 id，按提醒时间升序。 */
    public List<Long> dueRemindTaskIds(Connection c, String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT r.task_id FROM task_remind r JOIN task t ON t.id = r.task_id "
                        + "WHERE r.fired_at IS NULL AND r.remind_at <= ? AND t.is_deleted = 0 "
                        + "ORDER BY r.remind_at")) {
            ps.setString(1, now);
            try (ResultSet rs = ps.executeQuery()) {
                List<Long> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(rs.getLong(1));
                }
                return out;
            }
        }
    }

    /**
     * 久未更新且还没完的任务：最后更新时间（没更新过就用创建时间）早于 days 天前。
     *
     * <p>为什么按 updated_at 而不是创建时间：一条挂了两个月但每周都在动的任务不需要被催，
     * 真正该翻出来的是「状态一直没变、也没人碰」的那些。
     */
    public List<Model.Task> staleTasks(Connection c, int days) throws SQLException {
        int d = Math.max(1, days);
        String sql = TASK_SELECT
                + " AND t.status NOT IN ('DONE','CANCELED') "
                + " AND date(COALESCE(NULLIF(t.updated_at,''), t.created_at))"
                + "     <= date('now','localtime','-" + d + " days') "
                + "ORDER BY COALESCE(NULLIF(t.updated_at,''), t.created_at) ASC";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return mapTasks(rs);
        }
    }

    /** 循环规则：NONE/DAILY/WEEKLY/MONTHLY/QUARTERLY/YEARLY，没设过返回空串。 */
    public String recurRule(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COALESCE(recur_rule,'') FROM task WHERE id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : "";
            }
        }
    }

    /** 最近一次“已生成下一条”的日期，用于防止同一天重复生成。 */
    public String recurDoneAt(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COALESCE(recur_done_at,'') FROM task WHERE id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : "";
            }
        }
    }

    public void setRecur(Connection c, long taskId, String rule) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE task SET recur_rule = ? WHERE id = ?")) {
            ps.setString(1, rule == null ? "" : rule);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        }
    }

    public void setRecurDoneAt(Connection c, long taskId, String at) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE task SET recur_done_at = ? WHERE id = ?")) {
            ps.setString(1, at == null ? "" : at);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        }
    }

    public void markRemindFired(Connection c, long taskId, String at) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task_remind SET fired_at = ? WHERE task_id = ?")) {
            ps.setString(1, at);
            ps.setLong(2, taskId);
            ps.executeUpdate();
        }
    }

    // ---- 任务模板 ----

    public List<Model.Template> templates(Connection c) throws SQLException {
        String sql = "SELECT id, name, title, description, priority, category, owner, requester, "
                + "offset_days, checks, sort_no FROM task_template ORDER BY sort_no, id";
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            List<Model.Template> out = new ArrayList<>();
            while (rs.next()) {
                out.add(new Model.Template(
                        rs.getLong("id"), rs.getString("name"), rs.getString("title"),
                        rs.getString("description"), rs.getString("priority"),
                        rs.getString("category"), rs.getString("owner"), rs.getString("requester"),
                        rs.getInt("offset_days"), rs.getString("checks"), rs.getInt("sort_no")));
            }
            return out;
        }
    }

    public long insertTemplate(Connection c, Model.Template t, String createdAt) throws SQLException {
        String sql = "INSERT INTO task_template(name, title, description, priority, category, owner, "
                + "requester, offset_days, checks, sort_no, created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, t.name());
            ps.setString(2, t.title());
            ps.setString(3, t.description());
            ps.setString(4, t.priority());
            ps.setString(5, t.category());
            ps.setString(6, t.owner());
            ps.setString(7, t.requester());
            ps.setInt(8, t.offsetDays());
            ps.setString(9, t.checks());
            ps.setInt(10, t.sortNo());
            ps.setString(11, createdAt);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    public void deleteTemplate(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM task_template WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    // ---- 保存的筛选视图 ----

    public List<Model.FilterView> filterViews(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT id, name, spec, sort_no FROM filter_view ORDER BY sort_no, id")) {
            List<Model.FilterView> out = new ArrayList<>();
            while (rs.next()) {
                out.add(new Model.FilterView(rs.getLong("id"), rs.getString("name"),
                        rs.getString("spec"), rs.getInt("sort_no")));
            }
            return out;
        }
    }

    public long insertFilterView(Connection c, String name, String spec, String createdAt)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO filter_view(name, spec, sort_no, created_at) "
                        + "VALUES(?,?,(SELECT IFNULL(MAX(sort_no),0)+1 FROM filter_view),?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, spec);
            ps.setString(3, createdAt);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    public void deleteFilterView(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM filter_view WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    // ---- 附件：任务组（folder）和任务（task）共用 001 里预留的 attachment 表 ----

    private static final String ATT_COLUMNS =
            "id, owner_type, owner_id, file_name, rel_path, size_bytes, created_at";

    public long insertAttachment(Connection c, String ownerKind, long ownerId, String fileName,
                                 String relPath, long size, String createdAt) throws SQLException {
        String sql = "INSERT INTO attachment(owner_type, owner_id, file_name, rel_path, size_bytes, created_at) "
                   + "VALUES(?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, ownerKind);
            ps.setLong(2, ownerId);
            ps.setString(3, fileName);
            ps.setString(4, relPath);
            ps.setLong(5, size);
            ps.setString(6, createdAt);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    /** 某类宿主的全部有效附件（列表页统计数量用）。 */
    /** 通知历史的一行（标题从 task 联出来，任务删了也不影响这条历史）。 */
    public record NotifyRow(String firedAt, String kind, String message, long taskId, String title,
                            String status) {
    }

    public void insertNotify(Connection c, long taskId, String kind, String message, String at)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO notify_log(task_id, kind, message, fired_at) VALUES(?,?,?,?)")) {
            ps.setLong(1, taskId);
            ps.setString(2, kind == null ? "" : kind);
            ps.setString(3, message == null ? "" : message);
            ps.setString(4, at == null ? "" : at);
            ps.executeUpdate();
        }
    }

    public List<NotifyRow> recentNotify(Connection c, int limit) throws SQLException {
        String sql = "SELECT n.fired_at, n.kind, n.message, n.task_id,"
                + " COALESCE(t.title,''), COALESCE(t.status,'')"
                + " FROM notify_log n LEFT JOIN task t ON t.id = n.task_id"
                + " ORDER BY n.id DESC LIMIT ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                List<NotifyRow> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new NotifyRow(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getLong(4), rs.getString(5), rs.getString(6)));
                }
                return out;
            }
        }
    }

    /** 全部未移除的附件（任务 + 任务组），附件中心用。 */
    public List<Model.Attachment> allAttachments(Connection c) throws SQLException {
        String sql = "SELECT " + ATT_COLUMNS + " FROM attachment WHERE COALESCE(removed, 0) = 0"
                + " ORDER BY id DESC";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            List<Model.Attachment> out = new ArrayList<>();
            while (rs.next()) {
                out.add(readAttachment(rs));
            }
            return out;
        }
    }

    /** 数据库里登记过的所有磁盘文件名（含已软移除的，那些文件要留着）。 */
    public List<String> allStoredNames(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT rel_path FROM attachment");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    public List<Model.Attachment> attachmentsOfKind(Connection c, String ownerKind)
            throws SQLException {
        String sql = "SELECT " + ATT_COLUMNS + " FROM attachment "
                   + "WHERE owner_type = ? AND COALESCE(removed, 0) = 0";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ownerKind);
            try (ResultSet rs = ps.executeQuery()) {
                List<Model.Attachment> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(readAttachment(rs));
                }
                return out;
            }
        }
    }

    public List<Model.Attachment> attachments(Connection c, String ownerKind, long ownerId)            throws SQLException {
        String sql = "SELECT " + ATT_COLUMNS + " FROM attachment "
                   + "WHERE owner_type = ? AND owner_id = ? AND COALESCE(removed, 0) = 0 ORDER BY id";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ownerKind);
            ps.setLong(2, ownerId);
            try (ResultSet rs = ps.executeQuery()) {
                List<Model.Attachment> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(readAttachment(rs));
                }
                return out;
            }
        }
    }

    public Model.Attachment findAttachment(Connection c, long id) throws SQLException {
        String sql = "SELECT " + ATT_COLUMNS + " FROM attachment WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readAttachment(rs) : null;
            }
        }
    }

    /** 物理删除单行附件记录（仅用于业务数据被彻底删除时的清理）。 */
    public void deleteAttachmentRow(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM attachment WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** 界面移除附件：只打移除标记，记录和磁盘文件都保留，避免误删后无法追溯。 */
    public void markAttachmentRemoved(Connection c, long id, String now) throws SQLException {
        String sql = "UPDATE attachment SET removed = 1, removed_at = ? WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, now);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    /** 某条业务记录下的全部附件磁盘名（含已在界面移除的），物理清理时使用。 */
    public List<String> allAttachmentStoredNames(Connection c, String ownerKind, long ownerId)
            throws SQLException {
        List<String> out = new ArrayList<>();
        String sql = "SELECT rel_path FROM attachment WHERE owner_type = ? AND owner_id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ownerKind);
            ps.setLong(2, ownerId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    /** 物理删除某条业务记录下的全部附件行（含已移除标记的）。 */
    public void deleteAttachmentsByOwner(Connection c, String ownerKind, long ownerId)
            throws SQLException {
        String sql = "DELETE FROM attachment WHERE owner_type = ? AND owner_id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, ownerKind);
            ps.setLong(2, ownerId);
            ps.executeUpdate();
        }
    }

    private static Model.Attachment readAttachment(ResultSet rs) throws SQLException {
        return new Model.Attachment(
                rs.getLong("id"),
                rs.getString("owner_type"),
                rs.getLong("owner_id"),
                rs.getString("file_name"),
                rs.getString("rel_path"),
                rs.getLong("size_bytes"),
                rs.getString("created_at"));
    }

    /** 删除任务组：软删（archived=1），任务和其它记录都留着，避免误删数据。 */    public void archiveFolder(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE project SET archived = 1 WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** 已归档（界面删除）的任务组，供回收站恢复。 */
    public List<Model.Folder> archivedFolders(Connection c) throws SQLException {
        List<Model.Folder> out = new ArrayList<>();
        String sql = "SELECT p.id, p.name, COALESCE(p.scheduled_at,''), COALESCE(p.place,''), "
                   + "       COALESCE(p.requester,''), "
                   + "       COALESCE(p.biz_project_id,0), COALESCE(bp.name,''), "
                   + "       COALESCE(NULLIF(p.stage,''),'NEW'), "
                   + "       (SELECT COUNT(*) FROM task f WHERE f.project_id = p.id AND f.is_deleted = 0), "
                   + "       (SELECT COUNT(*) FROM task f WHERE f.project_id = p.id AND f.is_deleted = 0 "
                   + "          AND f.status <> 'DONE'), "
                   + "       COALESCE(p.owner,'') "
                   + "FROM project p LEFT JOIN dict_item bp ON bp.id = p.biz_project_id "
                   + "WHERE p.archived = 1 ORDER BY p.id DESC";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Model.Folder(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getLong(6), rs.getString(7),
                        rs.getInt(9), rs.getInt(10), rs.getString(8), rs.getString(11)));
            }
        }
        return out;
    }

    /** 从回收站恢复任务组：取消归档。 */
    public void unarchiveFolder(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE project SET archived = 0 WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** 任务组是否已归档（回收站只允许彻底删除归档组，防止误删在用组）。 */
    public boolean isFolderArchived(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT archived FROM project WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
            }
        }
    }

    /** 组内未删除任务数。彻底删除任务组前必须为 0，避免把在用任务变成无组任务。 */
    public int countActiveTasksInFolder(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM task WHERE project_id = ? AND is_deleted = 0")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /**
     * 物理删除任务组主记录。外键 task.project_id / tech_note.project_id 为 ON DELETE SET NULL，
     * 已软删任务与技术笔记会保留并解除关联；多态附件由 Service 先 purgeAttachments 清理。
     */
    public void permanentDeleteFolder(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM project WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** 组内未删除任务的 id（批量改负责人、批量移组时用）。 */
    public List<Long> taskIdsOfFolder(Connection c, long folderId) throws SQLException {
        List<Long> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM task WHERE project_id = ? AND is_deleted = 0 ORDER BY id")) {
            ps.setLong(1, folderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getLong(1));
                }
            }
        }
        return out;
    }

    public long insertFolder(Connection c, String name, String owner, String scheduledAt, String place,
                             String requester, Long bizProjectId, String stage) throws SQLException {
        String sql = "INSERT INTO project(name, owner, color, scheduled_at, place, requester, "
                   + "biz_project_id, stage) VALUES(?, ?, '#4E79A7', ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, owner == null ? "" : owner);
            ps.setString(3, scheduledAt);
            ps.setString(4, place);
            ps.setString(5, requester);
            if (bizProjectId == null) {
                ps.setNull(6, java.sql.Types.INTEGER);
            } else {
                ps.setLong(6, bizProjectId);
            }
            ps.setString(7, stage == null || stage.isBlank() ? "NEW" : stage);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    public void updateFolder(Connection c, long id, String name, String owner, String scheduledAt,
                             String place, String requester, Long bizProjectId, String stage)
            throws SQLException {
        String sql = "UPDATE project SET name = ?, owner = ?, scheduled_at = ?, place = ?, "
                   + "requester = ?, biz_project_id = ?, stage = ? WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, owner == null ? "" : owner);
            ps.setString(3, scheduledAt);
            ps.setString(4, place);
            ps.setString(5, requester);
            if (bizProjectId == null) {
                ps.setNull(6, java.sql.Types.INTEGER);
            } else {
                ps.setLong(6, bizProjectId);
            }
            ps.setString(7, stage == null || stage.isBlank() ? "NEW" : stage);
            ps.setLong(8, id);
            ps.executeUpdate();
        }
    }

    /** 只改任务组阶段（自动同步用）。 */
    public void updateFolderStage(Connection c, long id, String stage) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE project SET stage = ? WHERE id = ? AND archived = 0")) {
            ps.setString(1, stage == null || stage.isBlank() ? "NEW" : stage);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    /** 批量改任务组状态（阶段）。一次提交，逐条执行，返回实际改动条数。 */
    public int bulkFolderStage(Connection c, List<Long> ids, String stage) throws SQLException {
        if (ids == null || ids.isEmpty() || stage == null || stage.isBlank()) {
            return 0;
        }
        String sql = "UPDATE project SET stage = ? WHERE id = ? AND archived = 0";
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (long id : ids) {
                ps.setString(1, stage);
                ps.setLong(2, id);
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    /**
     * 批量改任务组所属项目。
     * syncTasks=true 时组内任务的项目也跟着改（与编辑弹窗里“同步到任务”一个意思）。
     */
    public int bulkFolderProject(Connection c, List<Long> ids, Long bizProjectId, boolean syncTasks)
            throws SQLException {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String sql = "UPDATE project SET biz_project_id = ? WHERE id = ? AND archived = 0";
        String taskSql = "UPDATE task SET biz_project_id = ? WHERE project_id = ? AND is_deleted = 0";
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(sql);
             PreparedStatement ts = c.prepareStatement(taskSql)) {
            for (long id : ids) {
                setNullableLong(ps, 1, bizProjectId);
                ps.setLong(2, id);
                n += ps.executeUpdate();
                if (syncTasks) {
                    setNullableLong(ts, 1, bizProjectId);
                    ts.setLong(2, id);
                    ts.executeUpdate();
                }
            }
        }
        return n;
    }

    /** 批量归档任务组（软删），只做单条，批量筛选逻辑放在 service。 */
    public int archiveFolders(Connection c, List<Long> ids) throws SQLException {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE project SET archived = 1 WHERE id = ? AND archived = 0")) {
            for (long id : ids) {
                ps.setLong(1, id);
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    private static void setNullableLong(PreparedStatement ps, int idx, Long v) throws SQLException {
        if (v == null) {
            ps.setNull(idx, java.sql.Types.INTEGER);
        } else {
            ps.setLong(idx, v);
        }
    }

    /**
     * 把任务组改后的属性同步到它下面的所有任务。
     * 语义是"覆盖"：任务组代表这批任务的统一安排，改了地点就该整批跟着改；
     * 个别任务想保留自己的值，就别勾选同步。
     */
    public int syncFolderToTasks(Connection c, long folderId, String scheduledAt,
                                 String place, String requester, Long bizProjectId) throws SQLException {
        String sql = "UPDATE task SET "
                   + "scheduled_at = CASE WHEN ? = '' THEN scheduled_at ELSE ? END, "
                   + "place = CASE WHEN ? = '' THEN place ELSE ? END, "
                   + "requester = CASE WHEN ? = '' THEN requester ELSE ? END, "
                   + "biz_project_id = COALESCE(?, biz_project_id) "
                   + "WHERE project_id = ? AND is_deleted = 0";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, scheduledAt);
            ps.setString(2, scheduledAt);
            ps.setString(3, place);
            ps.setString(4, place);
            ps.setString(5, requester);
            ps.setString(6, requester);
            if (bizProjectId == null) {
                ps.setNull(7, java.sql.Types.INTEGER);
            } else {
                ps.setLong(7, bizProjectId);
            }
            ps.setLong(8, folderId);
            return ps.executeUpdate();
        }
    }

    // ---------------- 任务 ----------------

    public List<Model.Task> tasks(Connection c, String keyword) throws SQLException {
        return tasks(c, new Filter(keyword, "", "", "", "", 0, true, "created", false));
    }

    /** 带组合筛选与排序的列表查询，全部在 SQL 侧完成，不把全表拉到内存再过滤。 */
    public List<Model.Task> tasks(Connection c, Filter f) throws SQLException {
        StringBuilder sql = new StringBuilder(TASK_SELECT);
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, f, true);
        sql.append(orderClause(f));
        try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                return mapTasks(rs);
            }
        }
    }

    /**
     * 各状态任务数。故意不受 includeDone 影响（否则"已完成"永远显示 0），
     * 但受名称 / 发布人 / 日期筛选影响，这样左侧数字和列表能对上。
     */
    public java.util.Map<String, Integer> statusCounts(Connection c, Filter f) throws SQLException {
        Filter base = new Filter(f.keyword(), f.requester(), f.dateFrom(), f.dateTo(), "",
                f.folderId(), true, f.orderBy(), f.asc(), f.category());
        StringBuilder sql = new StringBuilder("SELECT t.status, COUNT(*) FROM task t WHERE t.is_deleted = 0");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, base, false);
        sql.append(" GROUP BY t.status");
        java.util.Map<String, Integer> out = new java.util.LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), rs.getInt(2));
                }
            }
        }
        return out;
    }

    /** 发布人候选值，用于筛选框下拉提示。 */
    public List<String> requesters(Connection c) throws SQLException {
        return distinctColumn(c, "requester");
    }

    /** 负责人候选值，用于筛选框/批量修改的输入补全。 */
    public List<String> owners(Connection c) throws SQLException {
        return distinctColumn(c, "owner");
    }

    /** 取某文本列在未删除任务上的去重非空值。列名由内部调用方写死，不存在注入。 */
    private List<String> distinctColumn(Connection c, String column) throws SQLException {
        List<String> out = new ArrayList<>();
        String sql = "SELECT DISTINCT " + column + " FROM task WHERE is_deleted = 0 "
                   + "AND " + column + " IS NOT NULL AND " + column + " <> '' ORDER BY " + column;
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private void appendFilters(StringBuilder sql, List<Object> params, Filter f, boolean withStatus) {
        if (f.folderId() > 0) {
            sql.append(" AND t.project_id = ?");
            params.add(f.folderId());
        }
        if (hasText(f.keyword())) {
            String like = "%" + f.keyword().trim() + "%";
            sql.append(" AND (t.title LIKE ? OR COALESCE(t.description,'') LIKE ? ")
               .append("OR COALESCE(t.branch_name,'') LIKE ?");
            params.add(like);
            params.add(like);
            params.add(like);
            // 技术笔记里的现象/原因/方案也参与关键词匹配（笔记是排查经验，最值得被搜回来）
            if (f.withNotes()) {
                sql.append(" OR t.id IN (SELECT n.task_id FROM tech_note n WHERE n.is_deleted = 0 AND (")
                   .append("n.title LIKE ? OR COALESCE(n.symptom,'') LIKE ? ")
                   .append("OR COALESCE(n.root_cause,'') LIKE ? OR COALESCE(n.solution,'') LIKE ?))");
                params.add(like);
                params.add(like);
                params.add(like);
                params.add(like);
            }
            sql.append(")");
        }
        if (hasText(f.branch())) {
            sql.append(" AND COALESCE(t.branch_name,'') = ?");
            params.add(f.branch().trim());
        }
        if (f.onlyOverdue()) {
            sql.append(" AND COALESCE(t.plan_end,'') <> ''")
               .append(" AND substr(t.plan_end,1,10) < date('now','localtime')")
               .append(" AND t.status NOT IN ('DONE','CANCELED')");
        }
        if (hasText(f.requester())) {
            sql.append(" AND COALESCE(t.requester,'') LIKE ?");
            params.add("%" + f.requester().trim() + "%");
        }
        if (hasText(f.owner())) {
            sql.append(" AND COALESCE(t.owner,'') LIKE ?");
            params.add("%" + f.owner().trim() + "%");
        }
        if (hasText(f.dateFrom()) && isDate(f.dateFrom())) {
            sql.append(" AND substr(COALESCE(t.plan_end,''),1,10) >= ?");
            params.add(f.dateFrom().trim());
        }
        if (hasText(f.dateTo()) && isDate(f.dateTo())) {
            sql.append(" AND substr(COALESCE(t.plan_end,''),1,10) <= ?");
            params.add(f.dateTo().trim());
        }
        if (hasText(f.category())) {
            sql.append(" AND COALESCE(t.category,'') = ?");
            params.add(f.category().trim());
        }
        if (withStatus && hasText(f.status())) {
            sql.append(" AND t.status = ?");
            params.add(f.status());
        } else if (!f.includeDone()) {
            sql.append(" AND t.status <> 'DONE'");
        }
    }

    private String orderClause(Filter f) {
        boolean asc = f.asc();
        String dir = asc ? "ASC" : "DESC";
        String key = f.orderBy() == null ? "" : f.orderBy();
        switch (key) {
            case "plan" -> {
                // 没填计划完成日期的排最后，避免空值在升序里抢占第一屏
                return " ORDER BY (COALESCE(t.plan_end,'') = '') ASC, "
                     + "substr(COALESCE(t.plan_end,''),1,10) " + dir + ", t.id DESC";
            }
            case "status" -> {
                return " ORDER BY t.status " + dir + ", t.id DESC";
            }
            case "priority" -> {
                // P0/P1/P2 这种编码按字符串排刚好是优先级顺序；空值沉底
                return " ORDER BY (COALESCE(t.priority,'') = '') ASC, t.priority " + dir + ", t.id DESC";
            }
            case "owner" -> {
                return " ORDER BY (COALESCE(t.owner,'') = '') ASC, t.owner " + dir + ", t.id DESC";
            }
            case "requester" -> {
                return " ORDER BY (COALESCE(t.requester,'') = '') ASC, t.requester " + dir + ", t.id DESC";
            }
            case "folder" -> {
                return " ORDER BY (t.project_id IS NULL) ASC, p.name " + dir + ", t.id DESC";
            }
            case "project" -> {
                return " ORDER BY (COALESCE(bp.name,'') = '') ASC, bp.name " + dir + ", t.id DESC";
            }
            case "category" -> {
                return " ORDER BY (COALESCE(t.category,'') = '') ASC, t.category " + dir + ", t.id DESC";
            }
            case "updated" -> {
                return " ORDER BY t.updated_at " + dir + ", t.id DESC";
            }
            default -> {
                return " ORDER BY t.created_at " + dir + ", t.id " + dir;
            }
        }
    }

    private void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            ps.setObject(i + 1, params.get(i));
        }
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    /** 只接受 yyyy-MM-dd；格式不对就当没填，避免字符串比较误伤。 */
    private static boolean isDate(String s) {
        return s != null && s.trim().matches("\\d{4}-\\d{2}-\\d{2}");
    }

    /**
     * 全局搜索：一条关键字同时找任务（标题/描述/负责人/发布人/地点/任务组名/附件名/笔记标题）
     * 和任务组（名称/负责人/发布人/地点）。给顶栏搜索框用，不受列表筛选条件影响。
     */
    public List<Model.Task> searchAll(Connection c, String kw, int limit) throws SQLException {
        String like = "%" + kw.trim() + "%";
        String sql = TASK_SELECT
                + " AND ("
                + "t.title LIKE ? OR COALESCE(t.description,'') LIKE ?"
                + " OR COALESCE(t.owner,'') LIKE ? OR COALESCE(t.requester,'') LIKE ?"
                + " OR COALESCE(t.place,'') LIKE ? OR COALESCE(p.name,'') LIKE ?"
                + " OR t.id IN (SELECT a.owner_id FROM attachment a"
                + "   WHERE a.owner_type = 'task' AND a.file_name LIKE ?)"
                + " OR t.id IN (SELECT n.task_id FROM tech_note n"
                + "   WHERE n.is_deleted = 0 AND n.title LIKE ?)"
                + ") ORDER BY t.updated_at DESC, t.id DESC LIMIT ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 1; i <= 8; i++) {
                ps.setString(i, like);
            }
            ps.setInt(9, limit);
            try (ResultSet rs = ps.executeQuery()) {
                return mapTasks(rs);
            }
        }
    }

    /** 任务组侧的同一次搜索。 */
    public List<Model.Folder> searchFolders(Connection c, String kw, int limit) throws SQLException {
        String like = "%" + kw.trim() + "%";
        String sql = "SELECT p.id, p.name FROM project p"
                + " WHERE p.archived = 0 AND (p.name LIKE ?"
                + " OR COALESCE(p.owner,'') LIKE ? OR COALESCE(p.requester,'') LIKE ?"
                + " OR COALESCE(p.place,'') LIKE ?"
                + " OR p.id IN (SELECT a.owner_id FROM attachment a"
                + "   WHERE a.owner_type = 'folder' AND a.file_name LIKE ?))"
                + " ORDER BY p.id DESC LIMIT ?";
        java.util.List<Long> hit = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 1; i <= 5; i++) {
                ps.setString(i, like);
            }
            ps.setInt(6, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    hit.add(rs.getLong(1));
                }
            }
        }
        // 复用 folders() 的完整字段与统计口径，避免搜索结果的条数/负责人和其他页面不一致
        List<Model.Folder> all = folders(c);
        List<Model.Folder> out = new ArrayList<>();
        for (long id : hit) {
            for (Model.Folder f : all) {
                if (f.id() == id) {
                    out.add(f);
                    break;
                }
            }
        }
        return out;
    }

    /** 批量顺延计划完成日：只动没完成的，空日期原样留着。 */
    public int bulkPostpone(Connection c, List<Long> ids, int days, String now) throws SQLException {
        if (ids == null || ids.isEmpty() || days == 0) {
            return 0;
        }
        String shift = (days > 0 ? "+" : "") + days + " day";
        String sql = "UPDATE task SET plan_end = date(substr(plan_end,1,10), ?), updated_at = ?"
                + " WHERE id = ? AND is_deleted = 0 AND COALESCE(plan_end,'') <> ''"
                + " AND status NOT IN ('DONE','CANCELED')";
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (long id : ids) {
                ps.setString(1, shift);
                ps.setString(2, now);
                ps.setLong(3, id);
                n += ps.executeUpdate();
            }
        }
        return n;
    }


    /** 批量把计划完成日改成同一天：排期对齐用（比如“这批都压到本周五”）。 */
    public int bulkSetPlanEnd(Connection c, List<Long> ids, String date, String now)
            throws SQLException {
        if (ids == null || ids.isEmpty() || date == null || date.isBlank()) {
            return 0;
        }
        String sql = "UPDATE task SET plan_end = ?, updated_at = ?"
                + " WHERE id = ? AND is_deleted = 0 AND status NOT IN ('DONE','CANCELED')";
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (long id : ids) {
                ps.setString(1, date);
                ps.setString(2, now);
                ps.setLong(3, id);
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    /**
     * 批量把计划开始日改成同一天：延期一批时先统一“什么时候动工”比逐条点有用。
     * 已经开始晚于计划完成日的会破坏“开始 ≤ 完成”的约束，这类直接跳过，不写坏数据。
     */
    public int bulkSetPlanStart(Connection c, List<Long> ids, String date, String now)
            throws SQLException {
        if (ids == null || ids.isEmpty() || date == null || date.isBlank()) {
            return 0;
        }
        String sql = "UPDATE task SET plan_start = ?, updated_at = ?"
                + " WHERE id = ? AND is_deleted = 0 AND status NOT IN ('DONE','CANCELED')"
                + " AND (COALESCE(plan_end,'') = '' OR substr(plan_end,1,10) >= ?)";
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (long id : ids) {
                ps.setString(1, date);
                ps.setString(2, now);
                ps.setLong(3, id);
                ps.setString(4, date);
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    public Model.Task findTask(Connection c, long id) throws SQLException {
        String sql = TASK_SELECT + " AND t.id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                List<Model.Task> list = mapTasks(rs);
                return list.isEmpty() ? null : list.get(0);
            }
        }
    }

    public long insertTask(Connection c, NewTask n) throws SQLException {
        String now = Times.now();
        String status = (n.status() == null || n.status().isBlank()) ? "TODO" : n.status();
        String sql = "INSERT INTO task(project_id, biz_project_id, title, description, status, priority, "
                   + "requester, owner, scheduled_at, place, plan_end, branch_name, category, "
                   + "created_at, updated_at, sort_no) "
                   + "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            if (n.folderId() == null) {
                ps.setNull(1, java.sql.Types.INTEGER);
            } else {
                ps.setLong(1, n.folderId());
            }
            if (n.projectId() == null) {
                ps.setNull(2, java.sql.Types.INTEGER);
            } else {
                ps.setLong(2, n.projectId());
            }
            ps.setString(3, n.title());
            ps.setString(4, n.description());
            ps.setString(5, status);
            ps.setString(6, n.priority());
            ps.setString(7, n.requester());
            ps.setString(8, n.owner());
            ps.setString(9, n.scheduledAt());
            ps.setString(10, n.place());
            ps.setString(11, n.planEnd());
            ps.setString(12, n.branch());
            ps.setString(13, n.category() == null ? "" : n.category());
            ps.setString(14, now);
            ps.setString(15, now);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    /** 编辑任务的基本属性（不含状态，状态只能走状态机）。 */
    public void updateTaskFields(Connection c, long id, String title, String description,
                                 String priority, String requester, String scheduledAt,
                                 String place, String planEnd, String branch,
                                 Long bizProjectId, String category) throws SQLException {
        String sql = "UPDATE task SET title = ?, description = ?, priority = ?, requester = ?, "
                   + "scheduled_at = ?, place = ?, plan_end = ?, branch_name = ?, "
                   + "biz_project_id = ?, category = ?, updated_at = ? "
                   + "WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority);
            ps.setString(4, requester);
            ps.setString(5, scheduledAt);
            ps.setString(6, place);
            ps.setString(7, planEnd);
            ps.setString(8, branch);
            if (bizProjectId == null) {
                ps.setNull(9, java.sql.Types.INTEGER);
            } else {
                ps.setLong(9, bizProjectId);
            }
            ps.setString(10, category == null ? "" : category);
            ps.setString(11, Times.now());
            ps.setLong(12, id);
            ps.executeUpdate();
        }
    }

    /** 只改计划开始日（时间线画条要这一段），空串表示清空。 */
    public void updatePlanStart(Connection c, long id, String planStart) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task SET plan_start = ?, updated_at = ? WHERE id = ?")) {
            ps.setString(1, planStart == null ? "" : planStart);
            ps.setString(2, Times.now());
            ps.setLong(3, id);
            ps.executeUpdate();
        }
    }

    /**
     * 更新状态（含 actual_start / actual_done 联动）。rework 计数由调用方单独处理。
     * 注意：只允许 TaskService 调用，View 层不得直接改 status。
     */
    public void updateStatus(Connection c, long taskId, String toStatus, String now) throws SQLException {
        String sql = "UPDATE task SET status = ?, updated_at = ?, "
                   + "actual_start = CASE WHEN ? = 'DEV' AND actual_start IS NULL THEN ? ELSE actual_start END, "
                   + "actual_done  = CASE WHEN ? = 'DONE' THEN ? ELSE actual_done END "
                   + "WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, toStatus);
            ps.setString(2, now);
            ps.setString(3, toStatus);
            ps.setString(4, now);
            ps.setString(5, toStatus);
            ps.setString(6, now);
            ps.setLong(7, taskId);
            ps.executeUpdate();
        }
    }

    public void increaseRework(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task SET rework_count = rework_count + 1 WHERE id = ?")) {
            ps.setLong(1, taskId);
            ps.executeUpdate();
        }
    }

    public void softDelete(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task SET is_deleted = 1, deleted_at = ?, updated_at = ? WHERE id = ?")) {
            String now = Times.now();
            ps.setString(1, now);
            ps.setString(2, now);
            ps.setLong(3, taskId);
            ps.executeUpdate();
        }
    }

    /** 软删任务组下的全部任务（一起进回收站），返回实际删掉的条数。 */
    public int softDeleteTasksInFolder(Connection c, long folderId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task SET is_deleted = 1, deleted_at = ?, updated_at = ? "
                        + "WHERE project_id = ? AND is_deleted = 0")) {
            String now = Times.now();
            ps.setString(1, now);
            ps.setString(2, now);
            ps.setLong(3, folderId);
            return ps.executeUpdate();
        }
    }

    // ---------------- 批量操作 ----------------

    /** 批量改优先级：一堆琐事一起降级、或一批交付一起升级，比逐条开弹窗快。 */
    public int bulkPriority(Connection c, List<Long> ids, String priority, String now)
            throws SQLException {
        if (ids == null || ids.isEmpty() || priority == null || priority.isBlank()) {
            return 0;
        }
        String sql = "UPDATE task SET priority = ?, updated_at = ?"
                + " WHERE id = ? AND is_deleted = 0";
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (long id : ids) {
                ps.setString(1, priority);
                ps.setString(2, now);
                ps.setLong(3, id);
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    public void bulkOwner(Connection c, List<Long> ids, String owner, String now) throws SQLException {
        String sql = "UPDATE task SET owner = ?, updated_at = ? WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (long id : ids) {
                ps.setString(1, owner == null ? "" : owner);
                ps.setString(2, now);
                ps.setLong(3, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public void bulkCategory(Connection c, List<Long> ids, String category, String now) throws SQLException {
        String sql = "UPDATE task SET category = ?, updated_at = ? WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (long id : ids) {
                ps.setString(1, category == null ? "" : category);
                ps.setString(2, now);
                ps.setLong(3, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public void bulkFolder(Connection c, List<Long> ids, Long folderId, String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task SET project_id = ?, updated_at = ? WHERE id = ?")) {
            for (long id : ids) {
                if (folderId == null || folderId <= 0) {
                    ps.setNull(1, java.sql.Types.INTEGER);
                } else {
                    ps.setLong(1, folderId);
                }
                ps.setString(2, now);
                ps.setLong(3, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public void bulkSoftDelete(Connection c, List<Long> ids, String now) throws SQLException {        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task SET is_deleted = 1, deleted_at = ?, updated_at = ? WHERE id = ?")) {
            for (long id : ids) {
                ps.setString(1, now);
                ps.setString(2, now);
                ps.setLong(3, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    // ---------------- 回收站 ----------------

    /** 已软删任务，按删除时间倒序。keyword 可匹配标题/负责人/发布人。 */
    public List<Model.DeletedTask> deletedTasks(Connection c, String keyword, int limit)
            throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT t.id, t.title, COALESCE(t.owner,''), COALESCE(t.requester,''), "
              + "       COALESCE(p.name,''), COALESCE(t.deleted_at, t.updated_at, '') "
              + "FROM task t LEFT JOIN project p ON p.id = t.project_id "
              + "WHERE t.is_deleted = 1");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (t.title LIKE ? OR t.owner LIKE ? OR t.requester LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY t.deleted_at DESC, t.id DESC LIMIT ?");
        args.add(limit <= 0 ? 500 : limit);

        List<Model.DeletedTask> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) {
                Object v = args.get(i);
                if (v instanceof Integer n) {
                    ps.setInt(i + 1, n);
                } else {
                    ps.setString(i + 1, String.valueOf(v));
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Model.DeletedTask(
                            rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6)));
                }
            }
        }
        return out;
    }

    public int countDeletedTasks(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM task WHERE is_deleted = 1");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /** 从回收站恢复：取消删除标记，回到原任务组（任务组若仍存在）。 */
    public int restoreTask(Connection c, long id, String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE task SET is_deleted = 0, deleted_at = NULL, updated_at = ? WHERE id = ?")) {
            ps.setString(1, now);
            ps.setLong(2, id);
            return ps.executeUpdate();
        }
    }

    /**
     * 物理删除任务主记录。连接已开 foreign_keys=ON，
     * task_status_log / test_round / test_issue / issue_log / task_tag 会级联删除；
     * tech_note.task_id 为 ON DELETE SET NULL，技术笔记保留并解除关联。
     * 多态附件没有外键，由 Service 先调 purgeAttachments 清理。
     */
    public void permanentDeleteTask(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM task WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    // ---------------- 统计 ----------------

    /** 按某个维度分组计数。dimension 只接受白名单列名，避免拼接注入。 */
    public java.util.Map<String, Integer> groupCount(Connection c, Filter f, String dimension)
            throws SQLException {
        String col = switch (dimension) {
            case "status" -> "t.status";
            case "priority" -> "COALESCE(NULLIF(t.priority,''),'（未指定）')";
            case "owner" -> "COALESCE(NULLIF(t.owner,''),'（未指定）')";
            case "category" -> "COALESCE(NULLIF(t.category,''),'（未分类）')";
            case "branch" -> "COALESCE(NULLIF(t.branch_name,''),'（未指定）')";
            case "project" -> "COALESCE(bp.name,'（未指定）')";
            case "folder" -> "COALESCE(p.name,'（未分组）')";
            default -> throw new IllegalArgumentException("不支持的分组维度: " + dimension);
        };
        StringBuilder sql = new StringBuilder(
                "SELECT " + col + " AS k, COUNT(*) FROM task t "
              + "LEFT JOIN project p ON p.id = t.project_id "
              + "LEFT JOIN dict_item bp ON bp.id = t.biz_project_id "
              + "WHERE t.is_deleted = 0");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, f, false);
        sql.append(" GROUP BY k ORDER BY COUNT(*) DESC, k");
        java.util.Map<String, Integer> out = new java.util.LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), rs.getInt(2));
                }
            }
        }
        return out;
    }

    /** 逾期任务数（不含已完成/已取消），给页脚和统计用。 */
    public int overdueCount(Connection c) throws SQLException {
        String sql = "SELECT COUNT(*) FROM task t WHERE t.is_deleted = 0 "
                   + "AND COALESCE(t.plan_end,'') <> '' "
                   + "AND substr(t.plan_end,1,10) < date('now','localtime') "
                   + "AND t.status NOT IN ('DONE','CANCELED')";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /** 每个任务组的逾期条数：任务组页直接用，避免一组一组去查。口径与 overdueCount 一致。 */
    public java.util.Map<Long, Integer> overdueByFolder(Connection c) throws SQLException {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>();
        String sql = "SELECT t.project_id, COUNT(*) FROM task t WHERE t.is_deleted = 0 "
                   + "AND t.project_id IS NOT NULL "
                   + "AND COALESCE(t.plan_end,'') <> '' "
                   + "AND substr(t.plan_end,1,10) < date('now','localtime') "
                   + "AND t.status NOT IN ('DONE','CANCELED') "
                   + "GROUP BY t.project_id";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.put(rs.getLong(1), rs.getInt(2));
            }
        }
        return out;
    }

    // ---------------- 状态机规则 ----------------

    /** 状态机运行时只加载启用中的规则，按排序号、源状态、动作排列。 */
    public List<Model.Transition> transitions(Connection c) throws SQLException {
        List<Model.Transition> out = new ArrayList<>();
        String sql = "SELECT from_status, action, to_status, label, need_remark FROM status_transition "
                   + "WHERE COALESCE(enabled, 1) = 1 "
                   + "ORDER BY COALESCE(sort_no, 0), from_status, action";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Model.Transition(
                        rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getInt(5) == 1));
            }
        }
        return out;
    }

    /** 设置页：返回全部规则（含停用），带启用标记、排序与创建时间。 */
    public List<Model.TransitionRule> listTransitionRules(Connection c) throws SQLException {
        List<Model.TransitionRule> out = new ArrayList<>();
        String sql = "SELECT from_status, action, to_status, label, need_remark, "
                   + "COALESCE(enabled, 1), COALESCE(sort_no, 0), created_at "
                   + "FROM status_transition ORDER BY COALESCE(sort_no, 0), from_status, action";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Model.TransitionRule(
                        rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5) == 1, rs.getInt(6) == 1, rs.getInt(7), rs.getString(8)));
            }
        }
        return out;
    }

    public boolean transitionExists(Connection c, String fromStatus, String action) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM status_transition WHERE from_status = ? AND action = ?")) {
            ps.setString(1, fromStatus);
            ps.setString(2, action);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public void insertTransition(Connection c, Model.TransitionRule r, String now) throws SQLException {
        String sql = "INSERT INTO status_transition"
                + "(from_status, action, to_status, label, need_remark, enabled, sort_no, created_at) "
                + "VALUES(?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, r.fromStatus());
            ps.setString(2, r.action());
            ps.setString(3, r.toStatus());
            ps.setString(4, r.label());
            ps.setInt(5, r.needRemark() ? 1 : 0);
            ps.setInt(6, r.enabled() ? 1 : 0);
            ps.setInt(7, r.sortNo());
            ps.setString(8, now);
            ps.executeUpdate();
        }
    }

    /** 按旧主键 (oldFrom, oldAction) 更新；源状态/动作本身也允许修改。返回受影响行数。 */
    public int updateTransition(Connection c, String oldFrom, String oldAction,
                                Model.TransitionRule r) throws SQLException {
        String sql = "UPDATE status_transition SET from_status = ?, action = ?, to_status = ?, "
                + "label = ?, need_remark = ?, enabled = ?, sort_no = ? "
                + "WHERE from_status = ? AND action = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, r.fromStatus());
            ps.setString(2, r.action());
            ps.setString(3, r.toStatus());
            ps.setString(4, r.label());
            ps.setInt(5, r.needRemark() ? 1 : 0);
            ps.setInt(6, r.enabled() ? 1 : 0);
            ps.setInt(7, r.sortNo());
            ps.setString(8, oldFrom);
            ps.setString(9, oldAction);
            return ps.executeUpdate();
        }
    }

    public void deleteTransition(Connection c, String fromStatus, String action) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "DELETE FROM status_transition WHERE from_status = ? AND action = ?")) {
            ps.setString(1, fromStatus);
            ps.setString(2, action);
            ps.executeUpdate();
        }
    }

    public void setTransitionEnabled(Connection c, String fromStatus, String action,
                                     boolean enabled) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE status_transition SET enabled = ? WHERE from_status = ? AND action = ?")) {
            ps.setInt(1, enabled ? 1 : 0);
            ps.setString(2, fromStatus);
            ps.setString(3, action);
            ps.executeUpdate();
        }
    }

    // ---------------- 状态历史 ----------------

    public void insertStatusLog(Connection c, long taskId, String from, String to,
                                String action, String remark, String now) throws SQLException {
        String sql = "INSERT INTO task_status_log(task_id, from_status, to_status, action, remark, occurred_at) "
                   + "VALUES(?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setString(2, from);
            ps.setString(3, to);
            ps.setString(4, action);
            ps.setString(5, remark);
            ps.setString(6, now);
            ps.executeUpdate();
        }
    }

    public List<Model.StatusLog> statusLogs(Connection c, long taskId) throws SQLException {
        List<Model.StatusLog> out = new ArrayList<>();
        String sql = "SELECT id, COALESCE(from_status,''), to_status, action, COALESCE(remark,''), occurred_at "
                   + "FROM task_status_log WHERE task_id = ? ORDER BY occurred_at DESC, id DESC";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Model.StatusLog(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6)));
                }
            }
        }
        return out;
    }

    // ---------------- 提测轮次 ----------------

    public int nextRoundNo(Connection c, long taskId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(MAX(round_no),0) + 1 FROM test_round WHERE task_id = ?")) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 1;
            }
        }
    }

    public long insertRound(Connection c, long taskId, int roundNo, String now) throws SQLException {
        String sql = "INSERT INTO test_round(task_id, round_no, submitted_at, result) VALUES(?, ?, ?, 'PENDING')";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            ps.setInt(2, roundNo);
            ps.setString(3, now);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    /**
     * 把最近一轮还挂着的（PENDING）轮次结果写成通过/不通过。
     *
     * <p>原来轮次结果只在 insert 时写过一次 'PENDING'，之后没有任何地方更新，
     * 于是「第 1 轮 · 测试中」永远显示测试中 —— 任务都已完成验收了还挂着。
     *
     * @return 实际更新的条数（0 表示没有待定轮次）
     */
    public int closePendingRound(Connection c, long taskId, String result) throws SQLException {
        String sql = "UPDATE test_round SET result = ? WHERE id = ("
                   + " SELECT id FROM test_round WHERE task_id = ? AND result = 'PENDING'"
                   + " ORDER BY round_no DESC LIMIT 1)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, result);
            ps.setLong(2, taskId);
            return ps.executeUpdate();
        }
    }

    /** 手工改某一轮的结果（「部分通过」这类只能人工判定）。 */
    public void updateRoundResult(Connection c, long roundId, String result) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE test_round SET result = ? WHERE id = ?")) {
            ps.setString(1, result);
            ps.setLong(2, roundId);
            ps.executeUpdate();
        }
    }

    /** 记这一轮是谁测的、在哪测的。 */
    public void updateRoundTester(Connection c, long roundId, String tester, String env) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE test_round SET tester = ?, env = ? WHERE id = ?")) {
            ps.setString(1, tester == null ? "" : tester.trim());
            ps.setString(2, env == null ? "" : env.trim());
            ps.setLong(3, roundId);
            ps.executeUpdate();
        }
    }

    /**
     * 任务已经验收通过/完成了，最后一轮测试却还空着结果 —— 这种老数据能安全补记成通过：
     * 任务都能验收，说明测试这一关是过了的。中间那几轮当时过没过无从得知，不动。
     */
    private static final String BACKFILL_WHERE =
            " FROM test_round r JOIN task t ON t.id = r.task_id"
          + " WHERE r.result = 'PENDING' AND t.deleted_at IS NULL"
          + " AND t.status IN ('WAIT_ACCEPT', 'DONE')"
          + " AND r.round_no = (SELECT MAX(r2.round_no) FROM test_round r2 WHERE r2.task_id = r.task_id)";

    public int countBackfillRounds(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*)" + BACKFILL_WHERE)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public int backfillPassedRounds(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            return s.executeUpdate("UPDATE test_round SET result = 'PASS' WHERE id IN ("
                    + "SELECT r.id" + BACKFILL_WHERE + ")");
        }
    }

    /**
     * 按状态历史反推每一轮该是什么结果。
     *
     * <p>规则：第 n 次「进入测试中」之后的第一次离开，决定第 n 轮 —— 离开到「待验收」就是通过，
     * 离开到「修复中」就是不通过。这比按任务当前状态猜准得多：任务现在在修复中，
     * 说明它上一轮必然是不通过，而不是"没记结果"。
     *
     * <p>只出计划不动数据，且只在「状态日志里进入测试中的次数 == 轮次数」时才给这个任务出计划：
     * 日志被截断过就宁可不说，也不要标错轮次。
     *
     * @return roundId -> "PASS" / "FAIL"，只含还空着结果的轮次
     */
    public java.util.Map<Long, String> roundResultPlan(Connection c) throws SQLException {
        // taskId -> (roundNo -> [roundId, 是否还空着])
        java.util.Map<Long, java.util.Map<Integer, long[]>> rounds = new java.util.HashMap<>();
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT id, task_id, round_no, result FROM test_round")) {
            while (rs.next()) {
                long[] v = new long[]{rs.getLong(1), "PENDING".equals(rs.getString(4)) ? 1 : 0};
                rounds.computeIfAbsent(rs.getLong(2), k -> new java.util.HashMap<>())
                        .put(rs.getInt(3), v);
            }
        }
        // taskId -> 按时间排好的 (from, to)
        java.util.Map<Long, java.util.List<String[]>> logs = new java.util.HashMap<>();
        String sql = "SELECT task_id, COALESCE(from_status,''), to_status FROM task_status_log"
                   + " ORDER BY task_id, occurred_at, id";
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                logs.computeIfAbsent(rs.getLong(1), k -> new java.util.ArrayList<>())
                        .add(new String[]{rs.getString(2), rs.getString(3)});
            }
        }
        java.util.Map<Long, String> plan = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<Long, java.util.Map<Integer, long[]>> e : rounds.entrySet()) {
            java.util.List<String[]> log = logs.get(e.getKey());
            if (log == null) {
                continue;
            }
            int enters = 0;
            for (String[] x : log) {
                if ("TESTING".equals(x[1])) {
                    enters++;
                }
            }
            if (enters != e.getValue().size()) {
                continue; // 日志和轮次对不上（截断/导入），这个任务不猜
            }
            int n = 0;
            for (String[] x : log) {
                if ("TESTING".equals(x[1])) {
                    n++;
                    continue;
                }
                if (!"TESTING".equals(x[0]) || n <= 0) {
                    continue;
                }
                String res = "WAIT_ACCEPT".equals(x[1]) ? "PASS"
                           : "FIXING".equals(x[1]) ? "FAIL" : null;
                long[] round = e.getValue().get(n);
                if (res != null && round != null && round[1] == 1) {
                    plan.put(round[0], res);
                }
            }
        }
        return plan;
    }

    /** 执行 {@link #roundResultPlan} 的计划，仍然只写还空着的那些轮次。 */
    public int applyRoundResultPlan(Connection c, java.util.Map<Long, String> plan) throws SQLException {
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE test_round SET result = ? WHERE id = ? AND result = 'PENDING'")) {
            for (java.util.Map.Entry<Long, String> e : plan.entrySet()) {
                ps.setString(1, e.getValue());
                ps.setLong(2, e.getKey());
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    public List<Model.Round> rounds(Connection c, long taskId) throws SQLException {        List<Model.Round> out = new ArrayList<>();
        String sql = "SELECT id, task_id, round_no, submitted_at, COALESCE(tester,''), "
                   + "COALESCE(env,''), result, COALESCE(remark,'') "
                   + "FROM test_round WHERE task_id = ? ORDER BY round_no DESC";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Model.Round(rs.getLong(1), rs.getLong(2), rs.getInt(3),
                            rs.getString(4), rs.getString(5), rs.getString(6),
                            rs.getString(7), rs.getString(8)));
                }
            }
        }
        return out;
    }

    // ---------------- 测试问题 ----------------

    public int countOpenIssues(Connection c, long taskId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM test_issue WHERE task_id = ? AND is_deleted = 0 "
                   + "AND status NOT IN ('CLOSED','WONTFIX')";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public long insertIssue(Connection c, long taskId, long roundId, String title,
                            String detail, String severity, String reporter, String now) throws SQLException {
        String sql = "INSERT INTO test_issue(task_id, round_id, title, detail, severity, status, "
                   + "reporter, found_at, created_at, updated_at) "
                   + "VALUES(?, ?, ?, ?, ?, 'OPEN', ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, taskId);
            if (roundId > 0) {
                ps.setLong(2, roundId);
            } else {
                ps.setNull(2, java.sql.Types.INTEGER);
            }
            ps.setString(3, title);
            ps.setString(4, detail);
            ps.setString(5, severity);
            ps.setString(6, reporter);
            ps.setString(7, now);
            ps.setString(8, now);
            ps.setString(9, now);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    public List<Model.Issue> issues(Connection c, long taskId) throws SQLException {
        List<Model.Issue> out = new ArrayList<>();
        String sql = "SELECT id, task_id, COALESCE(round_id,0), title, COALESCE(detail,''), severity, "
                   + "status, COALESCE(reporter,''), reopen_count, COALESCE(found_at,'') "
                   + "FROM test_issue WHERE task_id = ? AND is_deleted = 0 ORDER BY id DESC";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Model.Issue(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                            rs.getString(8), rs.getInt(9), rs.getString(10)));
                }
            }
        }
        return out;
    }

    public void updateIssueStatus(Connection c, long issueId, String from, String to,
                                  String now, boolean reopened) throws SQLException {
        String sql = "UPDATE test_issue SET status = ?, updated_at = ?, "
                   + "fixed_at = CASE WHEN ? IN ('FIXED','WAIT_RETEST') AND fixed_at IS NULL THEN ? ELSE fixed_at END, "
                   + "closed_at = CASE WHEN ? = 'CLOSED' THEN ? ELSE closed_at END, "
                   + "reopen_count = reopen_count + CASE WHEN ? = 1 THEN 1 ELSE 0 END "
                   + "WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, to);
            ps.setString(2, now);
            ps.setString(3, to);
            ps.setString(4, now);
            ps.setString(5, to);
            ps.setString(6, now);
            ps.setInt(7, reopened ? 1 : 0);
            ps.setLong(8, issueId);
            ps.executeUpdate();
        }
    }

    public void insertIssueLog(Connection c, long issueId, String from, String to,
                               String remark, String now) throws SQLException {
        String sql = "INSERT INTO issue_log(issue_id, from_status, to_status, remark, occurred_at) "
                   + "VALUES(?, ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, issueId);
            ps.setString(2, from);
            ps.setString(3, to);
            ps.setString(4, remark);
            ps.setString(5, now);
            ps.executeUpdate();
        }
    }

    /** 某条问题的处理记录，新的在前。 */
    public java.util.List<Model.IssueLog> issueLogs(Connection c, long issueId) throws SQLException {
        String sql = "SELECT id, issue_id, COALESCE(from_status,''), COALESCE(to_status,''), "
                   + "COALESCE(remark,''), occurred_at FROM issue_log "
                   + "WHERE issue_id = ? ORDER BY occurred_at DESC, id DESC";
        java.util.List<Model.IssueLog> out = new java.util.ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, issueId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Model.IssueLog(rs.getLong(1), rs.getLong(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6)));
                }
            }
        }
        return out;
    }

    // ---------------- 技术笔记 ----------------

    public List<Model.Note> notes(Connection c, long taskId) throws SQLException {
        List<Model.Note> out = new ArrayList<>();
        String sql = "SELECT id, COALESCE(task_id,0), title, COALESCE(category,''), "
                   + "COALESCE(symptom,''), COALESCE(root_cause,''), COALESCE(solution,''), "
                   + "COALESCE(time_cost_min,0), created_at "
                   + "FROM tech_note WHERE is_deleted = 0 AND (? = 0 OR task_id = ?) ORDER BY id DESC";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, taskId);
            ps.setLong(2, taskId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Model.Note(rs.getLong(1), rs.getLong(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                            rs.getInt(8), rs.getString(9)));
                }
            }
        }
        return out;
    }

    public long insertNote(Connection c, Long taskId, String title, String category,
                           String symptom, String rootCause, String solution, int timeCostMin)
            throws SQLException {
        String now = Times.now();
        String sql = "INSERT INTO tech_note(task_id, title, category, symptom, root_cause, solution, "
                   + "time_cost_min, created_at, updated_at) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            if (taskId == null) {
                ps.setNull(1, java.sql.Types.INTEGER);
            } else {
                ps.setLong(1, taskId);
            }
            ps.setString(2, title);
            ps.setString(3, category);
            ps.setString(4, symptom);
            ps.setString(5, rootCause);
            ps.setString(6, solution);
            ps.setInt(7, timeCostMin);
            ps.setString(8, now);
            ps.setString(9, now);
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    // ---------------- 内部工具 ----------------

    private List<Model.Task> mapTasks(ResultSet rs) throws SQLException {
        List<Model.Task> out = new ArrayList<>();
        while (rs.next()) {
            out.add(new Model.Task(
                    rs.getLong(1),          // id
                    rs.getLong(2),          // folderId
                    rs.getString(3),        // folderName
                    rs.getLong(4),          // projectId
                    rs.getString(5),        // projectName
                    rs.getString(6),        // title
                    rs.getString(7),        // description
                    rs.getString(8),        // status
                    rs.getString(9),        // priority
                    rs.getString(10),       // requester
                    rs.getString(11),       // owner
                    rs.getString(12),       // scheduledAt
                    rs.getString(13),       // place
                    rs.getString(14),       // planStart
                    rs.getString(15),       // planEnd
                    rs.getString(16),       // branchName
                    rs.getInt(17),          // reworkCount
                    rs.getInt(18),          // openIssues
                    rs.getInt(19) == 1,     // overdue
                    rs.getString(20),       // createdAt
                    rs.getString(21),       // updatedAt
                    rs.getString(22)));     // category
        }
        return out;
    }

    // ---------------- 字典（项目 / 任务组状态 / 任务状态 / 优先级 / 代码分支） ----------------

    public List<Model.DictItem> dictItems(Connection c, String kind, boolean includeArchived)
            throws SQLException {
        String sql = "SELECT id, kind, code, name, COALESCE(color,''), sort_no, archived, COALESCE(created_at,'') "
                   + "FROM dict_item WHERE kind = ?"
                   + (includeArchived ? "" : " AND archived = 0")
                   + " ORDER BY sort_no, id";
        List<Model.DictItem> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, kind);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Model.DictItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getInt(6), rs.getInt(7) == 1, rs.getString(8)));
                }
            }
        }
        return out;
    }

    public Model.DictItem findDict(Connection c, long id) throws SQLException {
        String sql = "SELECT id, kind, code, name, COALESCE(color,''), sort_no, archived, COALESCE(created_at,'') "
                   + "FROM dict_item WHERE id = ?";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new Model.DictItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getInt(6), rs.getInt(7) == 1, rs.getString(8));
                }
            }
        }
        return null;
    }

    public long insertDict(Connection c, String kind, String code, String name,
                           String color, int sortNo) throws SQLException {
        String sql = "INSERT INTO dict_item(kind, code, name, color, sort_no, created_at) VALUES(?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, kind);
            ps.setString(2, code);
            ps.setString(3, name);
            ps.setString(4, color == null ? "" : color);
            ps.setInt(5, sortNo);
            ps.setString(6, com.taskflow.core.Times.now());
            ps.executeUpdate();
            return generatedKey(ps);
        }
    }

    public void updateDict(Connection c, long id, String name, String color, int sortNo)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE dict_item SET name = ?, color = ?, sort_no = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setString(2, color == null ? "" : color);
            ps.setInt(3, sortNo);
            ps.setLong(4, id);
            ps.executeUpdate();
        }
    }

    /** 启用/停用（archived=1 表示停用）。两项互斥，只改这一个字段。 */
    public void archiveDict(Connection c, long id, boolean archived) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE dict_item SET archived = ? WHERE id = ?")) {
            ps.setInt(1, archived ? 1 : 0);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    /** 物理删除一条字典项（调用前必须已确认没有业务数据引用它）。 */
    public void deleteDictRow(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM dict_item WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** 这个字典项被多少条业务数据引用，用来阻止删掉正在用的项。 */
    public int dictUsage(Connection c, String kind, String code) throws SQLException {
        String sql;
        switch (kind) {
            case "project":
                sql = "SELECT (SELECT COUNT(*) FROM project WHERE biz_project_id = ("
                    + "  SELECT id FROM dict_item WHERE kind='project' AND code = ?)) "
                    + "+ (SELECT COUNT(*) FROM task WHERE biz_project_id = ("
                    + "  SELECT id FROM dict_item WHERE kind='project' AND code = ?))";
                break;
            case "stage":
                sql = "SELECT COUNT(*) FROM project WHERE stage = ?";
                break;
            case "task_status":
                sql = "SELECT COUNT(*) FROM task WHERE status = ? AND is_deleted = 0";
                break;
            case "priority":
                sql = "SELECT COUNT(*) FROM task WHERE priority = ? AND is_deleted = 0";
                break;
            case "branch":
                sql = "SELECT COUNT(*) FROM task WHERE branch_name = ? AND is_deleted = 0";
                break;
            case "category":
                sql = "SELECT COUNT(*) FROM task WHERE category = ? AND is_deleted = 0";
                break;
            default:
                return 0;
        }
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, code);
            if ("project".equals(kind)) {
                ps.setString(2, code);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** 按 kind + name 找字典项（新建任务时把名称映射回 id 用）。 */
    public Model.DictItem findDictByName(Connection c, String kind, String name) throws SQLException {
        String sql = "SELECT id, kind, code, name, COALESCE(color,''), sort_no, archived, COALESCE(created_at,'') "
                   + "FROM dict_item WHERE kind = ? AND name = ? AND archived = 0";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, kind);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new Model.DictItem(rs.getLong(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getInt(6), rs.getInt(7) == 1, rs.getString(8));
                }
            }
        }
        return null;
    }

    private long generatedKey(PreparedStatement ps) throws SQLException {
        try (ResultSet keys = ps.getGeneratedKeys()) {
            if (keys.next()) {
                return keys.getLong(1);
            }
            throw new SQLException("未能获取自增主键");
        }
    }
}


