-- 任务检查清单：一条任务拆成若干可勾选的小步骤。
-- 只挂在任务上（任务是唯一会反复推进的对象），任务组不设清单。
CREATE TABLE IF NOT EXISTS task_check (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    task_id INTEGER NOT NULL,
    title TEXT NOT NULL,
    done INTEGER NOT NULL DEFAULT 0,
    sort_no INTEGER NOT NULL DEFAULT 0,
    created_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_task_check_task ON task_check(task_id);
