-- 016：把只适合软件研发的旧叫法换成通用说法。
-- 只动「显示名」，不动任何状态码、流转结构、历史数据。
-- 每条 UPDATE 都带上旧值做条件：用户自己改过的名字不会被冲掉。

-- 1) 字典：任务状态显示名
UPDATE dict_item SET name = '进行中' WHERE kind = 'task_status' AND code = 'DEV'         AND name = '开发中';
UPDATE dict_item SET name = '自查中' WHERE kind = 'task_status' AND code = 'SELF_TEST'   AND name = '自测中';
UPDATE dict_item SET name = '待提交' WHERE kind = 'task_status' AND code = 'WAIT_SUBMIT' AND name = '待提测';
UPDATE dict_item SET name = '检查中' WHERE kind = 'task_status' AND code = 'TESTING'     AND name = '测试中';
UPDATE dict_item SET name = '返工中' WHERE kind = 'task_status' AND code = 'FIXING'      AND name = '修复中';
UPDATE dict_item SET name = '待确认' WHERE kind = 'task_status' AND code = 'WAIT_ACCEPT' AND name = '待验收';

-- 2) 字典：任务组阶段的同名项
UPDATE dict_item SET name = '检查中' WHERE kind = 'stage' AND code = 'TESTING' AND name = '测试中';

-- 3) 流转动作名（流转面板上的按钮文字）
UPDATE status_transition SET label = '开始处理'         WHERE action = 'START'       AND label = '开始开发';
UPDATE status_transition SET label = '完成→自查'        WHERE action = 'DEV_DONE'    AND label = '开发完成→自测';
UPDATE status_transition SET label = '自查通过→待提交'  WHERE action = 'SELF_PASS'   AND label = '自测通过→待提测';
UPDATE status_transition SET label = '自查没通过→返回'  WHERE action = 'SELF_FAIL'   AND label = '自测不通过→回开发';
UPDATE status_transition SET label = '提交检查'         WHERE action = 'SUBMIT_TEST' AND label = '提交测试';
UPDATE status_transition SET label = '撤回→进行中'      WHERE action = 'BACK_DEV'    AND label = '撤回→开发中';
UPDATE status_transition SET label = '检查通过'         WHERE action = 'TEST_PASS'   AND label = '测试通过';
UPDATE status_transition SET label = '检查没通过→返工'  WHERE action = 'TEST_FAIL'   AND label = '测试不通过→修复';
UPDATE status_transition SET label = '处理完成→再次提交' WHERE action = 'FIXED'      AND label = '修复完成→再次提测';
UPDATE status_transition SET label = '确认通过→完成'    WHERE action = 'ACCEPT'      AND label = '验收通过→完成';
UPDATE status_transition SET label = '确认没通过→返工'  WHERE action = 'ACCEPT_FAIL' AND label = '验收不通过→修复';
