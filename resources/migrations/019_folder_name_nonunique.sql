-- 019：任务组名称不再作为唯一键，允许同名任务组并存。
-- 任务组复用 project 表，历史上 name 列带 UNIQUE，新建第二个同名任务组会撞唯一约束报错。
-- 这里重建表去掉名称唯一约束；主键仍是自增 id，任务、任务组之间的关联一律走 id，名称只用于显示。
-- 重建表在迁移器已关闭外键的事务里执行，老数据原样搬过来，不丢行。

CREATE TABLE project_new (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  name           TEXT    NOT NULL,
  color          TEXT    NOT NULL DEFAULT '#4E79A7',
  description    TEXT,
  archived       INTEGER NOT NULL DEFAULT 0,
  created_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  scheduled_at   TEXT,
  place          TEXT,
  requester      TEXT,
  biz_project_id INTEGER,
  stage          TEXT    NOT NULL DEFAULT 'NEW',
  owner          TEXT    NOT NULL DEFAULT ''
);

INSERT INTO project_new
  (id, name, color, description, archived, created_at, scheduled_at, place, requester,
   biz_project_id, stage, owner)
SELECT id, name, color, description, archived, created_at, scheduled_at, place, requester,
   biz_project_id, stage, owner
FROM project;

DROP TABLE project;

ALTER TABLE project_new RENAME TO project;
