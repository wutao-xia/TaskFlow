-- 005：task.status / task.priority 去掉 CHECK 约束
-- 目的：任务的“状态”和“优先级”改由 设置 ▸ 任务状态 / 优先级 字典维护，
--       业务表只存字典的 code，显示名与颜色全部从 dict_item 读，
--       所以在设置里改名立刻生效，也能真正新增/删除码值。
-- SQLite 不支持 DROP CONSTRAINT，只能按官方建议重建表：
--   新建同结构表 → 拷数据 → 删旧表 → 改名 → 重建索引。
-- 迁移器执行脚本前会临时关闭 foreign_keys，避免 DROP TABLE 级联删掉
-- task_status_log / test_round / test_issue / task_tag 里的历史记录。
-- 列顺序必须和重建前一致（001 的 22 列 + 002 的 scheduled_at/place + 003 的 biz_project_id + 004 的 category），
-- 否则 INSERT ... SELECT 会错位。

CREATE TABLE task_new (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  project_id     INTEGER REFERENCES project(id) ON DELETE SET NULL,
  title          TEXT    NOT NULL,
  description    TEXT,
  status         TEXT    NOT NULL DEFAULT 'TODO',
  priority       TEXT    NOT NULL DEFAULT 'P2',
  source         TEXT,
  requester      TEXT,
  owner          TEXT,
  plan_start     TEXT,
  plan_end       TEXT,
  actual_start   TEXT,
  actual_done    TEXT,
  estimate_hours REAL,
  spent_hours    REAL,
  branch_name    TEXT,
  commit_ref     TEXT,
  rework_count   INTEGER NOT NULL DEFAULT 0,
  sort_no        INTEGER NOT NULL DEFAULT 0,
  is_deleted     INTEGER NOT NULL DEFAULT 0,
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  scheduled_at   TEXT,
  place          TEXT,
  biz_project_id INTEGER,
  category       TEXT
);

INSERT INTO task_new
  (id, project_id, title, description, status, priority, source, requester, owner,
   plan_start, plan_end, actual_start, actual_done, estimate_hours, spent_hours,
   branch_name, commit_ref, rework_count, sort_no, is_deleted, created_at, updated_at,
   scheduled_at, place, biz_project_id, category)
SELECT
   id, project_id, title, description, status, priority, source, requester, owner,
   plan_start, plan_end, actual_start, actual_done, estimate_hours, spent_hours,
   branch_name, commit_ref, rework_count, sort_no, is_deleted, created_at, updated_at,
   scheduled_at, place, biz_project_id, category
FROM task;

DROP TABLE task;

ALTER TABLE task_new RENAME TO task;

CREATE INDEX IF NOT EXISTS idx_task_board ON task(is_deleted, status, sort_no);
CREATE INDEX IF NOT EXISTS idx_task_folder ON task(project_id, is_deleted, status);
CREATE INDEX IF NOT EXISTS idx_task_category ON task(category);
