-- 018：撤回 017 的「待转交」，恢复成「待提交」。
-- 理由：转交容易被理解为「把事情转手给别人干」，而这一步其实是同一件事往下一个环节送，
-- 交接对象是流程不是人。017 保留在历史里（历史脚本不改），这里反向改回来。
-- 仍然只动显示名，码值 WAIT_SUBMIT 与流转结构不动；条件命中才改，用户自定义的名字不受影响。

UPDATE dict_item SET name = '待提交'
 WHERE kind = 'task_status' AND code = 'WAIT_SUBMIT' AND name = '待转交';

UPDATE status_transition SET label = '自查通过→待提交'
 WHERE action = 'SELF_PASS' AND label = '自查通过→待转交';

UPDATE status_transition SET label = '提交检查'
 WHERE action = 'SUBMIT_TEST' AND label = '转交检查';
