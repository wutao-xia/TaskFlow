-- 017：把「待提交」改成「待转交」，动作名跟着从「提交检查」改成「转交检查」。
-- 起因：「待提交」和「待确认」两列并排都在等，字面上分不出「该我交出去」还是「等对方拍板」。
-- 同样只动显示名，不动码值、不动流转；每条都带旧值做条件，用户自己改过的名字不覆盖。

UPDATE dict_item SET name = '待转交'
 WHERE kind = 'task_status' AND code = 'WAIT_SUBMIT' AND name = '待提交';

UPDATE status_transition SET label = '自查通过→待转交'
 WHERE action = 'SELF_PASS' AND label = '自查通过→待提交';

UPDATE status_transition SET label = '转交检查'
 WHERE action = 'SUBMIT_TEST' AND label = '提交检查';
