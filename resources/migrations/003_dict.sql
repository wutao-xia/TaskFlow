-- 003：可维护的字典（项目 / 文件状态 / 任务状态 / 优先级 / 标签）
-- 用一张字典表统一存，kind 区分用途，避免五张小表重复代码。
-- 注意：task.status 与 task.priority 上有 CHECK 约束，所以这两类字典只能改名字/颜色/排序/显示与否，
-- 不能真正新增码值；项目、文件状态、标签是完全自由的列表。

CREATE TABLE IF NOT EXISTS dict_item (
  id       INTEGER PRIMARY KEY AUTOINCREMENT,
  kind     TEXT    NOT NULL,           -- project / stage / task_status / priority / branch
  code     TEXT    NOT NULL,           -- 稳定标识，程序里引用它
  name     TEXT    NOT NULL,           -- 显示名，可随意改
  color    TEXT    NOT NULL DEFAULT '',
  sort_no  INTEGER NOT NULL DEFAULT 0,
  archived INTEGER NOT NULL DEFAULT 0,
  UNIQUE (kind, code)
);

CREATE INDEX IF NOT EXISTS idx_dict_kind ON dict_item(kind, archived, sort_no);

-- 文件夹（界面上叫"文件"）：加所属项目 + 手工状态
-- 注意：project 表里原有的 project_id 在 task 上表示"属于哪个文件夹"，所以项目统一叫 biz_project_id 免混淆
ALTER TABLE project ADD COLUMN biz_project_id INTEGER;
ALTER TABLE project ADD COLUMN stage TEXT NOT NULL DEFAULT 'NEW';

-- 任务：加所属项目（没填就继承文件夹的项目）
ALTER TABLE task ADD COLUMN biz_project_id INTEGER;

-- 已有文件夹的状态按下面任务一次性推算出来，之后完全由用户手工改
UPDATE project SET stage = (
  SELECT CASE
    WHEN COUNT(*) = 0 THEN 'NEW'
    WHEN SUM(CASE WHEN status = 'DONE' THEN 1 ELSE 0 END) = COUNT(*) THEN 'DONE'
    WHEN SUM(CASE WHEN status = 'TODO' THEN 1 ELSE 0 END) = COUNT(*) THEN 'NEW'
    WHEN SUM(CASE WHEN status IN ('TESTING','FIXING','WAIT_ACCEPT') THEN 1 ELSE 0 END) = COUNT(*) THEN 'TESTING'
    ELSE 'DOING'
  END
  FROM task WHERE task.project_id = project.id AND task.is_deleted = 0
);

INSERT OR IGNORE INTO dict_item(kind, code, name, color, sort_no) VALUES
  ('project', '客户项目', '客户项目', '#4b6bff', 10),
  ('project', '市场活动', '市场活动', '#0ea5e9', 20),
  ('project', '行政事务', '行政事务', '#f59e0b', 30),
  ('project', '内部改进', '内部改进', '#14b8a6', 40),

  ('stage', 'NEW',     '未开始', '#8b95a5', 10),
  ('stage', 'DOING',   '进行中', '#2f6fed', 20),
  ('stage', 'TESTING', '检查中', '#d97706', 30),
  ('stage', 'DONE',    '已完成', '#16a34a', 40),
  ('stage', 'PAUSED',  '已暂停', '#9ca3af', 50),

  ('task_status', 'TODO',        '待开始', '#9aa3af', 10),
  ('task_status', 'DEV',         '进行中', '#4b6bff', 20),
  ('task_status', 'SELF_TEST',   '自查中', '#7c5cff', 30),
  ('task_status', 'WAIT_SUBMIT', '待提交', '#f59e0b', 40),
  ('task_status', 'TESTING',     '检查中', '#0ea5e9', 50),
  ('task_status', 'FIXING',      '返工中', '#e5484d', 60),
  ('task_status', 'WAIT_ACCEPT', '待确认', '#14b8a6', 70),
  ('task_status', 'DONE',        '已完成', '#22a06b', 80),
  ('task_status', 'BLOCKED',     '阻塞',   '#6b7280', 90),
  ('task_status', 'CANCELED',    '已取消', '#c0c4cc', 100),

  ('priority', 'P0', 'P0', '#e5484d', 10),
  ('priority', 'P1', 'P1', '#f59e0b', 20),
  ('priority', 'P2', 'P2', '#4b6bff', 30),
  ('priority', 'P3', 'P3', '#8b95a5', 40),

  ('branch', '重点', '重点', '', 10),
  ('branch', '常规', '常规', '', 20),
  ('branch', '加急', '加急', '', 30),
  ('branch', '暂缓', '暂缓', '', 40);
