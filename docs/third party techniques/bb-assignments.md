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
