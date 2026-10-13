# BB 平台作业截止时间调研

调研日期：2026-10-09。方法：电脑上不登录访问公开页面；手机上用应用里保存的统一身份认证凭据跑 debug 探针（`adb shell am instrument -e phase campus_probe cn.edu.ustc.scheduler/.DeviceChecks`，代码在 `app/src/debug/kotlin/cn/edu/ustc/scheduler/CampusProbeChecks.kt`）。探针只输出状态码、字段名和计数，原始输出在 `artifacts/campus-probe-*.log`（已去掉姓名和学生编号）。参考了 USTC Helper 油猴脚本 1.4.0 里的 BB 部分。

## 结论

BB（`www.bb.ustc.edu.cn`，Blackboard Learn 3300.0.1，Original 界面）可以用统一身份认证凭据登录，作业截止时间从日程表的 JSON 接口读取，提交状态从作业页面标题判断。不需要学校注册 REST 应用。

## 登录

1. 校外访问会先遇到网络信息中心的认证网关：`/` 跳到 `/nginx_auth/?next=…`，点“登录”去 `login.php?next=<目标地址的十六进制>`，再经 `passport.ustc.edu.cn` 跳到 `id.ustc.edu.cn/cas/login`，service 是 `http://www.bb.ustc.edu.cn/nginx_auth/login.php?next=…`。用 TGC 换这个 service 的票据即可通过。平板在校园网里时没有这一步。
2. BB 自己的登录页 `/webapps/login/` 里有统一身份认证链接：`https://passport.ustc.edu.cn/login?service=…`，service 指向 `/webapps/bb-SSOIntegrationDemo-BBLEARN/execute/authValidate/customLogin?returnUrl=…&authProviderId=…`。带着 TGC 跟随跳转，最后落到 `/webapps/portal/execute/tabs/tabAction`，得到会话 Cookie `s_session_id`、`session_id`、`JSESSIONID`。
3. 门户页标题是“欢迎，<姓名>”，日志和截图里要去掉。

## 截止时间

`GET /webapps/calendar/calendarData/selectedCalendarEvents?start=<毫秒>&end=<毫秒>&course_id=&mode=personal`

- 返回 JSON 数组。实测前 30 天到后 120 天共 7 条，`eventType` 全是“作业”，`itemSourceType` 全是 `blackboard.platform.gradebook2.GradableItem`。
- 字段：`title`（作业名）、`calendarName`（课程名）、`calendarId`（形如 `CSdddd.dd.ddddFA`，课堂号加学期，不是 Learn 的课程主键）、`itemSourceId`（形如 `_dddddd_d`）、`start`/`end`（本地时间 `yyyy-MM-ddTHH:mm:ss`）、`startDate`/`endDate`（UTC，带 `Z`）、`attemptable`、`allDay` 等。
- 7 条的 `start` 和 `end` 都相同，就是截止时刻。建议用 `endDate` 转北京时间。

## 提交状态

`GET /webapps/calendar/launch/attempt/_<itemSourceType>-<itemSourceId>`（注意开头的下划线，不带会 404）会跳到 `/webapps/assignment/uploadAssignment?course_id=…&content_id=…&mode=view`。页面 `#pageTitleText` 以“上载作业”开头表示未提交，以“复查提交历史记录”开头表示已提交；已评分时 `#aggregateGrade` 有分数。这个判断和 USTC Helper 一致。

## 试过但不可用的

| 接口 | 结果 |
| --- | --- |
| `/learn/api/public/v1/calendars`、`/calendars/items` | 404，这个版本没有日历 REST API |
| `/learn/api/v1/calendars/dueDateCalendarItems` | 400（Ultra 内部接口） |
| `/learn/api/public/v2/courses/{id}/gradebook/columns` | 200，但 5 门课 8 列里没有一列带 `grading.due` |
| `/learn/api/public/v1/users/me`、`/users/me/courses` | 200，可用来列课程，但拿不到截止时间 |

## 0.5.0 的实现

按下面的建议做了，代码在 `core/campus/src/main/kotlin/cn/edu/ustc/scheduler/campus/BbClient.kt`：

- `/webapps/login/` 对访客也会下发 `s_session_id`，所以不能用这个 Cookie 判断是否已登录。第一版就是因此跳过了统一身份认证，结果日程表返回 HTTP 500。现在以页面为准：登录页还显示统一身份认证链接就说明没登录，跟随链接后不能停在 `/webapps/login/`。
- 状态检查窗口改成 7 天前到 30 天后，刚错过截止但其实已经交了的作业也能标为完成。
- 作业变成任务的规则见 [校园账号与数据源](../modules/ustc-sources.md)。

## 接入建议

1. `BbClient`（`:core:campus`）：必要时过校外网关，再走登录页里的统一身份认证链接，复用现有 `CasClient` 和 `CampusHttp`（Location 去引号、USTC 明文地址升级 https 已经实现）。
2. 每 6 小时读一次今天前 7 天到后 60 天的日程表，转成 `EventKind.DEADLINE`，来源记“BB · 课程名”。
3. 只对 7 天内截止的作业查提交状态，已提交的标为完成；状态页每条一次请求，注意频率。
4. 截止时间就是 BB 上老师设的时间；老师没有在 BB 设截止的作业不会出现在日程表里。

## 2026-10-13 补充：按学期读 REST 接口

用户反馈两个问题：老师没在 BB 设截止时间、只在作业说明里写了 DDL 的作业（例如“本次DDL为10月19号7：49”）识别不到；另外有往年的作业被当成今年的。在电脑上用用户自己登录的 BB 会话（内置浏览器，只读）核对了接口，记录只写结构，不写真实课程内容。

### 发现

- 日程表 `selectedCalendarEvents` 只返回 BB 上设了截止时间的作业。某门课的成绩列里有 5 次作业，日程表里只有前 3 次，后 2 次老师没设截止时间，其中 1 次的截止时间写在说明正文里。
- 日程表按时间窗口返回，不区分学期；前 400 天到后 200 天的窗口里有上学期（`2026SP`）课程的作业。
- 学生会话下这些 REST 接口可用（Learn 3300）：

| 接口 | 结果 |
| --- | --- |
| `GET /learn/api/public/v1/terms?limit=200` | 200。每个学期有 `id`（`_39_1`）、`name`（“2026秋季学期”）、`availability.duration`（`DateRange`，`start`/`end` 为 UTC） |
| `GET /learn/api/public/v1/users/me/courses?limit=100` | 200。选课记录：`courseId`（Learn 主键，`_36136_1`）、`availability.available`。`expand=course` 不起作用 |
| `GET /learn/api/public/v1/courses/{id}` | 200。`courseId`（课堂号加学期，`011040.01.2026FA`）、`name`、`termId`。v2、v3 是 404 |
| `GET /learn/api/public/v2/courses/{id}/gradebook/columns` | 200。作业列有 `contentId`；`grading.due` 只在设了截止时间时出现；“总计”这类计算列没有 `contentId` |
| `GET /learn/api/public/v1/courses/{id}/contents/{contentId}` | 200。`body`（HTML 说明）、`created`（发布时间，UTC）、`availability.available` |
| `GET /learn/api/public/v1/courses?termId=_39_1` | 200，但列出全校该学期的课程，不能用来找自己选的课 |

- 成绩列的 `id` 和日程表的 `itemSourceId` 相同，所以任务键 `bb:<id>` 不变，已经导入的任务不会重复。
- 没设截止时间的作业也能用 `/webapps/calendar/launch/attempt/_blackboard.platform.gradebook2.GradableItem-<列 id>` 查提交状态。
- 选课记录按课程主键从大到小排，就是从新到旧。实测 44 条选课记录，查到连续 8 门不是当前学期的课就停，一共查了 20 门课的详情，找到的 12 门和 BB 首页“当前学期课程”模块列出的一致。

### 现在的做法

`BbClient.currentAssignments`：

1. 学期接口里，今天落在“开学前 7 天到结束后 14 天”之间的学期算当前学期。
2. 选课记录从新到旧逐门查课程详情，留下当前学期、可访问的课；连续 8 门不是当前学期就停。
3. 每门课读成绩列，只看有 `contentId` 的作业列：
   - 有 `grading.due`：在时间窗口内的再读一次正文，对学生隐藏的不要（老师从去年的课复制内容时，日期会顺延到今年，但作业在发布前是隐藏的），其余直接用；
   - 没有：读作业正文，用 `RuleParser`（跳过动作词门槛、要求有日期、带上第 1 教学周周一）从标题和正文里找日期，以发布时间为参照。多个日期时优先取截止词附近的，取最晚的。月日早于发布时间又没写年份的，顺延一年；
   - 都没有：两周内发布的作为待确认导入，更早的忽略；对学生隐藏的忽略。
4. 只留前 7 天到后 60 天截止的（没日期的除外），提交状态的检查规则和以前一样。
5. 学期接口或选课接口用不了时，退回日程表；只保留课堂号末尾的学期代码属于当前学期的（9–12 月 `yyyyFA`，1 月上一年的 FA，3–6 月 `yyyySP`，2、7、8 月是相邻两个学期），读不出代码的保留。

用真实数据按同样规则在浏览器里模拟一遍：得到 9 项作业，比日程表多出正文里写了 DDL 的那一次，截止时间解析为 10 月 19 日 07:49；三周前发布、没写日期的 2 次作业被忽略。App 里跑通这条路径**还没在真机上验证**。

“往年的作业被当成今年的”是用户的同学测出来的，那个账号的数据看不到。按上面的做法，两条可能的来路都堵上了：往年课程的作业（无论走 REST 还是退回日程表）和复制到今年课程里、还没发布的旧作业。已经导入手机的错误任务不会自动删除。

## 0.7.2：同步后清理

0.7.1 让用户“手动删除一次”误导入的往年作业，这个说法有问题：删除会把作业记进忽略表，以后无论同步结果如何都不会再加回来，所以删掉后看“会不会回来”分不出问题修没修好；而不删的话，同步只增改不删，错误任务会一直留着。

0.7.2 的做法：
- `BbClient.currentAssignments` 返回 `BbSync`，除了作业外还有 `known`：本学期课程里学生能看到的全部作业 id（窗口内外、有没有日期都算；对学生隐藏的和其他学期课程的不算）。任何一次读取失败（课程详情、成绩列、没日期作业的正文）或退回日程表时，`known` 为空，不做清理。学期之间没有当前学期时也不清理。
- `known` 存进快照（`CampusSnapshot.bbKnown`）。App 同步后用它清理：`bb:` 开头、没完成、不在 `known` 里、而且没有日期或截止在同步窗口（前 7 天到后 60 天）内的任务被移除（`BbCleanup` 和 `TaskStore.removeExternal`）。已完成的、更早或更晚的保留作记录。
- 移除不记入忽略表：如果某次误删了正常作业，下次同步会重新导入。
- 0.7.3 起用户自己删的 BB 任务也不再被记住：只要 BB 上还有，下次同步就加回来（`upsertExternal(..., honorDeletions = false)`），以前删除留下的忽略记录在重新导入时清掉。不想再提醒的作业标为完成即可。
- “校园账号”页列出最近一次同步到的 BB 作业（课程、截止时间、来源、是否提交），和任务列表无关，删过的任务也能在这里核对同步结果。
