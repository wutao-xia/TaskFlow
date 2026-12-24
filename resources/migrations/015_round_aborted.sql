-- 015: 提测轮次的结果多一个「未完成」（ABORTED）。
--
-- 原来 result 的 CHECK 只允许 PENDING/PASS/FAIL/PARTIAL：
-- 任务在「测试中」被终止或标成阻塞时，那一轮无处可去，只能永远挂着 PENDING，
-- 详情页就会一直显示「测试中」或者「结果未记录」，两种都是假话。
--
-- SQLite 改不了 CHECK 约束，只能重建表再搬数据。外键在 Migrator 里已经关掉了，
-- 否则 DROP 会把 issue_log / test_issue 里的关联行连带删掉。

CREATE TABLE test_round_new (
  id           INTEGER PRIMARY KEY AUTOINCREMENT,
  task_id      INTEGER NOT NULL REFERENCES task(id) ON DELETE CASCADE,
  round_no     INTEGER NOT NULL,
  submitted_at TEXT    NOT NULL,
  tester       TEXT,
  env          TEXT,
  package_ver  TEXT,
  result       TEXT    NOT NULL DEFAULT 'PENDING'
               CHECK (result IN ('PENDING','PASS','FAIL','PARTIAL','ABORTED')),
  finished_at  TEXT,
  remark       TEXT,
  UNIQUE (task_id, round_no)
);

INSERT INTO test_round_new(id, task_id, round_no, submitted_at, tester, env,
                           package_ver, result, finished_at, remark)
SELECT id, task_id, round_no, submitted_at, tester, env,
       package_ver, result, finished_at, remark
FROM test_round;

DROP TABLE test_round;

ALTER TABLE test_round_new RENAME TO test_round;

CREATE INDEX IF NOT EXISTS idx_round_task ON test_round(task_id);
