package com.taskflow.db;

import com.taskflow.core.Model;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 人员名单与本地账号的 SQL。表结构见 migrations/014_people_auth.sql。
 * 只处理"怎么说 SQL"，密码学与业务规则都在 AccountService。
 */
public final class AccountDao {

    /** 账号密码行：盐、哈希、迭代次数，密保口令同一套。 */
    public record Cred(String username, String pwdSalt, String pwdHash, int pwdIter,
                       String phraseSalt, String phraseHash, String phraseHint) {
    }

    // ================= 人员名单 =================

    /**
     * 「我自己」在人员名单里的固定 id。
     * 单机台账只有一个真人用户，把他自己钉在 0 号，新增任务时负责人留空就默认是他，
     * 不用先把自己手填进名单；真正建进来的人从 1 号开始往上递增。
     */
    public static final long SELF_ID = 0L;

    /** 名单行（含停用）；自己那条（id=0）不列出来，界面上不该让用户去改/删自己。 */
    public List<Model.Person> people(Connection c, boolean includeInactive) throws SQLException {
        String sql = "SELECT id, name, COALESCE(department,''), COALESCE(role,''), COALESCE(gender,''),"
                + " COALESCE(phone,''), is_active, sort_no FROM person WHERE id <> " + SELF_ID
                + (includeInactive ? "" : " AND is_active=1")
                + " ORDER BY sort_no, name";
        List<Model.Person> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Model.Person(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getInt(7) == 1, rs.getInt(8)));
            }
        }
        return out;
    }

    /** 自己那条（id=0）；老库还没初始化出来时为 null。 */
    public Model.Person selfPerson(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, name, COALESCE(department,''), COALESCE(role,''), COALESCE(gender,''),"
                        + " COALESCE(phone,''), is_active, sort_no FROM person WHERE id = " + SELF_ID)) {
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new Model.Person(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getInt(7) == 1, rs.getInt(8));
            }
        }
    }

    /**
     * 确保 id=0 的「我自己」在名单里：没有就建，名字变了就跟着改。
     * 名字为空时保留原名；连原名都没有就写「我」，让负责人列至少看得出是谁。
     */
    public void ensureSelfPerson(Connection c, String name) throws SQLException {
        String nm = name == null ? "" : name.trim();
        Model.Person cur = selfPerson(c);
        if (cur == null) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO person(id, name, department, role, gender, phone, is_active, sort_no)"
                            + " VALUES(?,?,'','','','',1,-1000)")) {
                ps.setLong(1, SELF_ID);
                ps.setString(2, nm.isEmpty() ? "我" : nm);
                ps.executeUpdate();
            }
            return;
        }
        if (!nm.isEmpty() && !nm.equals(cur.name())) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE person SET name=? WHERE id=?")) {
                ps.setString(1, nm);
                ps.setLong(2, SELF_ID);
                ps.executeUpdate();
            }
        }
    }

    public Long personId(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM person WHERE name=? ORDER BY is_active DESC, id LIMIT 1")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    /** 名单里没有就建一条，返回 id。历史任务里出现过的名字靠它落地。 */
    public long ensurePerson(Connection c, String name) throws SQLException {
        Long id = personId(c, name);
        if (id != null) {
            // 在名单里但被停用：个人中心把自己名字填进来，说明这人在用，顺手恢复
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE person SET is_active=1 WHERE id=? AND is_active=0")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            }
            return id;
        }
        return insertPerson(c, name, "", "", "", "");
    }

    public long insertPerson(Connection c, String name, String department, String role,
                             String gender, String phone) throws SQLException {
        int sortNo;
        // 排序号从 10 起按 10 递增；自己那条（id=0）的 -1000 不参与，免得新建的人跟在它后面
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(MAX(sort_no),0)+10 FROM person WHERE id <> " + SELF_ID);
             ResultSet rs = ps.executeQuery()) {
            sortNo = rs.next() ? rs.getInt(1) : 10;
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO person(name, department, role, gender, phone, is_active, sort_no)"
                        + " VALUES(?,?,?,?,?,1,?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, department == null ? "" : department);
            ps.setString(3, role == null ? "" : role);
            ps.setString(4, gender == null ? "" : gender);
            ps.setString(5, phone == null ? "" : phone);
            ps.setInt(6, sortNo);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    public void updatePerson(Connection c, long id, String name, String department, String role,
                             String gender, String phone, boolean active) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE person SET name=?, department=?, role=?, gender=?, phone=?, is_active=? WHERE id=?")) {
            ps.setString(1, name);
            ps.setString(2, department == null ? "" : department);
            ps.setString(3, role == null ? "" : role);
            ps.setString(4, gender == null ? "" : gender);
            ps.setString(5, phone == null ? "" : phone);
            ps.setInt(6, active ? 1 : 0);
            ps.setLong(7, id);
            ps.executeUpdate();
        }
    }

    public int countByName(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM person WHERE name=?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public void deletePerson(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM person WHERE id=?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** 把任务/任务组里写错的名字统一改成正确写法（整理名单时用）。 */
    public int repointName(Connection c, String from, String to) throws SQLException {
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement("UPDATE task SET owner=? WHERE trim(owner)=?")) {
            ps.setString(1, to);
            ps.setString(2, from);
            n += ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE task SET requester=? WHERE trim(requester)=?")) {
            ps.setString(1, to);
            ps.setString(2, from);
            n += ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE project SET owner=? WHERE trim(owner)=?")) {
            ps.setString(1, to);
            ps.setString(2, from);
            n += ps.executeUpdate();
        }
        return n;
    }

    // ================= 本地账号 =================

    public boolean hasUser(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM app_user");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getInt(1) > 0;
        }
    }

    public Cred cred(Connection c, String username) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT username, pwd_salt, pwd_hash, pwd_iter, phrase_salt, phrase_hash,"
                        + " COALESCE(phrase_hint,'') FROM app_user WHERE username=?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new Cred(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                        rs.getString(5), rs.getString(6), rs.getString(7));
            }
        }
    }

    public String firstUsername(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT username FROM app_user ORDER BY id LIMIT 1");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    public void insertUser(Connection c, String username, String pwdSalt, String pwdHash, int pwdIter,
                           String phraseSalt, String phraseHash, String phraseHint, String now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO app_user(username, pwd_salt, pwd_hash, pwd_iter, phrase_salt, phrase_hash,"
                        + " phrase_hint, remember_login, pwd_verified_at, verify_days, created_at, updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,0,?,30,?,?)")) {
            ps.setString(1, username);
            ps.setString(2, pwdSalt);
            ps.setString(3, pwdHash);
            ps.setInt(4, pwdIter);
            ps.setString(5, phraseSalt);
            ps.setString(6, phraseHash);
            ps.setString(7, phraseHint);
            ps.setString(8, now);
            ps.setString(9, now);
            ps.setString(10, now);
            ps.executeUpdate();
        }
    }

    public void updatePassword(Connection c, String username, String salt, String hash, int iter, String now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE app_user SET pwd_salt=?, pwd_hash=?, pwd_iter=?, pwd_verified_at=?, updated_at=?"
                        + " WHERE username=?")) {
            ps.setString(1, salt);
            ps.setString(2, hash);
            ps.setInt(3, iter);
            ps.setString(4, now);
            ps.setString(5, now);
            ps.setString(6, username);
            ps.executeUpdate();
        }
    }

    public void updatePhrase(Connection c, String username, String salt, String hash, String hint, String now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE app_user SET phrase_salt=?, phrase_hash=?, phrase_hint=?, updated_at=? WHERE username=?")) {
            ps.setString(1, salt);
            ps.setString(2, hash);
            ps.setString(3, hint == null ? "" : hint);
            ps.setString(4, now);
            ps.setString(5, username);
            ps.executeUpdate();
        }
    }

    public void logLogin(Connection c, String username, boolean ok, String at, String note) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO login_log(username, ok, at, note) VALUES(?,?,?,?)")) {
            ps.setString(1, username);
            ps.setInt(2, ok ? 1 : 0);
            ps.setString(3, at);
            ps.setString(4, note == null ? "" : note);
            ps.executeUpdate();
        }
    }

    public int recentFailures(Connection c, String username, int limit) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM (SELECT ok FROM login_log WHERE username=? ORDER BY id DESC LIMIT ?)"
                        + " WHERE ok=0")) {
            ps.setString(1, username);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public Model.Profile profile(Connection c, String username) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT username, COALESCE(real_name,''), COALESCE(phone,''), COALESCE(email,''),"
                        + " remember_login, pwd_verified_at, verify_days FROM app_user WHERE username=?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new Model.Profile(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5) == 1, rs.getString(6), rs.getInt(7));
            }
        }
    }

    public void updateProfile(Connection c, String username, String realName, String phone, String email,
                              String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE app_user SET real_name=?, phone=?, email=?, updated_at=? WHERE username=?")) {
            ps.setString(1, realName == null ? "" : realName);
            ps.setString(2, phone == null ? "" : phone);
            ps.setString(3, email == null ? "" : email);
            ps.setString(4, now);
            ps.setString(5, username);
            ps.executeUpdate();
        }
    }

    public void markVerified(Connection c, String username, String at) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE app_user SET pwd_verified_at=? WHERE username=?")) {
            ps.setString(1, at);
            ps.setString(2, username);
            ps.executeUpdate();
        }
    }

    public void setRemember(Connection c, String username, boolean remember, String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE app_user SET remember_login=?, updated_at=? WHERE username=?")) {
            ps.setInt(1, remember ? 1 : 0);
            ps.setString(2, now);
            ps.setString(3, username);
            ps.executeUpdate();
        }
    }

    public void setVerifyDays(Connection c, String username, int days, String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE app_user SET verify_days=?, updated_at=? WHERE username=?")) {
            ps.setInt(1, days);
            ps.setString(2, now);
            ps.setString(3, username);
            ps.executeUpdate();
        }
    }

    public List<String> recentLogins(Connection c, int limit) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT at, ok, COALESCE(note,'') FROM login_log ORDER BY id DESC LIMIT ?")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1).replace('T', ' ')
                            + (rs.getInt(2) == 1 ? "  登录成功" : "  失败")
                            + (rs.getString(3).isBlank() ? "" : "  " + rs.getString(3)));
                }
            }
        }
        return out;
    }
}
