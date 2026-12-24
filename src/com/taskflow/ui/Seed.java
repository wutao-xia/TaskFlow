package com.taskflow.ui;

import com.taskflow.core.Model;
import com.taskflow.db.TaskDao;
import com.taskflow.service.TaskService;

import java.util.List;

/**
 * 演示数据：按「一个任务组 = 一次安排下来的一组任务」造数据，方便看清楚任务组与任务的继承关系。
 *
 * <p>内容刻意选了跨行业的场景（门店改造、月度盘点），不要写成某个具体行业的样子 ——
 * 空库第一眼看到的东西，就是用户对这个软件适用范围的第一印象。
 */
public final class Seed {

    private Seed() {
    }

    public static void run(TaskService svc) {
        List<Model.Folder> folders = svc.folders();
        if (!folders.isEmpty()) {
            return;
        }

        // 任务组 1：现场会议布置下来的一批活
        long f1 = svc.createFolder("一楼门店改造收尾 · 12月批次", "2026-12-15", "三楼会议室", "张总",
                svc.dictIdByName(TaskService.DICT_PROJECT, "客户项目"), "DOING");
        // 任务组 2：日常事务，电话/远程安排
        long f2 = svc.createFolder("年度盘点准备 · 12月", "2026-11-20", "线上 / 远程", "王经理",
                svc.dictIdByName(TaskService.DICT_PROJECT, "行政事务"), "DOING");

        long t1 = svc.createTask(new TaskDao.NewTask(f1, null,
                "货架价签批量更换",
                "共 1200 个价签，先换生鲜区再换日杂区，闭店后施工。",
                "P1", "张总", "我", "2026-12-15", "三楼会议室", "2026-12-20", "重点"));
        svc.changeStatus(t1, "START", null);
        svc.changeStatus(t1, "DEV_DONE", null);
        svc.changeStatus(t1, "SELF_PASS", null);
        svc.changeStatus(t1, "SUBMIT_TEST", null);
        long round1 = svc.rounds(t1).get(0).id();
        svc.addIssue(t1, round1, "部分价签字迹发虚", "热敏打印机浓度不够，需调浓度并换新纸", "MAJOR", "老周");
        svc.addIssue(t1, round1, "闭店后无法施工", "物业只允许 22:00 后进场，需提前报备", "CRITICAL", "老周");
        svc.changeStatus(t1, "TEST_FAIL", "2 个问题需要处理");

        long t2 = svc.createTask(new TaskDao.NewTask(f2, null, "供应商对账差异逐笔核对",
                "上月 3 家供应商金额对不上，需逐笔核到单据。",
                "P0", "王经理", "我", "2026-11-20", "线上 / 远程", "2026-12-19", "加急"));
        svc.changeStatus(t2, "START", null);

        svc.createTask(new TaskDao.NewTask(f2, null, "盘点表增加库位列", "", "P3", "张总", "我", "2026-12-15", "三楼会议室", "2026-12-28", ""));

        long t4 = svc.createTask(new TaskDao.NewTask(f1, null, "退换货单据补签归档",
                "6 月退单缺店长签字，需补齐后归档。",
                "P0", "王经理", "我", "2026-11-20", "线上 / 远程", "2026-12-16", "常规"));
        svc.changeStatus(t4, "START", null);
        svc.changeStatus(t4, "DEV_DONE", null);
        svc.changeStatus(t4, "SELF_PASS", null);
        svc.changeStatus(t4, "SUBMIT_TEST", null);
        svc.changeStatus(t4, "TEST_PASS", null);
        svc.changeStatus(t4, "ACCEPT", "复核通过");

        svc.addNote(null, "价签打印机走纸偏移怎么调", "设备",
                "打出来整体偏左 3mm，条码扫不出来",
                "纸仓挡板没卡到位，走纸基准跑偏了",
                "把挡板推到与纸宽对齐的刻度，再长按走纸键做一次定位校准", 15);

        svc.addNote(t1, "热敏纸放久了字会发灰", "物料",
                "库存半年的纸打出来明显发浅",
                "热敏涂层受潮失效，不是打印机的问题",
                "避光干燥存放，先进先出，超过一年不再上机", 10);
    }
}
