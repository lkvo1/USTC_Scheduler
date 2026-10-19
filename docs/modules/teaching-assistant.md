# 助教管理

## 负责什么

0.6.0 新增中科大助教管理系统（TAM）接入。复用应用已有的统一身份认证，把学生本人本学期的已录用课程、岗位要求、周/月汇报和未读消息中的任务放在一处，并接入本地待办、系统日历与提醒。

学校入口：[中科大助教管理系统](https://tam.cmet.ustc.edu.cn/ustcta-pc/index.html#/login?redirect=%252Fhome)。

这是读取与本地提醒功能。申请岗位、提交或撤回汇报、批改评价、审批等操作仍在学校系统完成；蜗壳不会调用这些写入接口，也不会把通知标记为已读。

## 使用入口与行为

1. 在“设置 → 统一身份认证”登录校园账号。已有有效登录状态时，无须再登录一次。
2. 打开“设置 → 助教管理”，开启默认关闭的“同步助教管理系统”。校园账号页也有“助教管理”入口。
3. 开启时立即同步；0.6.1 起使用独立请求，不等待课表、第二课堂和 BB。之后按各自的 12 小时缓存时效刷新，也可在助教页点击“立即同步”，页面显示认证、课程、周报、月报和通知等阶段。
4. 页面显示已录用课程的课程号、课堂号、教师、原始课程安排及岗位要求；工作安排显示待处理汇报和识别出的期限。
5. 点“工作安排”分组里的一项打开对应本地任务，补充日期或标记完成。“打开学校助教系统”用浏览器进入官网，浏览器可能需要另行登录。

关闭同步后，已有待办仍保留。课程安排以学校原文展示，不把助教课程重复展开成教务课表事件。已有日历、通知和准时提醒权限决定任务能否写入系统日历及准时发出通知，相关说明见 [系统日历](calendar.md) 与 [提醒](reminders-and-popups.md)。

## 数据与截止时间

| 内容 | 处理方式 |
| --- | --- |
| 本学期已录用课程 | 读取申请批次、录用结果及详情，只展示 `hireResult=true` 的课程和岗位要求 |
| 周汇报 | `SUBMITTED` 表示已提交；`NOT_SUBMITTED` 和 `CANCELLED` 保留为待处理，撤回项注明“已撤回，待重新提交” |
| 月汇报 | `REPORTED` 表示已汇报，`UN_REPORTED` 保留为待处理；展示月份、课程和学校返回的工作状态 |
| 周报汇报日、月报月份 | 作为工作安排展示，不推断成截止日期，不拿申请结束日期或提交时间当截止时间 |
| 未读通知与公告 | 读取 `read=0` 的消息，用本地 `RuleParser` 识别有日期的任务；保留发布时间、原文及解析说明，供用户核对 |
| 没有明确期限的汇报 | 生成 `dueAt=0` 的待确认任务，设置日期前不安排截止提醒 |

通知的相对日期按发布时间解析，而非按本次同步时间解析。学校时间按 `Asia/Shanghai` 转换为任务时间。规则已识别日期但原文没有时刻时，沿用规则引擎的 23:59 默认值，并在备注里说明；无有效发布时间、没有识别到日期、已完成或不确定的通知任务不会自动导入。

外部工作使用稳定来源键合并到 `TaskStore`，重复同步不会重复新增。同一公告内的重复任务会合并；不同公告保留各自的来源身份，避免一条消息变为已读后改变另一条的身份。同一公告中标题语义不变而明确期限变更时，更新已有任务；标题改变可能成为另一项任务，仍应核对通知原文。

对于来源没有期限的任务，用户手动补充的日期在后续同步中保留；来源提供明确新期限时更新原日期。学校确认已提交的已有待办会标为完成并取消提醒。检测到周报从非撤回变为撤回时，重新打开该待办；相同撤回状态的后续同步会尊重用户再次手动完成的选择。没有历史快照时也不会重开已有完成项。首次同步不会把历史已完成汇报全部加入待办。用户删除的外部任务会记住来源键，后续同步不再自动加回。

## 实现与失败处理

| 代码 | 职责 |
| --- | --- |
| `core/campus/.../TamClient.kt` | CAS 登录、当前账号身份与业务类型、学期及学生接口读取、分页、结构化数据解析 |
| `core/campus/.../TamNoticeParser.kt` | 通知 HTML 转纯文本、发布时间解析、本地日期规则、任务身份与去重 |
| `core/campus/.../TamCacheCodec.kt` | 课程和工作快照的 JSON 编解码 |
| `core/campus/.../CampusSync.kt`、`CampusSnapshots.kt` | 快照编解码及两路结果合并；失败时保留旧内容，迟到的校园结果不能覆盖新助教数据 |
| `app/.../feature/campus/CampusRepository.kt` | 独立助教同步线程、阶段提示、独立缓存时效、启停与账号切换隔离；把工作合并为本地任务 |
| `app/.../feature/campus/TeachingAssistantActivity.kt` | 原生助教课程与工作页面、设置提醒和打开官网入口 |
| `app/.../TaskStore.java` | 按来源键读取与合并，保留手动日期，完成和删除后维护日历及提醒 |

登录使用已有的加密 TGC，向 CAS 换取本次服务票据，再读取 TAM 同源回调中的 `idToken`。TAM token 仅在本次同步内使用，不写入助教快照；业务请求使用学校前端相同的 `Authorization` 方式，API 重定向不会携带该认证头继续访问。账号接口仅查询 token 对应的当前账号，不枚举其他人的账号。

HTTP 错误、无权限、非数据响应、重复分页或明确未读完的分页都会使本次助教同步失败，页面继续显示上次成功的内容；失败结果不用于改写本地助教待办。统一身份认证过期时提示重新登录。服务端错误正文和登录跳转异常不直接展示，以免把票据带入状态信息。校园账号退出或切换后，正在同步的旧账号结果不能再写入缓存；每次重新登录会清除旧校园快照，防止换号后继续显示前账号课程，已有本地待办保留。

## 公开前端协议依据

实现依据为 2026 年 10 月查看的学校公开前端脚本，不是官方开放 API 承诺。业务数据仍需要本人的登录权限。主要证据如下，脚本文件名可能随学校发布而改变。

| 公开脚本 | 核对内容 |
| --- | --- |
| [登录回调脚本](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-2d0b2718.d2e6c93d.js) | `/ucas-sso/login`、回调 `idToken` 和前端路由 |
| [应用脚本](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/app.c460f553.js) 与 [公共 API](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-api.7fa094cc.js) | `ok/data` 响应、认证头、当前账号的身份和业务类型、学期和消息接口 |
| [录用结果](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-c1cb747a.0c38db97.js) 与 [录用详情](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-70582ba6.c3e0ae11.js) | 批次和录用结果、`forSettingVO.lesson`、`assistRequestResult.resOptionVOList` 岗位要求 |
| [周汇报](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-5f9cb248.0e60cc67.js) 与 [月汇报](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-2d0e50dc.1202532d.js) | 学生读取接口、提交状态、汇报日与月份字段 |
| [消息组件](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-ebf846aa.73074c48.js) 与 [列表组件](https://tam.cmet.ustc.edu.cn/ustcta-pc/static/js/chunk-elementUI.1e6c8e9d.js) | 未读通知/公告列表、发布时间、`queryPage__` 及分页信息 |

业务接口都在 `https://tam.cmet.ustc.edu.cn/ustcta-server` 下，通过 GET 读取：

- `/api/v1/poa/sys-auth/account/get-by-login-name`：学校前端用 token 读取当前账号身份及可用业务类型。
- `/api/v1/common/semester/getCurrentSemester`：必要时补取当前业务类型的学期。
- `/api/v1/for-student/post-apply/batch/search`、`result/search`、`result/info/{id}`：申请批次、本人录用结果和详情。
- `/api/v1/for-student/stu-week-report/search`、`stu-month-report/search`：本人周/月汇报。
- `/api/v1/common/notification/search`、`notice/search`：本人未读通知与公告。

没有访问管理员的汇报周期配置、岗位管理、人员管理或审批接口，也没有借这些接口获取期限。学生列表未提供可证实的截止时间时，保留待确认状态。

## 验证状态与待办

2026-10-12 已通过 `:core:campus:test`（78 项）和 `:app:testDebugUnitTest`（32 项），`:app:assembleDebug` 构建成功，`:app:lintDebug` 无错误（仍有警告）。日志在本机忽略目录 `artifacts/build-0.6.0.log`。

同日已在小米 23127PN0CC（Android API 36）安装并启动 0.6.0 / 11，`external_sync` 真机检查通过：来源键查找、去重、手设日期保留、明确新期限更新、完成取消待发送提醒、删除后不再导入及旧接口兼容。该检查使用合成任务，不代表真实学校数据或通知送达已验证；日历分支仅在手机已授权日历权限时执行。

0.6.1 修复助教同步排在整轮校园数据之后的问题。84 项校园模块测试、32 项应用单元测试、构建及 lint 均通过。小米手机真实账号检查 `tam_sync` 于同日通过：独立同步耗时 3314 毫秒，读取 1 门课程、16 项工作（9 项待处理），已有课表和 BB 数据及同步时间未被改写。只记录汇总，不记录账号、课程名称、通知正文或票据。日志在本机 `artifacts/tam-sync-0.6.1-device.log`。这次检查确认读取与导入链路可用，尚不能代替逐项内容核对及真实提醒送达验收。

已编写的验证入口包括 `TamClientTest`、`TamNoticeParserTest` 和 debug 设备检查 `external_sync`。后者仅使用 UUID 隔离数据库及合成任务，检查重复同步、手设日期保留、明确新期限更新、完成取消提醒和删除后不再导入，结束后清理合成数据。

真实账号读取和 CAS 复用已通过本次检查。进一步验收仍需核对：凭据过期处理、本学期及已录用课程是否一致、周/月汇报与撤回状态、未读通知期限、手动设置日期后的再次同步，以及有权限时的实际日历与提醒行为。
