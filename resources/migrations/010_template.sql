-- 任务模板：同一套活反复建（提测清单、上线检查、周报汇总），
-- 用模板一次带出字段 + 预置清单。
-- checks 用换行分隔的多行文本，避免再开一张子表。
CREATE TABLE IF NOT EXISTS task_template (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    description TEXT NOT NULL DEFAULT '',
    priority TEXT NOT NULL DEFAULT '',
    category TEXT NOT NULL DEFAULT '',
    owner TEXT NOT NULL DEFAULT '',
    requester TEXT NOT NULL DEFAULT '',
    offset_days INTEGER NOT NULL DEFAULT 0,
    checks TEXT NOT NULL DEFAULT '',
    sort_no INTEGER NOT NULL DEFAULT 0,
    created_at TEXT
);
