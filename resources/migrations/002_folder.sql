-- 002：外层"文件夹"（一次安排多个任务的分组）与任务继承字段
-- 复用 project 表作为文件夹，补 安排时间 / 地点 / 发布人 三个属性；
-- 任务表同样加 安排时间 / 地点，新建时从文件夹带入，之后可单独修改。

ALTER TABLE project ADD COLUMN scheduled_at TEXT;

ALTER TABLE project ADD COLUMN place TEXT;

ALTER TABLE project ADD COLUMN requester TEXT;

ALTER TABLE task ADD COLUMN scheduled_at TEXT;

ALTER TABLE task ADD COLUMN place TEXT;

CREATE INDEX IF NOT EXISTS idx_task_folder ON task(project_id, is_deleted, status);
