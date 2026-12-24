-- 007：任务组加负责人
-- 任务组（project 表）原来只有发布人（谁安排的），但一个批次实际谁负责推进没有人记，
-- 任务列表页有负责人、任务组页却没有，两边对不齐。这里补一列 owner。
-- 老数据留空（表示未指定），不猜负责人。

ALTER TABLE project ADD COLUMN owner TEXT NOT NULL DEFAULT '';

