-- 循环任务：周例会、月报、季度复盘这类固定重复的事，完成后自动生成下一次。
-- recur_rule: NONE / DAILY / WEEKLY / MONTHLY / QUARTERLY / YEARLY
-- recur_done_at: 最近一次生成下一条的时间，用来防同一天重复生成
ALTER TABLE task ADD COLUMN recur_rule TEXT DEFAULT '';
ALTER TABLE task ADD COLUMN recur_done_at TEXT DEFAULT '';
