-- 通知历史：弹过的提醒都留一条，错过的能回看。
CREATE TABLE IF NOT EXISTS notify_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    task_id INTEGER NOT NULL DEFAULT 0,
    kind TEXT DEFAULT '',
    message TEXT DEFAULT '',
    fired_at TEXT DEFAULT ''
);
CREATE INDEX IF NOT EXISTS idx_notify_time ON notify_log(fired_at);
