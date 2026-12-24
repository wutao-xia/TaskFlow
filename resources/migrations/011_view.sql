-- 保存的筛选视图：「我的 + 逾期 + 回归组」这种组合不该每次手点三下。
-- spec 存 key=value&key=value（值里的 & = \ 用反斜杠转义），
-- 字段随筛选条件增加而扩展，不需要改表结构。
CREATE TABLE IF NOT EXISTS filter_view (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    spec TEXT NOT NULL DEFAULT '',
    sort_no INTEGER NOT NULL DEFAULT 0,
    created_at TEXT
);
