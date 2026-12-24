-- 014: 人员名单 + 本地账号
-- 单机台账只有一个人用，但负责人/发布人必须从一份名单里选，否则同一个名字会写出七八种写法。
-- app_user / login_log 是给后续联网多用户版留的地基：单机版就是一条本地账号。

CREATE TABLE IF NOT EXISTS person (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  name       TEXT    NOT NULL,
  phone      TEXT,
  role       TEXT,
  department TEXT    NOT NULL DEFAULT '',
  gender     TEXT    NOT NULL DEFAULT '',
  is_active  INTEGER NOT NULL DEFAULT 1,
  sort_no    INTEGER NOT NULL DEFAULT 0,
  created_at TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS app_user (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  username        TEXT    NOT NULL,
  pwd_salt        TEXT    NOT NULL,
  pwd_hash        TEXT    NOT NULL,
  pwd_iter        INTEGER NOT NULL,
  phrase_salt     TEXT    NOT NULL,
  phrase_hash     TEXT    NOT NULL,
  phrase_hint     TEXT,
  real_name       TEXT    NOT NULL DEFAULT '',
  phone           TEXT    NOT NULL DEFAULT '',
  email           TEXT    NOT NULL DEFAULT '',
  remember_login  INTEGER NOT NULL DEFAULT 0,
  pwd_verified_at TEXT,
  verify_days     INTEGER NOT NULL DEFAULT 30,
  created_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS login_log (
  id       INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT,
  ok       INTEGER NOT NULL,
  at       TEXT    NOT NULL,
  note     TEXT
);

CREATE INDEX IF NOT EXISTS ix_login_log_at ON login_log(at);

INSERT INTO person(name, sort_no)
SELECT DISTINCT trim(owner), 0 FROM task
 WHERE trim(COALESCE(owner, '')) <> ''
   AND trim(owner) NOT IN (SELECT name FROM person);

INSERT INTO person(name, sort_no)
SELECT DISTINCT trim(requester), 0 FROM task
 WHERE trim(COALESCE(requester, '')) <> ''
   AND trim(requester) NOT IN (SELECT name FROM person);

INSERT INTO person(name, sort_no)
SELECT DISTINCT trim(owner), 0 FROM project
 WHERE trim(COALESCE(owner, '')) <> ''
   AND trim(owner) NOT IN (SELECT name FROM person);
