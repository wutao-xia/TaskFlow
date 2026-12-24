-- 单条任务的自定义提醒：整体“提前 N 天”不够用，
-- 重要任务需要能单独定到“明天 09:00 提醒我”。
-- 一条任务最多一个提醒，重复设置直接覆盖。
CREATE TABLE IF NOT EXISTS task_remind (
    task_id INTEGER PRIMARY KEY,
    remind_at TEXT NOT NULL,
    note TEXT,
    fired_at TEXT,
    created_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_task_remind_at ON task_remind(remind_at);
