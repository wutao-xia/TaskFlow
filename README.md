# TaskFlow · 任务管理系统

单人用的开发任务管理系统。记录任务从「领导安排」到「测试反馈 → 修复 → 返工 → 验收」的完整过程，
以及过程中踩过的技术难点。数据存在单个 SQLite 文件里，换电脑整个目录拷走即可。

技术栈：**JavaFX 21 + SQLite（sqlite-jdbc）+ jpackage 自带裁剪版运行时**，产物不依赖目标机器安装 JDK。

---

## 界面预览

### 核心操作

**任务列表**：左侧状态导航带实时数量，顶部筛选栏（名称／发布人／计划完成区间／含已完成／排序），逾期未完成整行标红

![任务列表](resources/about/01-tasks.png)

**任务组**：一个任务组汇总下属任务，组属性可被下属任务继承，也可单独覆盖

![任务组](resources/about/02-folders.png)

**任务详情**：完整字段 + 可执行的状态流转按钮 + 每一轮提测与对应的测试问题 + 状态历史 + 技术笔记

![任务详情](resources/about/03-detail.png)

**新建任务**：项目／类别／任务组下拉后都能直接「+」新增，不用先跳去设置页

![新建任务](resources/about/04-newtask.png)

### 四种视图

**日历**：按计划完成日期铺开，逾期一眼看到

![日历](resources/about/05-calendar.png)

**时间线**：任务从安排到验收的全过程按时间轴回溯

![时间线](resources/about/06-timeline.png)

**看板**：按状态分列，列头带数量

![看板](resources/about/07-board.png)

**今日**：当天要推的事，以及快到期/已逾期任务

![今日](resources/about/08-today.png)

### 报表与统计

**报表**：日报／周报／月报／年报，可直接拿来汇报

![报表](resources/about/09-report.png)

**统计趋势**：任务量、返工、问题密度的趋势曲线

![统计趋势](resources/about/10-stats.png)

### 设置与账号

**设置**：项目、任务组状态、任务状态、优先级、代码分支、类别等字典，流程规则、备份路径与定时备份都在这里维护

![设置](resources/about/11-settings.png)

**人员名单**：支持 Excel 导入导出

![人员名单](resources/about/12-people.png)

**个人中心**：改密码、设密保、免密登录开关

![个人中心](resources/about/13-profile.png)

**登录页**：本机单人使用，不联网

![登录页](resources/about/14-login.png)

### 检索与维护

**全局搜索**：标题／描述／分支／技术笔记一把搜

![全局搜索](resources/about/15-search.png)

**回收站**：删除的任务进回收站，可还原或彻底删除

![回收站](resources/about/16-recycle.png)

**帮助菜单**：功能介绍图文版，就是上面这些截图

![帮助菜单](resources/about/17-help-menu.png)

---

## 一、怎么用

### 直接运行

```
E:\TaskFlow\dist\TaskFlow\TaskFlow.exe
```

双击即可，无需安装任何 Java 环境（运行时已打包在 `dist\TaskFlow\runtime` 内，44.9 MB）。

整个 `dist\TaskFlow` 目录是绿色版：拷贝到任意 Windows 电脑，双击 `TaskFlow.exe` 就能跑。
避免放在含中文或空格的路径下（未做完整兼容测试）。

### 界面怎么用

界面是 Web 后台那种样子，不是看板：

- **左侧**：状态导航，每个状态后面跟着当前数量（数量会跟着筛选条件联动）。默认停在「全部」。
- **顶部**：筛选栏。
  - 任务名称：同时匹配标题、描述、分支
  - 发布人：模糊匹配（谁给你安排的这个活）
  - 计划完成：日期区间，格式必须是 `2026-12-20`，格式填错输入框会变红且该条件不生效
  - 「含已完成」：勾上才把已完成的任务算进列表；不勾就只看没做完的
  - 排序：创建时间升降序、计划完成升降序
  - 「清除筛选」一键复位
- **中间**：任务列表。逾期未完成的行整行标红，未关闭问题数标红显示。
- **双击某一行**：弹出详情，能看到完整字段、可执行的状态流转按钮、每一轮提测和对应的问题、状态流转历史、技术笔记。

### 窗口

- 打开时固定 **800×600**，屏幕居中，不会全屏。
- 标题栏是标准的 Windows 标题栏，右上角有最小化 / 最大化 / 关闭三个按钮；边框可拖动改变大小（也能直接最大化铺满全屏）。
- 800 宽下表格 7 列会自动等比压缩，不会出现横向滚动条；窗口拉大后列宽自动铺满。表格行高 34，一屏能看到 12 行左右。

### 数据在哪

```
C:\Users\<你的用户名>\Documents\TaskFlow\
├── taskflow.db          主数据库（单文件）
├── taskflow.db-wal      WAL 日志
├── taskflow.db-shm
├── attachments\         预留：附件
└── backup\              预留：备份
```

### 换电脑怎么迁移

**正确做法**：先关闭程序，再拷贝整个 `Documents\TaskFlow` 目录到新机器同位置。
如果只拷 `taskflow.db`，可能丢掉还在 `-wal` 文件里的最新写入。

**不要**把数据目录放在 OneDrive / 坚果云 / 百度网盘同步目录里 —— 同步工具并发写 WAL 文件会损坏数据库。

---

## 二、当前实现范围

### 已实现并测试通过

| 功能 | 说明 |
|---|---|
| 任务管理 | 新建、查看、软删除；标题/描述/优先级/发布人/负责人/计划完成/分支 |
| 状态导航 | 左侧按状态切换（待开始 → 开发中 → 自测中 → 待提测 → 测试中 → 修复中 → 待验收 → 已完成），每项带实时数量，不再一次性平铺所有列 |
| 状态机 | 规则来自数据库表 `status_transition`，代码零硬编码，非法流转直接拒绝 |
| 状态历史 | 每次流转记录 从/到/动作/原因/时间，右侧时间线可回溯 |
| 提测轮次 | 进入「测试中」自动生成第 N 轮，修复后再次提测自动生成第 N+1 轮 |
| 测试问题 | 记录问题、严重级别、提出人；可在 修复中/已修复/待复测/关闭/重开/不修复 之间流转 |
| 返工统计 | 任务被打回次数累计到 `rework_count`；单个问题重开次数累计到 `reopen_count` |
| 完成守卫 | 有未关闭问题时不允许直接完成，必须填写理由 |
| 技术笔记 | 现象 / 根因 / 解决 / 耗时，可挂到任务或独立记录 |
| 列表筛选 | 名称（标题/描述/分支）、发布人、计划完成日期区间、是否含已完成；默认不显示已完成 |
| 排序 | 创建时间升降序、计划完成升降序（SQL 侧排序，空日期始终排最后） |
| 详情弹窗 | 双击列表行打开，含字段、流转按钮、提测轮次与问题、状态历史、技术笔记 |

### 后来加上的（见上方截图）

看板、日历、时间线、今日、报表、统计趋势、全局搜索、回收站、人员名单（Excel 导入导出）、
个人中心（改密码／密保／免密）、设置页字典维护、流程规则可视化、备份与定时备份、托盘常驻、桌面小组件、
帮助菜单（图文版功能介绍）。

### 尚未实现（设计里有，代码还没做）

- 拖拽改状态（当前用详情里的按钮流转）
- FTS5 全文检索（当前用 `LIKE`，几千条数据毫秒级，够用）
- 标签

---

## 三、目录结构

```
E:\TaskFlow\
├── src\com\taskflow\
│   ├── Main.java              JavaFX 入口
│   ├── Launcher.java          普通入口（打包用，绕开 JDK 的 JavaFX 模块检查）
│   ├── SelfTest.java          无界面自测，21 项断言（状态机/事务/轮次）
│   ├── core\                  领域层：Model / Statuses / StateMachine / Times
│   ├── db\                    Db / Migrator / TaskDao / AppPaths
│   ├── service\               TaskService（状态变更唯一入口，全部走事务）
│   └── ui\                    MainWindow（列表页）/ TaskDetailDialog / DetailPane / Dialogs / Seed / Screenshot
├── resources\
│   ├── migrations\001_init.sql   建表 + 状态规则初始化
│   └── app.css                   界面样式
├── lib\                       依赖 jar（JavaFX 21.0.13 + sqlite-jdbc 3.46.1.3）
├── build\                     编译中间产物（可删）
├── dist\TaskFlow\
│   ├── TaskFlow.exe           双击运行
│   ├── app\                   taskflow.jar + 依赖 jar
│   └── runtime\               裁剪后的 JRE 44.9 MB
└── build.ps1                  一键重新构建
```

---

## 四、怎么改

### 改状态流转规则（不改代码）

直接改数据库里的 `status_transition` 表，例如允许「已完成」直接回到「测试中」：

```sql
INSERT INTO status_transition VALUES ('DONE','REOPEN_TEST','TESTING','完成后再测',1);
```

重启程序生效。所有按钮、校验、历史记录会自动跟随。

### 新增字段

1. 在 `resources\migrations\` 下新增 `002_xxx.sql`（**不要改 001**）
2. 在 `Migrator.SCRIPTS` 数组里加一项
3. 改 `TaskDao` 的 SQL 与 `Model` 的 record

`PRAGMA user_version` 会记录版本，老库自动升级。

### 重新构建

```powershell
cd E:\TaskFlow
.\build.ps1
```

会依次执行 编译 → 打 jar → jlink 裁剪运行时 → jpackage 生成 `dist\TaskFlow`。

要求 `D:\Program Files\Java\jdk-21` 存在（脚本第一行可改路径）。

### 运行自测

```powershell
& 'D:\Program Files\Java\jdk-21\bin\java.exe' -Dfile.encoding=UTF-8 `
  -cp "E:\TaskFlow\build\classes;E:\TaskFlow\lib\*" com.taskflow.SelfTest
```

---

## 五、已验证结论

| 项目 | 结果 |
|---|---|
| 编译 | 通过，零警告阻断 |
| 业务自测 21 项断言 | 全部 PASS（状态机、返工计数、提测轮次、完成守卫、非法流转拦截、软删除） |
| 筛选排序校验 17 项 | 全部 PASS（默认不含已完成、状态筛选、发布人/名称/日期区间、升降序、计数联动、非法日期容错） |
| 界面渲染 | 8 列看板 + 右侧详情 + 提测问题 + 状态历史，截图验证通过 |
| 窗口形态 | `GetWindowRect` 实测 800×600 且在可视区内居中；窗口样式位实测含 `WS_CAPTION/WS_MINIMIZEBOX/WS_MAXIMIZEBOX/WS_SYSMENU/WS_THICKFRAME`；最大化后 1550×830、还原回 800×600 |
| 打包体积 | 67.6 MB（其中 runtime 44.9 MB） |
| **脱离 JDK 运行** | 清空 `PATH`、删除 `JAVA_HOME` 后 `TaskFlow.exe` 正常启动，证明自带运行时生效 |
| 裁剪运行时完整性 | 用 `dist\TaskFlow\runtime\bin\java.exe` 直接跑应用，模块无缺失 |

---

## 六、几个设计上的取舍（踩过的坑）

1. **不能用 `Main` 直接当主类启动** —— JDK 启动器会检查 `javafx.graphics` 模块，classpath 模式下直接报"缺少 JavaFX 运行时组件"。必须经由不继承 `Application` 的 `Launcher` 间接启动；`jpackage` 的 `--main-class` 也要指向它。

2. **SQLite 的 `DEFAULT` 不支持函数** —— 想写 `DEFAULT (strftime(...))` 会报 "default value is not constant"。改用 `DEFAULT CURRENT_TIMESTAMP`，业务时间由应用层显式写入。

3. **外键默认关闭** —— SQLite 每个连接默认 `foreign_keys=OFF`，且不是持久化设置。漏开就会级联删除失效、脏数据堆积。`Db.open()` 里每条连接都执行。

4. **状态变更必须在一个事务里** —— 改主表 + 写历史 + 开提测轮，三件事任何一件失败都要整体回滚，否则历史断链。所有写操作收口在 `TaskService.changeStatus`。

5. **JavaFX 21 的 jar 在 Maven Central 上必须带 `-win` classifier** —— 不带 classifier 的 jar 不含 native 库，运行时报 `UnsatisfiedLinkError`。

6. **`javafx-jmods` 在 Maven Central 上不存在** —— 所以没有走"JavaFX 参与 jlink"的路线，而是 JavaFX 作为普通 jar 走 classpath，jlink 只裁剪 JDK 模块。效果一样，产物 44.9 MB。

7. **单文件发布时不能按程序所在目录找数据** —— 任何"程序目录"都可能是临时解压路径。数据目录固定用 `Documents\TaskFlow`，可用 `-Dtaskflow.data.dir` 覆盖。

8. **`-fx-background: transparent` 会让文字变白** —— ScrollPane 上用 `-fx-background` 改透明后，JavaFX 会按背景亮度重算 `-fx-text-background-color`，把整块导航文字判成白色，看上去像"没渲染"。只改 `-fx-background-color` 即可。

9. **状态计数 SQL 忘了 WHERE** —— `statusCounts` 直接拼 `AND ...` 却用了 `FROM task t` 结尾，一旦带筛选条件就报 `near "AND": syntax error`，空条件时却正常。这类"只有特定输入才炸"的 bug 靠手点是抓不到的，写断言批量跑才暴露。

10. **Dialog 里放自定义面板必须显式加载数据** —— 面板构造时是空状态，忘了调 `show(id)` 就会弹出一个空白窗口。

11. **窗口尺寸必须小于屏幕工作区** —— 最初写死 `new Scene(root, 1560, 900)`，而屏幕可用区只有 1536×816，标题栏被顶到屏幕外，表现为"没有最小化/还原/关闭按钮、也拖不动"。任何写死尺寸都要和 `Screen.getVisualBounds()` 取小。

## 七、许可与联网说明

**许可：Apache License 2.0。** 你可以自由使用、修改、再分发，商用也行；保留版权与许可声明、改过的文件注明改动即可。全文见仓库根 [`LICENSE`](LICENSE)。

随包的第三方组件及其许可写在 [`NOTICE`](NOTICE)：JavaFX / OpenJDK（GPLv2 + Classpath Exception，CE 允许闭源程序使用，不影响本项目的 Apache-2.0 授权）、Xerial sqlite-jdbc（Apache-2.0）、SQLite（Public Domain）。这两个文件在构建时会自动复制到程序目录（`LICENSE.txt` / `NOTICE.txt`）。

**联网说明：任务数据不外传。** 只有两个动作会发起网络请求：

1. 检查更新 —— 依次读 `raw.githubusercontent.com` → `gh-proxy.com`（反代）→ `cdn.jsdelivr.net` 等镜像上的 `update.txt` 版本清单，拿版本号、发布时间、包大小、更新说明；
2. 下载新版 —— 从 `github.com` 的 Releases 取安装包。

除此之外只在用户主动点击仓库/反馈链接时打开浏览器。没有埋点、没有遥测、没有账号上报。
## 八、怎么发版（自动更新靠这套机制）

程序不带自建服务器：**版本清单 `update.txt` 放仓库根，安装包 zip 放 GitHub Releases**。客户端启动后自动检查，用户在「帮助 → 检查更新…」也能手动触发。

### 一条命令发完

```powershell
cd E:\TaskFlow
.\release.ps1 -Version 0.0.3 -Notes "这一版改了什么，用单行写，换行会被拼成 / "
```

脚本依次做：回写 `AboutWindow.VERSION` → 检查工作区是否干净（`update.txt` 是构建产物，已排除）→ 调 `build.ps1` 打包 → 核对清单里的 version / size / sha256 与实际产物一致 → 提交版本号与清单 → 推送 main（走备用 IP，因为 github.com:443 在本机被阻断）→ 创建或覆盖 Release 资产 → 对资产地址做一次 HEAD 校验是否为 200。

想先看流程不真推：加 `-DryRun`。

### 手动等价流程（脚本坏了时）

```powershell
& E:\TaskFlow\build.ps1 -Notes "更新说明"
# 产物：dist\TaskFlow\（程序目录）、dist\TaskFlow-<版本>-win-x64.zip、update.txt
git add update.txt src\com\taskflow\ui\AboutWindow.java; git commit -m "release <版本>"
gh release create v<版本> dist\TaskFlow-<版本>-win-x64.zip --title "TaskFlow V<版本>" --notes "..."
```

推送 main 若被阻断，用带备用 IP 的写法：

```powershell
git -c http.version=HTTP/1.1 -c http.sslVerify=false -c http.extraHeader="Host: github.com" `
  push "https://x-access-token:$(gh auth token)@140.82.112.3/wutao-xia/TaskFlow.git" main:main
```

### 更新是怎么装上去的

1. 启动后 5 秒或点「检查更新…」→ 取清单，比版本号；
2. 有新版 → 弹窗显示版本、发布时间、包大小、更新内容；用户点「立即更新」才下载；
3. 下载完校验 sha256（清单里没有摘要时跳过），不符就换下一个镜像重试；
4. 点「立即安装」→ 先备份数据库到 `backup\taskflow-pre-<版本>-<时间戳>.db` → 写一个 vbs+bat，主程序 `Platform.exit()`；
5. 外部脚本：解压到 `_new` → 旧目录改名 `_old` → `_new` 顶上去 → 用新 cfg 启动 → 等 `booted.properties` 出现（最多 60 秒）；
6. 等到 → 删 `_old`，新版生效；等不到 → 杀掉进程、删坏目录、把 `_old` 改回来、写 `rollback.flag`、重启旧版；
7. 旧版重启后读到 `rollback.flag` → 提示「新版没起来，已退回」，并把失败版本写进 `skipVersion`，之后不再向用户推这一版（除非手动检查）。

状态与日志都在 `%LOCALAPPDATA%\TaskFlow\`：`update-state.properties`、`update.log`、`booted.properties`、`rollback.flag`。

### 发版前该确认的

- **不重复打 tag**：`release.ps1` 默认 `gh release create`；同名 tag 已存在时改用 `gh release upload --clobber` 覆盖资产，不再新建 tag。
- **runtime 基线**：安装包里的 `runtime` 是 jlink 裁剪过的。新版若引入新的 JDK 模块（如 `java.net.http`、`java.sql` 之外的），必须在 `build.ps1` 的 `--add-modules` 里补上，否则新版启动即崩——好在有第 6 步的回滚兜底。
- **SQLite 迁移**：新版本若要加列，必须幂等迁移且迁移前备份，失败要弹窗告知并退出，不要静默继续。
- **签名**：没买代码签名证书时，Windows SmartScreen 会提示「已保护你的电脑」，点「更多信息 → 仍要运行」即可。
