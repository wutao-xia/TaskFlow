CREATE TABLE IF NOT EXISTS project (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  name        TEXT    NOT NULL UNIQUE,
  color       TEXT    NOT NULL DEFAULT '#4E79A7',
  description TEXT,
  archived    INTEGER NOT NULL DEFAULT 0,
  created_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS task (
  id             INTEGER PRIMARY KEY AUTOINCREMENT,
  project_id     INTEGER REFERENCES project(id) ON DELETE SET NULL,
  title          TEXT    NOT NULL,
  description    TEXT,
  status         TEXT    NOT NULL DEFAULT 'TODO'
                 CHECK (status IN ('TODO','DEV','SELF_TEST','WAIT_SUBMIT',
                                   'TESTING','FIXING','WAIT_ACCEPT','DONE',
                                   'BLOCKED','CANCELED')),
  priority       TEXT    NOT NULL DEFAULT 'P2'
                 CHECK (priority IN ('P0','P1','P2','P3')),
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
  updated_at     TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_task_board ON task(is_deleted, status, sort_no);

CREATE TABLE IF NOT EXISTS status_transition (
  from_status TEXT    NOT NULL,
  action      TEXT    NOT NULL,
  to_status   TEXT    NOT NULL,
  label       TEXT    NOT NULL,
  need_remark INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (from_status, action)
);

CREATE TABLE IF NOT EXISTS task_status_log (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  task_id     INTEGER NOT NULL REFERENCES task(id) ON DELETE CASCADE,
  from_status TEXT,
  to_status   TEXT    NOT NULL,
  action      TEXT    NOT NULL,
  operator    TEXT,
  remark      TEXT,
  occurred_at TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_tlog_task ON task_status_log(task_id, occurred_at);

CREATE TABLE IF NOT EXISTS test_round (
  id           INTEGER PRIMARY KEY AUTOINCREMENT,
  task_id      INTEGER NOT NULL REFERENCES task(id) ON DELETE CASCADE,
  round_no     INTEGER NOT NULL,
  submitted_at TEXT    NOT NULL,
  tester       TEXT,
  env          TEXT,
  package_ver  TEXT,
  result       TEXT    NOT NULL DEFAULT 'PENDING'
               CHECK (result IN ('PENDING','PASS','FAIL','PARTIAL')),
  finished_at  TEXT,
  remark       TEXT,
  UNIQUE (task_id, round_no)
);

CREATE TABLE IF NOT EXISTS test_issue (
  id           INTEGER PRIMARY KEY AUTOINCREMENT,
  task_id      INTEGER NOT NULL REFERENCES task(id) ON DELETE CASCADE,
  round_id     INTEGER REFERENCES test_round(id) ON DELETE SET NULL,
  seq_no       INTEGER,
  title        TEXT    NOT NULL,
  detail       TEXT,
  severity     TEXT    NOT NULL DEFAULT 'MAJOR'
               CHECK (severity IN ('BLOCKER','CRITICAL','MAJOR','MINOR','SUGGEST')),
  status       TEXT    NOT NULL DEFAULT 'OPEN'
               CHECK (status IN ('OPEN','FIXING','FIXED','WAIT_RETEST',
                                 'CLOSED','REOPENED','WONTFIX')),
  reporter     TEXT,
  found_at     TEXT,
  fixed_at     TEXT,
  closed_at    TEXT,
  reopen_count INTEGER NOT NULL DEFAULT 0,
  is_deleted   INTEGER NOT NULL DEFAULT 0,
  created_at   TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_issue_task ON test_issue(task_id, status);

CREATE TABLE IF NOT EXISTS issue_log (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  issue_id    INTEGER NOT NULL REFERENCES test_issue(id) ON DELETE CASCADE,
  from_status TEXT,
  to_status   TEXT    NOT NULL,
  remark      TEXT,
  operator    TEXT,
  occurred_at TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_ilog_issue ON issue_log(issue_id, occurred_at);

CREATE TABLE IF NOT EXISTS tech_note (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  task_id       INTEGER REFERENCES task(id)    ON DELETE SET NULL,
  project_id    INTEGER REFERENCES project(id) ON DELETE SET NULL,
  title         TEXT    NOT NULL,
  category      TEXT,
  symptom       TEXT,
  root_cause    TEXT,
  solution      TEXT,
  code_snippet  TEXT,
  time_cost_min INTEGER,
  is_deleted    INTEGER NOT NULL DEFAULT 0,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_note_task ON tech_note(task_id);

CREATE TABLE IF NOT EXISTS attachment (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_type TEXT    NOT NULL,
  owner_id   INTEGER NOT NULL,
  file_name  TEXT    NOT NULL,
  rel_path   TEXT    NOT NULL,
  size_bytes INTEGER,
  mime       TEXT,
  created_at TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_att_owner ON attachment(owner_type, owner_id);

CREATE TABLE IF NOT EXISTS tag (
  id    INTEGER PRIMARY KEY AUTOINCREMENT,
  name  TEXT NOT NULL UNIQUE,
  color TEXT NOT NULL DEFAULT '#909399'
);

CREATE TABLE IF NOT EXISTS task_tag (
  task_id INTEGER NOT NULL REFERENCES task(id) ON DELETE CASCADE,
  tag_id  INTEGER NOT NULL REFERENCES tag(id)  ON DELETE CASCADE,
  PRIMARY KEY (task_id, tag_id)
);

INSERT OR REPLACE INTO status_transition VALUES
 ('TODO','START','DEV','开始处理',0),
 ('DEV','DEV_DONE','SELF_TEST','完成→自查',0),
 ('SELF_TEST','SELF_PASS','WAIT_SUBMIT','自查通过→待提交',0),
 ('SELF_TEST','SELF_FAIL','DEV','自查没通过→返回',1),
 ('WAIT_SUBMIT','SUBMIT_TEST','TESTING','提交检查',0),
 ('WAIT_SUBMIT','BACK_DEV','DEV','撤回→进行中',1),
 ('TESTING','TEST_PASS','WAIT_ACCEPT','检查通过',0),
 ('TESTING','TEST_FAIL','FIXING','检查没通过→返工',1),
 ('FIXING','FIXED','TESTING','处理完成→再次提交',0),
 ('WAIT_ACCEPT','ACCEPT','DONE','确认通过→完成',0),
 ('WAIT_ACCEPT','ACCEPT_FAIL','FIXING','确认没通过→返工',1),
 ('DONE','REOPEN','FIXING','完成后再出问题→返工',1);
