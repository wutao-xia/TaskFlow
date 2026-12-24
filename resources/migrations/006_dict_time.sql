-- 006：字典项加创建时间
-- 设置里的列表要能按时间查询、能显示时间，所以给 dict_item 补一列。
-- 老数据没有真实创建时间，统一刷成迁移执行的时刻（后续新增的按真实时间写）。

ALTER TABLE dict_item ADD COLUMN created_at TEXT NOT NULL DEFAULT '';

UPDATE dict_item
   SET created_at = strftime('%Y-%m-%dT%H:%M:%S', 'now', 'localtime')
 WHERE created_at = '';
