package com.taskflow.service;

import com.taskflow.core.DomainException;
import com.taskflow.core.Model;
import com.taskflow.core.Times;
import com.taskflow.db.AccountDao;
import com.taskflow.db.Db;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人员名单 + 本地账号。
 *
 * 单机台账只有一条本地账号，密码用 PBKDF2-HMAC-SHA256 存盐存哈希，不存明文；
 * 账号体系按"未来可能联网多人用"设计，所以人员（person）与账号（app_user）分表。
 */
public final class AccountService {

    /** PBKDF2 迭代次数。12 万次在现代机器上约 60~100ms，肉眼无感、暴力破解代价大。 */
    public static final int ITER = 120_000;
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;

    /** 强制复核密码的周期上限/默认值：可配，但最多 90 天，太长等于没免密的保护。 */
    public static final int VERIFY_MAX_DAYS = 90;
    public static final int VERIFY_DEFAULT_DAYS = 30;

    private final Db db;
    private final AccountDao dao = new AccountDao();
    private final SecureRandom random = new SecureRandom();
    private volatile String currentUser;

    public AccountService(Db db) {
        this.db = db;
    }

    // ================= 人员名单 =================

    public List<Model.Person> people() {
        return people(true);
    }

    public List<Model.Person> people(boolean includeInactive) {
        return db.read(c -> dao.people(c, includeInactive));
    }

    public List<String> peopleNames() {
        List<String> out = new ArrayList<>();
        // 自己排在最前面：负责人下拉里默认就能点到「我」，不用先把自己填进名单
        String self = selfName();
        if (!self.isBlank()) {
            out.add(self);
        }
        for (Model.Person p : people(false)) {
            if (!p.name().equalsIgnoreCase(self)) {
                out.add(p.name());
            }
        }
        return out;
    }

    /** 「我自己」在名单里的名字（id=0 那条）；老库还没初始化时返回空串。 */
    public String selfName() {
        Model.Person p = db.read(dao::selfPerson);
        return p == null ? "" : p.name();
    }

    /**
     * 确保「我自己」在人员名单里（id=0），名字以传入的为准。
     * 初始化账号时调一次，之后「我的名字」/真实姓名改了也跟着改。
     */
    public void ensureSelf(String name) {
        String nm = name == null ? "" : name.trim();
        if (nm.isEmpty()) {
            // 没填「我的名字」就退回个人中心的真实姓名，再退回账号名，最后才写「我」
            try {
                Model.Profile pr = profile();
                if (pr != null) {
                    nm = pr.realName() == null ? "" : pr.realName().trim();
                }
            } catch (RuntimeException ignored) {
                // 读不到资料就继续往下退
            }
        }
        if (nm.isEmpty()) {
            // 都没填就写「我」——账号名是登录凭证，写进负责人列像一串代号，不如「我」直白
            nm = "我";
        }
        String finalName = nm;
        db.txVoid(c -> dao.ensureSelfPerson(c, finalName));
    }

    public long addPerson(String name) {
        return addPerson(name, "", "", "", "");
    }

    public long addPerson(String name, String phone, String role) {
        return addPerson(name, phone, role, "", "");
    }

    public long addPerson(String name, String phone, String role, String department, String gender) {
        String nm = requireText("姓名", name, 1, 32);
        return db.tx(c -> {
            if (dao.countByName(c, nm) > 0) {
                throw new DomainException("名单里已经有「" + nm + "」了，直接选它就行");
            }
            return dao.insertPerson(c, nm, department, role, gender, phone);
        });
    }

    /** 名单里没有就补一条（历史任务里的名字自动落地，不打断录入）。 */
    public void ensurePerson(String name) {
        String nm = name == null ? "" : name.trim();
        if (nm.isEmpty()) {
            return;
        }
        db.txVoid(c -> dao.ensurePerson(c, nm));
    }

    public void updatePerson(long id, String name, String phone, String role, boolean active) {
        updatePerson(id, name, phone, role, "", "", active);
    }

    public void updatePerson(long id, String name, String phone, String role, String department,
                             String gender, boolean active) {
        String nm = requireText("姓名", name, 1, 32);
        db.txVoid(c -> {
            Long owner = dao.personId(c, nm);
            if (owner != null && owner != id) {
                throw new DomainException("名单里已经有「" + nm + "」了，不能改成同名");
            }
            dao.updatePerson(c, id, nm, department, role, gender, phone, active);
        });
    }

    /** 人员名单导出成 xlsx：给行政/HR 对花名册，也方便批量改完再导回来。 */
    public void exportPeople(java.nio.file.Path target) throws java.io.IOException {
        java.util.List<String> head = java.util.List.of("姓名", "部门", "岗位", "性别", "联系方式", "状态");
        java.util.List<java.util.List<String>> rows = new java.util.ArrayList<>();
        for (Model.Person p : people(true)) {
            rows.add(java.util.List.of(nz(p.name()), nz(p.department()), nz(p.role()),
                    nz(p.gender()), nz(p.phone()), p.active() ? "在用" : "停用"));
        }
        Xlsx.write(target, "人员名单", head, rows);
    }

    /** 导出一份空白模板：只有表头和两行示例，填完再导回来。 */
    public void exportPeopleTemplate(java.nio.file.Path target) throws java.io.IOException {
        Xlsx.write(target, "人员名单",
                java.util.List.of("姓名", "部门", "岗位", "性别", "联系方式", "状态"),
                java.util.List.of(
                        java.util.List.of("张三", "订单中心", "后端", "男", "13900000001", "在用"),
                        java.util.List.of("李四", "平台组", "测试", "女", "", "在用")));
    }

    /**
     * 从 xlsx 导入人员：按表头认列（列顺序随便换），没有表头就按默认顺序读。
     * 同名的按「非空字段才覆盖」更新，空单元格不会把已有资料清掉。
     * 只有姓名是必需的，姓名空着的行直接跳过（不报错，防止表格里的空行卡住整批）。
     *
     * @return 导入（新增 + 更新）成功的行数
     */
    public int importPeople(java.nio.file.Path file) throws java.io.IOException {
        java.util.List<java.util.List<String>> all = XlsxImport.read(file);
        if (all.isEmpty()) {
            throw new DomainException("这个表格是空的，第一行请写：姓名、部门、岗位、性别、联系方式、状态");
        }
        int nameCol = 0;
        int depCol = 1;
        int roleCol = 2;
        int genderCol = 3;
        int phoneCol = 4;
        int stateCol = 5;
        int from = 0;
        // 第一行是表头还是数据？看有没有「姓名」两个字
        java.util.List<String> first = all.get(0);
        boolean header = first.stream().anyMatch(s -> s != null && s.replace(" ", "").contains("姓名"));
        if (header) {
            from = 1;
            // 表头里没出现的列就置 -1：否则「只有姓名+岗位」的表会把第 1 列的岗位
            // 当成部门写回去，一次导入就把部门全冲成岗位名
            nameCol = -1;
            depCol = -1;
            roleCol = -1;
            genderCol = -1;
            phoneCol = -1;
            stateCol = -1;
            for (int i = 0; i < first.size(); i++) {
                String h = first.get(i) == null ? "" : first.get(i).replace(" ", "");
                if (h.contains("姓名") || h.equals("名字")) {
                    nameCol = i;
                } else if (h.contains("部门")) {
                    depCol = i;
                } else if (h.contains("岗位") || h.contains("职位")) {
                    roleCol = i;
                } else if (h.contains("性别")) {
                    genderCol = i;
                } else if (h.contains("联系") || h.contains("手机") || h.contains("电话")) {
                    phoneCol = i;
                } else if (h.contains("状态")) {
                    stateCol = i;
                }
            }
            if (nameCol < 0) {
                nameCol = 0;
            }
        }
        java.util.Map<String, Model.Person> exist = new java.util.LinkedHashMap<>();
        for (Model.Person p : people(true)) {
            exist.put(p.name(), p);
        }
        int done = 0;
        for (int r = from; r < all.size(); r++) {
            java.util.List<String> row = all.get(r);
            String name = cell(row, nameCol);
            if (name.isEmpty()) {
                continue;
            }
            String dep = cell(row, depCol);
            String role = cell(row, roleCol);
            String gender = cell(row, genderCol);
            String phone = cell(row, phoneCol);
            String state = cell(row, stateCol);
            boolean active = !(state.contains("停用") || state.equalsIgnoreCase("停")
                    || state.equals("0") || state.equalsIgnoreCase("false"));
            Model.Person old = exist.get(name);
            if (old == null) {
                addPerson(name, phone, role, dep, gender);
                if (!active) {
                    for (Model.Person p : people(true)) {
                        if (p.name().equals(name)) {
                            updatePerson(p.id(), name, phone, role, dep, gender, false);
                            break;
                        }
                    }
                }
                done++;
            } else {
                updatePerson(old.id(), name,
                        phone.isEmpty() ? old.phone() : phone,
                        role.isEmpty() ? old.role() : role,
                        dep.isEmpty() ? old.department() : dep,
                        gender.isEmpty() ? old.gender() : gender,
                        state.isEmpty() ? old.active() : active);
                done++;
            }
        }
        return done;
    }

    private static String cell(java.util.List<String> row, int idx) {
        if (row == null || idx < 0 || idx >= row.size()) {
            return "";
        }
        String v = row.get(idx);
        return v == null ? "" : v.trim();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * 删除人员：没有任何任务引用就真删；有引用则停用（历史记录里的名字不能凭空消失）。
     * 返回 true 表示真删了。
     */
    public boolean removePerson(long id) {
        return db.tx(c -> {
            Model.Person target = null;
            for (Model.Person p : dao.people(c, true)) {
                if (p.id() == id) {
                    target = p;
                    break;
                }
            }
            if (target == null) {
                throw new DomainException("这条人员已经不在了，刷新一下列表");
            }
            int used;
            try (var ps = c.prepareStatement(
                    "SELECT (SELECT COUNT(*) FROM task WHERE owner=? OR requester=?)"
                            + " + (SELECT COUNT(*) FROM project WHERE owner=?)")) {
                ps.setString(1, target.name());
                ps.setString(2, target.name());
                ps.setString(3, target.name());
                try (var rs = ps.executeQuery()) {
                    used = rs.next() ? rs.getInt(1) : 0;
                }
            }
            if (used > 0) {
                dao.updatePerson(c, id, target.name(), target.department(), target.role(),
                        target.gender(), target.phone(), false);
                return false;
            }
            dao.deletePerson(c, id);
            return true;
        });
    }

    /**
     * 整理名单：去掉首尾空格、合并同名（后者改成前者的写法，任务引用一起改）。
     * 返回被合并掉的条数。
     */
    public int normalizePeople() {
        return db.tx(c -> {
            List<Model.Person> all = dao.people(c, true);
            Map<String, Long> firstByClean = new LinkedHashMap<>();
            int merged = 0;
            for (Model.Person p : all) {
                String clean = p.name() == null ? "" : p.name().trim();
                if (clean.isEmpty()) {
                    continue;
                }
                Long keep = firstByClean.get(clean);
                if (keep == null) {
                    firstByClean.put(clean, p.id());
                    if (!clean.equals(p.name())) {
                        dao.repointName(c, p.name(), clean);
                        dao.updatePerson(c, p.id(), clean, p.department(), p.role(), p.gender(),
                                p.phone(), p.active());
                    }
                } else {
                    dao.repointName(c, p.name(), clean);
                    dao.deletePerson(c, p.id());
                    merged++;
                }
            }
            return merged;
        });
    }

    // ================= 本地账号 =================

    public boolean hasUser() {
        return db.read(dao::hasUser);
    }

    public String firstUsername() {
        return db.read(dao::firstUsername);
    }

    /** 当前登录的人；没登录时为 null。 */
    public String currentUser() {
        return currentUser;
    }

    public void markLoggedIn(String username) {
        this.currentUser = username;
    }

    public void logout() {
        this.currentUser = null;
    }

    /** 密保提示：忘记密码时用来确认"是本人"。 */
    public String phraseHint(String username) {
        String u = username == null ? "" : username.trim();
        return db.read(c -> {
            AccountDao.Cred cred = dao.cred(c, u);
            return cred == null ? "" : cred.phraseHint();
        });
    }

    /** 首次启动：建账号。密码与密保口令都必须自己记住，没有找回通道。 */
    public void setup(String username, String password, String phrase, String phraseHint) {
        String u = requireText("账号", username, 2, 32);
        checkPassword(password);
        checkPhrase(phrase);
        String salt = newSalt();
        String phraseSalt = newSalt();
        String now = Times.now();
        db.txVoid(c -> {
            dao.insertUser(c, u, salt, hash(password, salt, ITER), ITER,
                    phraseSalt, hash(phrase, phraseSalt, ITER), phraseHint, now);
            // 初始化用户：把自己（id=0）直接放进人员名单，之后新增任务不用先填自己
            dao.ensureSelfPerson(c, "");
        });
        currentUser = u;
    }

    /** 免密登录：只用于"已经在这台机器上验过密码且没过复核期"的场景，不校验密码。 */
    public void autoLogin(String username) {
        if (username == null || username.isBlank()) {
            return;
        }
        currentUser = username;
        String at = Times.now();
        db.txVoid(c -> dao.logLogin(c, username, true, at, "免密登录"));
    }

    public boolean login(String username, String password) {
        String u = username == null ? "" : username.trim();
        String at = Times.now();
        return db.tx(c -> {
            AccountDao.Cred cred = dao.cred(c, u);
            boolean ok = cred != null && MessageDigest.isEqual(
                    hash(password == null ? "" : password, cred.pwdSalt(), cred.pwdIter()).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    cred.pwdHash().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            dao.logLogin(c, u, ok, at, ok ? "" : "密码错误");
            if (ok) {
                currentUser = u;
            }
            return ok;
        });
    }

    public void changePassword(String oldPassword, String newPassword) {
        String u = requireUser();
        checkPassword(newPassword);
        String at = Times.now();
        db.txVoid(c -> {
            AccountDao.Cred cred = dao.cred(c, u);
            if (cred == null || !sameHash(oldPassword, cred.pwdSalt(), cred.pwdHash(), cred.pwdIter())) {
                throw new DomainException("原密码不对");
            }
            String salt = newSalt();
            dao.updatePassword(c, u, salt, hash(newPassword, salt, ITER), ITER, at);
            dao.logLogin(c, u, true, at, "修改密码");
        });
    }

    /** 忘记密码：用密保口令重置。 */
    public void resetByPhrase(String username, String phrase, String newPassword) {
        String u = requireText("账号", username, 2, 32);
        checkPassword(newPassword);
        String at = Times.now();
        db.txVoid(c -> {
            AccountDao.Cred cred = dao.cred(c, u);
            if (cred == null) {
                throw new DomainException("没有这个账号");
            }
            if (!sameHash(phrase, cred.phraseSalt(), cred.phraseHash(), cred.pwdIter())) {
                dao.logLogin(c, u, false, at, "密保口令错误");
                throw new DomainException("密保口令不对");
            }
            String salt = newSalt();
            dao.updatePassword(c, u, salt, hash(newPassword, salt, ITER), ITER, at);
            dao.logLogin(c, u, true, at, "密保重置密码");
        });
    }

    public void changePhrase(String oldPhrase, String newPhrase, String newHint) {
        String u = requireUser();
        checkPhrase(newPhrase);
        String at = Times.now();
        db.txVoid(c -> {
            AccountDao.Cred cred = dao.cred(c, u);
            if (cred == null || !sameHash(oldPhrase, cred.phraseSalt(), cred.phraseHash(), cred.pwdIter())) {
                throw new DomainException("原密保口令不对");
            }
            String salt = newSalt();
            dao.updatePhrase(c, u, salt, hash(newPhrase, salt, ITER), newHint, at);
        });
    }

    public List<String> recentLogins(int limit) {
        return db.read(c -> dao.recentLogins(c, limit));
    }

    // ================= 个人中心 =================

    public Model.Profile profile() {
        String u = requireUser();
        Model.Profile p = db.read(c -> dao.profile(c, u));
        if (p == null) {
            throw new DomainException("账号资料不见了，重新登录试试");
        }
        return p;
    }

    public void updateProfile(String realName, String phone, String email) {
        String u = requireUser();
        String em = email == null ? "" : email.trim();
        if (!em.isEmpty() && !em.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")) {
            throw new DomainException("邮箱格式不对（需要形如 name@example.com）");
        }
        String rn = realName == null ? "" : realName.trim();
        String at = Times.now();
        db.txVoid(c -> {
            dao.updateProfile(c, u, rn, phone, em, at);
            // 姓名进名单：负责人下拉里就能直接选到自己
            if (!rn.isEmpty()) {
                dao.ensurePerson(c, rn);
            }
        });
    }

    public boolean verifyPassword(String password) {
        String u = requireUser();
        return db.read(c -> {
            AccountDao.Cred cred = dao.cred(c, u);
            return cred != null && sameHash(password, cred.pwdSalt(), cred.pwdHash(), cred.pwdIter());
        });
    }

    /** 开免密必须先验密码：否则谁摸到这台机器都能直接进去。 */
    public void setRemember(boolean remember, String password) {
        String u = requireUser();
        if (!verifyPassword(password)) {
            throw new DomainException("密码不对，免密登录没开成");
        }
        String at = Times.now();
        db.txVoid(c -> {
            dao.setRemember(c, u, remember, at);
            dao.markVerified(c, u, at);
            dao.logLogin(c, u, true, at, remember ? "开启免密登录" : "关闭免密登录");
        });
    }

    /** 刚刚在个人中心验过密码：把复核时间刷新，免密期重新起算。 */
    public void markVerifiedNow() {
        String u = requireUser();
        String at = Times.now();
        db.txVoid(c -> dao.markVerified(c, u, at));
    }

    /** 复核周期：可以调短，最短 1 天；调长最多 90 天，超了按 90 存。 */
    public void setVerifyDays(int days) {
        String u = requireUser();
        int d = Math.max(1, Math.min(VERIFY_MAX_DAYS, days));
        String at = Times.now();
        db.txVoid(c -> dao.setVerifyDays(c, u, d, at));
    }

    /** 能不能跳过密码直接进主界面：开了免密、且上次验证还没到期。 */
    public boolean canSkipPassword() {
        String u = currentUser != null ? currentUser : firstUsername();
        if (u == null) {
            return false;
        }
        Model.Profile p = db.read(c -> dao.profile(c, u));
        if (p == null || !p.remember() || p.verifiedAt() == null || p.verifiedAt().isBlank()) {
            return false;
        }
        LocalDateTime last = Times.parse(p.verifiedAt());
        if (last == null) {
            return false;
        }
        return Duration.between(last, LocalDateTime.now()).toDays() < Math.max(1, p.verifyDays());
    }

    /** 距离下次强制输密码还有几天；已到期返回 0。 */
    public long daysUntilRecheck() {
        String u = currentUser != null ? currentUser : firstUsername();
        if (u == null) {
            return 0;
        }
        Model.Profile p = db.read(c -> dao.profile(c, u));
        if (p == null || p.verifiedAt() == null || p.verifiedAt().isBlank()) {
            return 0;
        }
        LocalDateTime last = Times.parse(p.verifiedAt());
        if (last == null) {
            return 0;
        }
        long left = Math.max(1, p.verifyDays())
                - Duration.between(last, LocalDateTime.now()).toDays();
        return Math.max(0, left);
    }

    /** 最近 limit 次登录里的失败次数（提示用，不做锁定）。 */
    public int recentFailures(String username, int limit) {
        String u = username == null ? "" : username.trim();
        return db.read(c -> dao.recentFailures(c, u, limit));
    }

    // ================= 内部 =================

    private String requireUser() {
        String u = currentUser;
        if (u == null || u.isBlank()) {
            throw new DomainException("还没登录");
        }
        return u;
    }

    private boolean sameHash(String raw, String salt, String expected, int iter) {
        return MessageDigest.isEqual(
                hash(raw == null ? "" : raw, salt, iter).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                expected.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String requireText(String label, String value, int min, int max) {
        String v = value == null ? "" : value.trim();
        if (v.length() < min) {
            throw new DomainException(label + "不能为空");
        }
        if (v.length() > max) {
            throw new DomainException(label + "最多 " + max + " 个字");
        }
        return v;
    }

    private static void checkPassword(String password) {
        String p = password == null ? "" : password;
        if (p.length() < 8) {
            throw new DomainException("密码至少 8 位");
        }
        if (p.length() > 64) {
            throw new DomainException("密码最多 64 位");
        }
    }

    private static void checkPhrase(String phrase) {
        String p = phrase == null ? "" : phrase;
        if (p.trim().length() < 6) {
            throw new DomainException("密保口令至少 6 位");
        }
        if (p.length() > 64) {
            throw new DomainException("密保口令最多 64 位");
        }
    }

    private String newSalt() {
        byte[] buf = new byte[SALT_BYTES];
        random.nextBytes(buf);
        return Base64.getEncoder().encodeToString(buf);
    }

    /** PBKDF2-HMAC-SHA256 → Base64。同样的密码每次盐不同，哈希就不同。 */
    public static String hash(String raw, String salt, int iter) {
        try {
            byte[] saltBytes = Base64.getDecoder().decode(salt);
            PBEKeySpec spec = new PBEKeySpec(raw.toCharArray(), saltBytes, iter, KEY_BITS);
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return Base64.getEncoder().encodeToString(key);
        } catch (Exception e) {
            throw new DomainException("密码计算失败: " + e.getMessage(), e);
        }
    }
}
