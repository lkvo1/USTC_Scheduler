# 校园账号与数据源

## 负责什么

用 USTC 统一身份认证登录，从教务系统、BB 平台拉取课表、考试、作业和公告，转成任务和课程。

技术细节见 [pyustc 调研](../third%20party%20techniques/pyustc-ustc-services.md)。

## 现在（0.13.0）

代码在 `:core:campus`（纯 Kotlin，`CampusHttp`、`CookieJar`、`CasClient`、`EamsClient`、`ExamParser`、`YoungClient`、`BbClient`、`CampusSync`），应用侧是 `feature/campus/`。

- 登录：`CasLoginActivity` 在 WebView 里打开 `id.ustc.edu.cn`，只读 `SOURCEID_TGC`，用 Keystore 加密保存（`CredentialVault`）。
- 过期后自动重新登录（2026-10-17，0.9.0 发布，默认关闭）：账号页可以填学号和统一身份认证密码，先用它们登录一次，成功才保存（`CredentialVault`，Keystore 加密）。之后同步时凭据失效，`CampusRepository.relogin` 用 `CasLogin`（pyustc 的 HTTP 登录流程：页面里的 AES 密钥加密密码后提交）在后台重新登录一次，拿到新凭据接着同步。课表和助教两个同步线程共用一把登录锁，一次失效只登录一次。密码被拒（学校回 HTTP 401，页面写“用户名或密码错误”）、要验证码或短信验证时停止自动登录，等用户手动登录或重新保存密码；网络失败不停止。思路参考了 MyUSTC（它保存学号密码，在隐藏的 WebView 里自动填表），它的仓库没有许可证，没有用它的代码。
- 教务：经访问网关（`analytics.ustc.edu.cn/.isg/gateway`）拿票据，读学期、当前教学周和课表（`weeksArray`/`weeksStr`），展开成每次上课。
- 第二课堂：AES-CBC 加密参数，读已参与的活动。
- BB（0.5.0，2026-10-13 改为按学期读 REST 接口）：校外先过网络信息中心的认证网关，再走登录页里的统一身份认证链接拿会话；用 REST 接口找出当前学期（学期起止日期前 7 天到后 14 天）选的课，读每门课的成绩列：BB 上设了截止时间的直接用；没设的读作业说明，用发布时间作参照从正文识别截止时间（如“本次DDL为10月19号7：49”）；都没有的、两周内发布的作为“待确认”导入。只保留前 7 天到后 60 天截止的。REST 接口用不了时退回旧办法，读日程表 `selectedCalendarEvents`。对没写日期的和 7 天前到 30 天后截止的作业打开提交页看标题判断是否已交（每次同步最多 15 页）。作业交给 `TaskStore.upsertExternal`，按 `bb:<itemSourceId>` 去重变成普通待办，有提醒、写系统日历；BB 显示已提交的标为完成；以 BB 为准，用户删掉的作业只要 BB 上还有，下次同步会加回来（0.7.3 起；以前删掉的也会回来），不想再提醒就标为完成，同步不会把它改回未完成；截止时间变了就更新原任务。0.7.2 起，完整同步（每门本学期课程都读成功）后，BB 上已经看不到的作业从待办里移除：只移除没完成的、截止在同步范围内或没日期的；“校园账号”页列出最近一次同步到的 BB 作业和截止时间的来源。账号页有“同步 BB 作业”开关，默认打开。
- 考试（2026-10-13，0.7.4 发布）：`EamsClient.exams` 复用课表那次教务登录，读考试安排页，`ExamParser` 解析 `#exams` 表。排好时间的考试成为 `EXAM` 事件（id 为 `exam:<课堂号>:<课程名>:<考试类型>`），出现在首页时间线、月历和 24 小时视图；时间未定的只计数，显示在账号页的“考试安排”一行。应用侧 `CampusRepository.applyExams` 把还没结束的考试变成待办任务（`ExamTasks`，来源“教务 · 考试”，截止时间是开考时间，所以提醒在开考前 15 分钟），已结束的标为完成，页面上已经没有的未完成考试任务移除；用户删掉的考试任务不会再加回来。首页、月历和 24 小时视图里，同一场考试只显示考试本身，不再重复显示它的任务。考试页读取失败时保留上次的考试，课表失败时不影响考试。[系统日历](calendar.md) 里设计的“前一天 20:00、开考前 1 小时”两次提醒还没做。
- 同步：打开“今天”或“日程”页时，距上次同步超过 12 小时自动同步；账号页可以手动同步。0.13.0 起应用不打开时也由后台任务同步：每 2 小时运行一次，距上次同步超过 6 小时才真的同步，见 [通知监听 · 后台任务](notification-listener.md#后台任务0130)。后台不强制同步，自动登录被拒后不会再试。每个数据源独立，一个失败时保留它上次的数据。

考试安排页的结构只来自别的项目的代码，真实页面没有对照过，本地测试用的是按同样结构合成的页面。

真机（MatePad Pro，校园网）上：教务 11 门次课程 116 次上课、第二课堂 125 项、BB 5 项作业（2 项显示已提交、1 项未提交、2 项超出检查窗口）。BB 的校外网关只在电脑上不登录看到过流程，单元测试里模拟过，真机校外环境没有测。

## BB 课程浏览

主导航「课程」读取登录账号可访问的 BB 选课。选课后可以读公告、按提交状态筛作业，查看已公开的成绩、批语和附件，也可以在课程资源中选择多份文件下载。课程列表涵盖当前账号可访问的选课。0.17.0 优先用 BB 学期起止日期分组，缺失时参考课堂号的年份和春、夏、秋标记。历史学期默认收起，搜索按课程名、课堂号及学期匹配。将来开课和无法确定学期的课程各自列出。提醒同步仍按学期和截止时间取数。课程页的文件预览在设备上完成。[课程栏目开发记录](../log/2026.11.19.md)

每门课的「成绩」从成绩列与当前学生的成绩记录读取，包含教师已登记的作业、考试、手工成绩和总评。服务提供满分时一并展示。零分按零分显示，待公布和免评有独立状态。学校运行的 BB Original 无法直接提供接口时，改读该学生自己的「我的成绩」页。[Blackboard 学生成绩说明](https://help.anthology.com/blackboard/student/en/original-course-view/grades.html)

### 提交作业（0.18.0）

在担任助教、教师或批阅者的课程中，刷新课程后进入「作业」，打开一项并点「批量下载学生作业」。选择保存目录后，Android 将该项作业已提交的各次记录打包为 ZIP，保留正文和附件。

在「课程 → 作业」打开一项，点「提交作业」。蜗壳在应用内打开这门课、这项作业的 BB 学生表单。可在学校编辑器里输入正文，也可点选择文件，从 Android 文件选择器上传。支持的格式、是否允许多次尝试和截止后的提交规则由教师在 BB 设置。点 BB 的提交按钮后，以页面上的确认编号或提交历史为准。中途断网可重新打开查看记录，应用不会重发上一笔提交。已交的作业从「查看提交记录」进入。[Blackboard 学生提交说明](https://help.anthology.com/blackboard/student/en/original-course-view/assignments/submit-assignments.html)

支持独立浏览会话的 Android WebView 会为 BB 作业单独保存网站数据。旧版 WebView 在打开表单前清理内置网页的登录状态，再载入当前学生的 BB 会话。

学校启用邮件回执时由 BB 发信至绑定邮箱。蜗壳在识别前过滤这类回执，普通作业通知和要求补交的邮件仍会处理。[邮箱模块](mail.md)

## 课程与活动主页

在「设置 → 通知与网页 → 课程与活动主页」添加网址，可选每小时、每 6 小时或每天检查一次，也可以点「立即检查」。首次读取只记录当前页面，之后有新内容才交给共享 AI 模型。

一般网页使用 HTTPS。科大教师主页还支持 `http://staff.ustc.edu.cn/` 的默认端口 80。应用会核对每一步跳转，只读取该页的可见正文。页面需要在手机当前网络中能打开；学校曾公告旧平台停止对外服务。[学校公告](https://wxb.ustc.edu.cn/2022/1020/c30558a576489/pagem.htm)

## 设计

### 登录

```mermaid
sequenceDiagram
    participant U as 用户
    participant W as WebView 登录页
    participant V as 凭据保险箱（Keystore）
    participant T as Ticket 服务
    participant J as 教务系统
    U->>W: 在 id.ustc.edu.cn 输入账号密码（含验证码）
    W-->>V: 登录成功后读取 SOURCEID_TGC Cookie，加密保存
    T->>V: 需要访问教务时取出 TGC
    T->>T: GET /cas/login?service=教务回调，不跟随重定向，取 ticket
    T->>J: GET /ucas-sso/login?ticket=...
    J-->>T: 教务会话 Cookie
```

- 默认密码只在 WebView 里由用户输入，应用不读取、不保存；用户在账号页开启“过期后自动重新登录”后，学号和密码才加密保存。
- TGC 失效时（访问 `/cas/login` 不再重定向），开启了自动重新登录就先用保存的密码登录一次；没开启或登录失败时，首页显示“校园账号需要重新登录”，不在后台反复尝试。
- 退出登录时删除 TGC、保存的学号密码和所有服务的会话 Cookie。

### 数据源接口

```kotlin
interface CampusSource {
    val id: String                      // "eams_timetable"、"eams_exam"、"bb"
    suspend fun sync(session: CampusSession): SyncResult
}

sealed interface SyncResult {
    data class Ok(val courses: List<Course>, val items: List<RawItem>) : SyncResult
    data object NeedLogin : SyncResult
    data class Failed(val reason: String) : SyncResult
}
```

结构化的数据（课程、考试时间）直接生成课程和任务，不经过 Jev；BB 公告这类自由文本走 [智能分诊](smart-triage.md)。

### 各数据源

| 数据源 | 地址和方式 | 状态 |
| --- | --- | --- |
| 教学周 | `GET jw.ustc.edu.cn/home/get-current-teach-week` → `weekIndex` | 0.3.0 已接入 |
| 课表 | `GET /for-std/course-table` 取学生 ID 和学期，再 `GET /for-std/course-table/semester/{学期ID}/print-data/{学生ID}?weekIndex=` | 0.3.0 已接入 |
| 考试 | `GET /for-std/exam-arrange`（跳到 `/for-std/exam-arrange/info/{学生ID}`），解析页面里 `#exams` 表的 8 列：课堂号、考试类型、课程名、时间、考场、教学楼、校区、说明。页面结构参考 Life@USTC 和 DailyNic 的代码 | 2026-10-13 接入，0.7.4 发布，真实账号未验证 |
| BB 作业和公告 | REST 接口（学期、选课、成绩列、作业正文），退路是日程表 `selectedCalendarEvents`；提交页标题判断是否已交，见 [BB 调研](../third%20party%20techniques/bb-assignments.md) | 0.5.0 作业已接入，2026-10-13 改为只读当前学期、补上没设截止时间的作业。0.15.0 已接入课程公告，0.16.0 支持按课阅读，0.17.0 增加个人成绩册，0.18.0 支持在课程内提交作业 |
| 第二课堂 | `young.ustc.edu.cn` | 0.3.0 已接入（已参与的活动） |

### 同步时机

- WorkManager 周期任务：课表每天一次（06:30 左右），考试和 BB 每 6 小时一次，只在有网络时运行。（2026-10-20 先做了简单版：JobScheduler 每 2 小时，整个校园同步超过 6 小时才跑，各数据源还没分开定时。）
- 首页下拉刷新时立即同步一次。
- 每次同步记录时间和结果，设置页显示“上次同步：今天 06:31 · 成功”。

### 网络

`:core:network` 模块，OkHttp。每个服务一个 CookieJar，Cookie 持久化时加密。User-Agent 用普通浏览器的值。请求频率控制在上面的同步时机内。

## 测试

- 解析逻辑（课表 JSON、考试页面）用保存下来的去标识化样本做 JVM 单元测试。
- 电脑上用 pyustc 拉同一份课表，对比字段，作为对照。
- 真机：登录、课表显示、杀进程后凭据仍有效、凭据过期提示。
- 密码登录：`CasLoginTest` 7 条，对着 `FakeCampusServer` 测成功（Cookie 路径 `/cas/`）、密码错误、短信验证、登录页改版、错误信息解析和加密结果（openssl 算的参考值）。2026-10-17 用一个不存在的学号对真实 `id.ustc.edu.cn` 提交过两次：表单被接受，回 HTTP 401，错误在 `<div id="login-error-msg">` 里；解析按这个页面改过，并用保存下来的页面核对。真实账号的自动重新登录、学校会不会对后台登录要求验证码，都未验证。

## 待定

- 研究生的课表是不是同一个系统。需要研究生队员实测。
- 统一身份认证对新设备是否会要求二次验证。WebView 方案能处理，但要实测一次确认流程顺畅。后台密码登录遇到二次验证只能停下，频率要实测。
- 凭据多久失效没有量过。用户报告 10 月 16 日 16:44 同步成功、第二天上午就要重新登录。登录页有一个由服务器配置决定是否显示的“自动登录”开关（`sso.autoauth.config`，打开后表单提交到 `login?autoAuthEnable=true`），学校有没有开、开了凭据能撑多久，都没查到。
