package com.taskflow.db;

import com.taskflow.core.DomainException;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 极简迁移器：脚本按序号命名（001_init.sql、002_xxx.sql），
 * 已执行到哪个版本记录在 SQLite 库头的 user_version 里。
 * 规则：历史脚本永不修改，只追加新脚本。
 */
public final class Migrator {

    private static final String[] SCRIPTS = {
            "/migrations/001_init.sql",
            "/migrations/002_folder.sql",
            "/migrations/003_dict.sql",
            "/migrations/004_category.sql",
            "/migrations/005_task_status_free.sql",
            "/migrations/006_dict_time.sql",
            "/migrations/007_folder_owner.sql",
            "/migrations/008_checklist.sql",
            "/migrations/009_remind.sql",
            "/migrations/010_template.sql",
            "/migrations/011_view.sql",
            "/migrations/012_recur.sql",
            "/migrations/013_notify.sql",
            "/migrations/014_people_auth.sql",
            "/migrations/015_round_aborted.sql",
            "/migrations/016_neutral_wording.sql",
            "/migrations/017_wait_handover.sql",
            "/migrations/018_wait_submit_back.sql",
            "/migrations/019_folder_name_nonunique.sql"
    };

    private final Db db;

    public Migrator(Db db) {
        this.db = db;
    }

    public void migrate() {
        try (Connection c = db.open()) {
            int current = userVersion(c);
            int newest = versionOf(SCRIPTS[SCRIPTS.length - 1]);
            if (current > newest) {
                // 拿旧版程序打开新版库：迁移会全部跳过去，之后按旧结构读写新库，
                // 轻则报“no such column”，重则把数据写坏。宁可打不开，也不能让它动。
                throw new DomainException("这个数据库是更新版本的 TaskFlow 建的"
                        + "（结构版本 " + current + "，本程序只认到 " + newest + "）。\n"
                        + "请换回新版本的 TaskFlow 打开；用旧版本继续写，可能把数据写坏。");
            }
            for (String script : SCRIPTS) {
                int version = versionOf(script);
                if (version <= current) {
                    continue;
                }
                applyOne(c, script, version);
                current = version;
            }
            // 流转规则维护界面需要启用/排序/时间列。历史脚本约定不改，
            // 这里对所有版本（含曾被置到更高 user_version 的测试库）做幂等补列。
            ensureTransitionColumns(c);
            // 附件“移除”只做软标记，磁盘文件保留，需要移除时间列。
            ensureAttachmentColumns(c);
            // 回收站需要删除时间用于展示与排序。
            ensureTaskDeletedAt(c);
            // 任务组需要负责人列（与任务列表对齐）。
            ensureFolderColumns(c);
            // 个人中心：个人信息、免密登录、强制复核周期。
            ensureProfileColumns(c);
            // 人员信息：部门、性别（岗位复用 role 列），除姓名外都可空。
            ensurePersonColumns(c);
        } catch (SQLException e) {
            throw new DomainException("迁移失败: " + e.getMessage(), e);
        }
    }

    private void applyOne(Connection c, String script, int version) throws SQLException {
        String sql = readResource(script);
        boolean oldAuto = c.getAutoCommit();
        // 重建表的脚本必须在关闭外键的情况下执行：SQLite 的 DROP TABLE 会隐式删行，
        // 外键开着时会把子表（task_status_log / test_round / test_issue）的数据级联删掉。
        // PRAGMA foreign_keys 在事务里无效，所以必须在 setAutoCommit(false) 之前设置。
        try (Statement st = c.createStatement()) {
            st.execute("PRAGMA foreign_keys=OFF");
        }
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            for (String stmt : splitStatements(sql)) {
                st.execute(stmt);
            }
            st.execute("PRAGMA user_version=" + version);
            c.commit();
        } catch (SQLException e) {
            try {
                c.rollback();
            } catch (SQLException ignored) {
                // 保留原始异常
            }
            throw new DomainException("执行迁移脚本失败 " + script + ": " + e.getMessage(), e);
        } finally {
            c.setAutoCommit(oldAuto);
            try (Statement st = c.createStatement()) {
                st.execute("PRAGMA foreign_keys=ON");
            }
        }
    }

    private static int userVersion(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("PRAGMA user_version")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /** status_transition 早期只有 5 列，按需补齐维护界面用到的列；已存在则跳过。 */
    private static void ensureTransitionColumns(Connection c) throws SQLException {
        java.util.Set<String> cols = new java.util.HashSet<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(status_transition)")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        if (cols.isEmpty()) {
            return; // 表还没建（异常情况），不在这里处理
        }
        try (Statement st = c.createStatement()) {
            if (!cols.contains("enabled")) {
                st.execute("ALTER TABLE status_transition ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1");
            }
            if (!cols.contains("sort_no")) {
                st.execute("ALTER TABLE status_transition ADD COLUMN sort_no INTEGER NOT NULL DEFAULT 0");
            }
            if (!cols.contains("created_at")) {
                st.execute("ALTER TABLE status_transition ADD COLUMN created_at TEXT");
                st.execute("UPDATE status_transition SET created_at = datetime('now','localtime') "
                        + "WHERE created_at IS NULL");
            }
        }
    }

    /** attachment 早期没有软移除标记；界面移除附件时保留磁盘文件，只置 removed=1。 */
    private static void ensureAttachmentColumns(Connection c) throws SQLException {
        java.util.Set<String> cols = new java.util.HashSet<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(attachment)")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        if (cols.isEmpty()) {
            return;
        }
        try (Statement st = c.createStatement()) {
            if (!cols.contains("removed")) {
                st.execute("ALTER TABLE attachment ADD COLUMN removed INTEGER NOT NULL DEFAULT 0");
            }
            if (!cols.contains("removed_at")) {
                st.execute("ALTER TABLE attachment ADD COLUMN removed_at TEXT");
            }
        }
    }

    /** 回收站展示删除时间；早期 task 表只有 is_deleted。 */
    private static void ensureTaskDeletedAt(Connection c) throws SQLException {
        java.util.Set<String> cols = new java.util.HashSet<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(task)")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        if (cols.isEmpty() || cols.contains("deleted_at")) {
            return;
        }
        try (Statement st = c.createStatement()) {
            st.execute("ALTER TABLE task ADD COLUMN deleted_at TEXT");
            // 历史已软删数据没有删除时间，用更新时间兜底，避免回收站时间列为空
            st.execute("UPDATE task SET deleted_at = updated_at WHERE is_deleted = 1 AND deleted_at IS NULL");
        }
    }

    /** 任务组负责人：007 已经加过列，这里再兜一次，兼容被手工改过 / 老版本停留的库。 */
    private static void ensureFolderColumns(Connection c) throws SQLException {
        java.util.Set<String> cols = new java.util.HashSet<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(project)")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        if (cols.isEmpty() || cols.contains("owner")) {
            return;
        }
        try (Statement st = c.createStatement()) {
            st.execute("ALTER TABLE project ADD COLUMN owner TEXT NOT NULL DEFAULT ''");
        }
    }

    /**
     * 个人中心用到的列：真实姓名、手机、邮箱、免密开关、上次验证时间、复核周期。
     * 用补列而不是新脚本，是因为 app_user 表在老库里可能存在但没有这些列。
     */
    private static void ensureProfileColumns(Connection c) throws SQLException {
        java.util.Set<String> cols = new java.util.HashSet<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(app_user)")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        if (cols.isEmpty()) {
            return; // 账号表还没建（014 未跑），不在这里处理
        }
        try (Statement st = c.createStatement()) {
            if (!cols.contains("real_name")) {
                st.execute("ALTER TABLE app_user ADD COLUMN real_name TEXT NOT NULL DEFAULT ''");
            }
            if (!cols.contains("phone")) {
                st.execute("ALTER TABLE app_user ADD COLUMN phone TEXT NOT NULL DEFAULT ''");
            }
            if (!cols.contains("email")) {
                st.execute("ALTER TABLE app_user ADD COLUMN email TEXT NOT NULL DEFAULT ''");
            }
            if (!cols.contains("remember_login")) {
                st.execute("ALTER TABLE app_user ADD COLUMN remember_login INTEGER NOT NULL DEFAULT 0");
            }
            if (!cols.contains("pwd_verified_at")) {
                st.execute("ALTER TABLE app_user ADD COLUMN pwd_verified_at TEXT");
            }
            if (!cols.contains("verify_days")) {
                st.execute("ALTER TABLE app_user ADD COLUMN verify_days INTEGER NOT NULL DEFAULT 30");
            }
        }
    }

    /** 人员表补列：部门、性别。只有姓名必填，其它都允许空着慢慢补。 */
    private static void ensurePersonColumns(Connection c) throws SQLException {
        java.util.Set<String> cols = new java.util.HashSet<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(person)")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        if (cols.isEmpty()) {
            return;
        }
        try (Statement st = c.createStatement()) {
            if (!cols.contains("department")) {
                st.execute("ALTER TABLE person ADD COLUMN department TEXT NOT NULL DEFAULT ''");
            }
            if (!cols.contains("gender")) {
                st.execute("ALTER TABLE person ADD COLUMN gender TEXT NOT NULL DEFAULT ''");
            }
        }
    }

    private static int versionOf(String script) {
        String name = script.substring(script.lastIndexOf('/') + 1);
        int idx = name.indexOf('_');
        return Integer.parseInt(name.substring(0, idx));
    }

    private static String readResource(String path) {
        try (InputStream in = Migrator.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new DomainException("找不到迁移脚本: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new DomainException("读取迁移脚本失败: " + path, e);
        }
    }

    /**
     * 按语句分割。脚本约定：每条语句以行尾分号结束，不使用 BEGIN...END 块
     * （因此 FTS5 同步触发器这类结构不在 SQL 脚本里，搜索结果走 LIKE 查询）。
     */
    private static List<String> splitStatements(String sql) {
        List<String> out = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        for (String rawLine : sql.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("--")) {
                continue;
            }
            buf.append(rawLine).append('\n');
            if (line.endsWith(";")) {
                String s = buf.toString().trim();
                out.add(s.substring(0, s.length() - 1));
                buf.setLength(0);
            }
        }
        String rest = buf.toString().trim();
        if (!rest.isEmpty()) {
            out.add(rest);
        }
        return out;
    }
}
