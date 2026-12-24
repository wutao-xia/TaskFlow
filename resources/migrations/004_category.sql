-- 004：任务类别
-- 类别是可自由维护的字典（kind='category'），task 上只是一个普通文本字段，没有 CHECK 约束，
-- 所以增删类别不受数据库限制。

ALTER TABLE task ADD COLUMN category TEXT;

CREATE INDEX IF NOT EXISTS idx_task_category ON task(category);

INSERT OR IGNORE INTO dict_item(kind, code, name, color, sort_no) VALUES
  ('category', 'FEATURE',  '功能开发', '#4b6bff', 10),
  ('category', 'BUGFIX',   '缺陷修复', '#e5484d', 20),
  ('category', 'OPTIMIZE', '性能优化', '#f59e0b', 30),
  ('category', 'REFACTOR', '代码重构', '#7c5cff', 40),
  ('category', 'TECH',     '技术攻关', '#0ea5e9', 50),
  ('category', 'SUPPORT',  '运维支持', '#14b8a6', 60),
  ('category', 'DOC',      '文档整理', '#8b95a5', 70);
