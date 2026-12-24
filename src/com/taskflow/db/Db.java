package com.taskflow.db;

import com.taskflow.core.DomainException;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * SQLite 连接与事务入口。
 * 每个连接都必须打开 foreign_keys（SQLite 默认关闭，不开则级联删除全部失效）。
 */
public final class Db {

    private final String url;
    private final Path file;

    public Db(Path dbFile) {
        this.file = dbFile.toAbsolutePath();
        this.url = "jdbc:sqlite:" + this.file;
    }

    /** 数据库文件位置（附件目录等按它推算）。 */
    public Path file() {
        return file;
    }

    public Connection open() {
        try {
            Connection c = DriverManager.getConnection(url);
            try (Statement st = c.createStatement()) {
                st.execute("PRAGMA foreign_keys=ON");
                st.execute("PRAGMA busy_timeout=5000");
                st.execute("PRAGMA synchronous=NORMAL");
            }
            return c;
        } catch (SQLException e) {
            throw new DomainException("打开数据库失败: " + e.getMessage(), e);
        }
    }

    /** 启动时调用一次：开启 WAL（持久化设置，写入库头），然后执行版本迁移。 */
    public void init() {
        try (Connection c = open(); Statement st = c.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
        } catch (SQLException e) {
            throw new DomainException("初始化数据库失败: " + e.getMessage(), e);
        }
        new Migrator(this).migrate();
    }

    /** 写操作统一走这里：多表写入必须原子，失败整体回滚。 */
    public <T> T tx(Fn<T> work) {
        try (Connection c = open()) {
            boolean old = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                T result = work.apply(c);
                c.commit();
                return result;
            } catch (RuntimeException e) {
                safeRollback(c);
                throw e;
            } catch (Exception e) {
                safeRollback(c);
                throw new DomainException("事务执行失败: " + e.getMessage(), e);
            } finally {
                c.setAutoCommit(old);
            }
        } catch (SQLException e) {
            throw new DomainException("连接失败: " + e.getMessage(), e);
        }
    }

    public void txVoid(VoidFn work) {
        tx(c -> {
            work.apply(c);
            return null;
        });
    }

    /** 只读查询。 */
    public <T> T read(Fn<T> work) {
        try (Connection c = open()) {
            return work.apply(c);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new DomainException("查询失败: " + e.getMessage(), e);
        }
    }

    /**
     * 把 WAL 里的内容写回主库文件。恢复备份前必须调一次，
     * 否则覆盖 .db 之后残留的 -wal 会把旧日志重放进新库。
     */
    public void close() {
        try (Connection c = open(); Statement st = c.createStatement()) {
            st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
        } catch (SQLException ignored) {
            // 关闭阶段尽力而为
        }
    }

    private static void safeRollback(Connection c) {
        try {
            c.rollback();
        } catch (SQLException ignored) {
            // 回滚失败时保留原始异常
        }
    }

    @FunctionalInterface
    public interface Fn<T> {
        T apply(Connection c) throws Exception;
    }

    @FunctionalInterface
    public interface VoidFn {
        void apply(Connection c) throws Exception;
    }
}
