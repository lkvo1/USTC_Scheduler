# 蜗壳日程验收矩阵

记录基准：2026-10-03，依据当前源代码和下方明确列出的测试输出。本文区分“已有实现”“本地自动测试通过”“真机/模拟器实测通过”；未记录运行证据的项目一律保留待验证，不因编译成功而提升状态。

已在 **P780、Android 11 / API 30** 安装并运行主应用，系统构建为 `RKQ1.210715.001 release-keys`。设备包元数据显示 QQ `9.3.60`、微信 `8.0.79` 已安装；QQ 已实际进入用户指定测试群，并在 0.1.4 完成一条指定真实新通知到唯一任务/系统日历验证；微信登录状态及真实通知链路仍未验证。日志与截图已逐项核对，见下方记录。最低 API 26 / 目标 API 35 是构建配置，不代表跨版本、跨厂商兼容性已经证明。

当前交付为 **0.1.5 / versionCode 6**，数据库仍为 schema 3，主应用 debug/release、fixture debug 与 lint 构建、APK hash 核对和两包手机安装通过；真实 QQ 指定文字聊天浮层与深层 fixture 72 条复测通过。上一版 **0.1.4 / versionCode 5** 的通知链路证据保留归属，当次 fixture 未重建。新增通知接收说明与 QQ/微信通知设置入口已在手机手动验证；0.1.4 默认 08:00 早间通知已只读事后回查确认送达，默认 21:00 仍待验。0.1.3 的三项修复、单元测试及提醒回归保留为历史证据，不改标为 0.1.4 重测。0.1.4 的指定真实 QQ 新通知到唯一任务/日历已通过，`verify_requested_calendar` 正向 PASS/code -1；尚未等待该真实任务的实际响铃。各版本、设备和失败记录分别保留，范围见 [后续真机验证](extended-validation.md) 和 [后台验证记录](background-validation.md)。

## 可核查的构建与本地测试基线

| 命令 | 执行结果 | 证明范围 | 不证明的范围 |
| --- | --- | --- | --- |
| `bash scripts/test-core.sh` | [core-0.1.3.log](../artifacts/core-0.1.3.log)：`PASS: 193 assertions (RuleParser + DailyPlanner)` | 常见/边界日期、歧义、误报、多任务、排序及复盘；前置完成背景后的新请求、适用对象条件保留及后置完成状态保守拒绝 | Android 存储、通知可达性、日历、后台与 UI |
| `bash scripts/test-chat.sh` | [chat-0.1.3.log](../artifacts/chat-0.1.3.log)：`ChatAnalyzer: 14 checks passed` | 空输入、催办与否定词、可能意图、敏感线索及回复措辞 | 真实聊天页面节点、浮层可用性、模型质量 |
| 同上 | `ModelClient endpoint: 11 checks passed (no network)` | HTTPS 地址规范化和拒绝异常地址 | DNS/TLS、鉴权、配额、真实服务响应或取消请求 |
| 同上，0.1.3 修复后复跑 | `LiveCloudThrottle: 23 checks passed`，14 条聊天规则与 11 条地址测试亦通过 | 稳定 3 秒、至少 30 秒间隔、当前片段去重与手动优先；旧卡片中断后当前片段可恢复且不能绕过节流，已完成/失败请求不被无关操作重试 | 真实无障碍事件、自动上传、TLS/模型服务与端到端取消 |
| 设备脚本本地模拟测试 | [device-script-tests-0.1.3.log](../artifacts/device-script-tests-0.1.3.log)：87 tests，OK；旧 background 日志保留 | 设备编排、检查条件与恢复分支的宿主逻辑 | 不代替设备上的权限、关屏、Doze 或重启执行 |
| 平台模块 `javac` 静态编译 | 通过，平台与核心类使用 API 35 的 `android.jar` 编译 | 对应源码可编译、引用的 API 在编译 SDK 中存在 | 真机执行、API 26–34 运行兼容性及行为正确性 |
| 0.1.5 构建/静态检查 | [build-0.1.5.log](../artifacts/build-0.1.5.log) 主应用 debug/release、fixture debug 与 lint 成功，**0 errors / 18 warnings** | 当前 APK hash 及手机主应用/fixture 安装已核对 | 构建本身不代替下方另列的浮层回归，也不重标旧版业务测试 |
| 0.1.4 构建/静态检查 | [build-0.1.4.log](../artifacts/build-0.1.4.log) 主应用 debug/release、lint 成功；lint **0 errors / 18 warnings**，本次 fixture 未重建 | 当前源码可打包，APK 校验和手机安装通过 | 不代表旧版单元或设备检查在 0.1.4 已复跑 |
| 0.1.3 构建/静态检查基线 | [build-0.1.3.log](../artifacts/build-0.1.3.log) debug/release、fixture、lint 均成功；lint **0 errors / 18 warnings** | 该版源码可打包，APK 校验及 USB 安装通过 | 不代替下方另行记录的设备回归、真实客户端或服务验证 |
| 0.1.2 构建/静态检查基线 | [build-0.1.2.log](../artifacts/build-0.1.2.log) debug/release、fixture、lint 均成功；lint **0 errors / 18 warnings** | 该版本源码可构建；警告含新增调试恢复记录的同步 preferences 写入 | 不能称零警告，不能由编译或 0.1.1 日志代替新修复完整运行验收 |
| 0.1.1 构建基线 | [build-0.1.1.log](../artifacts/build-0.1.1.log) 中 `BUILD SUCCESSFUL`；主应用 debug/release 与 fixture debug 构建通过 | 该次源码可打包；release 构建不等于发布签名与上架验收 | 任何业务端到端结果或 0.1.2 构建状态 |
| 0.1.1 `:app:lintDebug` 基线 | 当次报告：`0 errors, 17 warnings`；[报告路径](../app/build/reports/lint-results-debug.txt) 会随后续构建更新 | 当次无错误；警告为调试测试同步写 preferences 与中文字符串 | 不能称零警告；不将旧计数套用于后续构建 |
| 0.1.0 构建基线 | [build-final.log](../artifacts/build-final.log) 中 `BUILD SUCCESSFUL` | 保留首版打包记录 | 不替代 0.1.1 构建与行为验证 |

上述纯 Java 与 Python 测试的最新记录属于 0.1.3，没有另列 0.1.4/0.1.5 的复跑证据；聊天脚本增加实时调度策略后已复跑，三个测试进程均成功退出，编译仍有现有 `ModelClient` 使用弃用 API 的提示。源码变更后应复跑相关测试，保留实际输出。

## 已取得的 Android 11 运行证据

### 0.1.5 最终 QQ 浮层与合成回归

| 证据 | 实际结果 | 验证范围 |
| --- | --- | --- |
| [phone-0.1.5-install.log](../artifacts/phone-0.1.5-install.log) | 两包 Success，实际 0.1.5/code 6 | 主应用和 fixture 最终构建安装；当前 APK hash 见下方 |
| [overlay-0.1.5.log](../artifacts/overlay-0.1.5.log) | **72 assertions，PASS/code -1** | 实际正文/草稿/密码深度 29，editable 子节点深度 30；正文 important=false，40 节点。读取深层非重要正文、排除草稿子树/密码、固定片段、复制、拖动和离页清理均通过；仅 synthetic fixture |
| [qq-chat-live-0.1.5.log](../artifacts/qq-chat-live-0.1.5.log) | QQ 9.3.60 / P780 API 30 手动视觉检查通过 | 指定文字聊天入口及时限提示、卡片展开、正文含指定测试内容、本地标签及云按钮禁用；返回自身“今天”后浮层消失。原服务授权精确保留，Bound/NLS=true，云双开关关闭 |
| [qq-live-cleanup.log](../artifacts/qq-live-cleanup.log) | 清理状态核对完成 | 测试任务正常 UI 删除、无日历删除补偿队列或该任务闹钟引用，QQ 四项临时设置恢复、QQ 消息未删；删除后未直接查询 Calendar Provider |

生产修复为深度 32、`flagIncludeNotImportantViews` 和编辑框子树整体跳过，仍为 220 节点上限；未把 contentDescription 加入正文。只增加深度的中间版本合成 69 条通过，但真实 QQ 仍缺正文，相关 `*-0.1.5-depth-only` 日志保留；最终 72 条及上表 QQ 检查才对应当前 APK。真实 QQ 草稿/密码/复制未单独操作，不能由 fixture 外推；真实微信和云模型仍未验证。以下各版通知、提醒与单元结果保留原版本归属。

### 0.1.4 真实 QQ 通知与早间送达证据

| 证据 | 实际结果 | 验证范围 |
| --- | --- | --- |
| [phone-0.1.4-install.log](../artifacts/phone-0.1.4-install.log) | 安装 Success，实际 0.1.4 / code 5 | 无障碍 Bound、通知监听连接、自动导入开启、云双开关关闭、早晚时刻 08:00/21:00 |
| [notification-guide-0.1.4.log](../artifacts/notification-guide-0.1.4.log) | P780 / API 30 手动界面验证 PASS | 设置页通知前提说明及两项链接可见；QQ、微信链接分别打开对应系统通知设置页并返回，没有在此入口检查中更改频道 |
| 同日志 · 当时的实际消息与只读核验 | 历史 NOT VERIFIED | 当次入口检查还没有真实自动导入任务；后续结果见以下独立日志，不改写旧日志 |
| [qq-notification-live-result.json](../artifacts/qq-notification-live-result.json)、[qq-real-0.1.4.log](../artifacts/qq-real-0.1.4.log) | 指定真实 QQ 新通知到唯一任务通过 | QQ 9.3.60 / P780 API 30，真实通知自动导入恰好一项，截止 2026-10-04 18:00 正确；云未调用；任务已通过正常 UI 删除、QQ 消息未删 |
| [qq-calendar-live-0.1.4.log](../artifacts/qq-calendar-live-0.1.4.log) | `verify_requested_calendar` PASS，code -1 | 仅核验指定任务和标记：真实 Calendar 标题/截止一致、独立本地日历归属及单条提前 15 分钟提醒正确；只读，无实际响铃等待 |
| [qq-real-0.1.4.log](../artifacts/qq-real-0.1.4.log) · 浮层诊断 | 入口/卡片存在，正文捕获失败 | 真实正文在节点深度 24，超过旧 MAX_DEPTH 20；不能因通知链路通过而计浮层正文成功。后续 0.1.5 补齐深度及非重要节点两项条件，最终正文读取通过，见上表 |
| [daily-morning-0.1.4.log](../artifacts/daily-morning-0.1.4.log) | 默认 08:00 事后回查确认送达 | 0.1.4 最后安装时间 01:23:48；12:22 只读活动通知快照显示 daily:morning 创建于 08:00:01.661，标题、本地规则标签及 PRIVATE 正确；无广播/改时钟/改小时。未比较完整任务正文、未连续观察整夜/Doze；21:00 仍待验 |

QQ 首次消息已在客户端界面可见，但没有系统通知/自动导入；当时 Android 总开关与普通消息频道已开。随后允许 QQ 客户端内系统消息通知和正文预览，用户重发后成功，不能断言单一变量是原因，首次无系统通知也不归因于解析器。`artifacts/qq-settings-recovery.json` 已记录四项设置恢复关闭、`restore_required=false`；测试任务已正常 UI 删除，QQ 消息未删。12:22 锁屏阻塞属于较早阶段，后续已解锁完成本次验证；不记录群号、群名、成员、测试原文或私人聊天/锁屏截图。

### 0.1.3 历史回归基线

| 证据 | 实际结果 | 验证范围 |
| --- | --- | --- |
| [device-0.1.3.log](../artifacts/device-0.1.3.log) · `platform_status` / `core` | 两阶段 PASS，code -1 | P780 API 30 当前已解锁、亮屏、通知/日历条件齐全；任务入库、去重、真实本地日历归属/标题/时间、提前提醒、改期、完成恢复及删除复跑通过 |
| 同日志 · `reminder_snapshot` | PASS，code -1 | 独立 TaskStore 实例的完成/删除与恢复/派发竞争，不遗留 PendingIntent、通知或已提醒标记；旧截止无通知、新截止由真实 AlarmManager 提醒，通知标题/标记/Calendar 时间均为新值；仅清理本轮 UUID |
| 同日志 · `reminder_lifecycle` | PASS，code -1 | 普通去重保持、完成取消与清标记、同截止恢复后真实闹钟；早晚两条实际 PendingIntent 打开正确计划，原通知与合成任务清理恢复 |
| [notification-settings-0.1.3.log](../artifacts/notification-settings-0.1.3.log)、[设备端输出](../artifacts/notification-settings-0.1.3-output.log) | RESULT PASS，code -1 | 实际 Settings 总开关关闭后 canNotify=false、失败不记已提醒；恢复原开关后仅同一 MainActivity.onResume 重排，再由真实 AlarmManager 送达，定向清理；没有写 AppOp |
| [phone-0.1.3-install.log](../artifacts/phone-0.1.3-install.log)、[服务状态](../artifacts/phone-0.1.3-services.log) | 安装 Success，实际 versionName 0.1.3 / code 4 | 原通知监听/无障碍授权保留、无障碍 Bound、NLS connected、自动导入开启、云双开关关闭；这些状态不代表真实 QQ/微信新消息已经验证 |

`reminder_lifecycle` 自身仍输出通知重新授权 `NOT TESTED`，因为该阶段不切系统权限；上表独立 Settings 检查才是这一路径的证明。该轮未覆盖真实 QQ/微信及真实云服务；后续 0.1.4 的 QQ 指定通知结果另列。旧版完整 UI、浮层、Doze 与重启证据也不自动转记为 0.1.3 复跑。

### 0.1.1 本轮新增验证

| 证据 | 实际结果 | 验证范围 |
| --- | --- | --- |
| [device-extended.log](../artifacts/device-extended.log) · `reminder_lifecycle` | PASS，instrumentation code -1 | 合成首条真实通知；普通重排保留已提醒去重；完成取消通知并清除标记；恢复相同未来截止时间后等待真实 AlarmManager 再提醒；从设置页执行两条实际 PendingIntent，分别打开早间计划与晚间复盘 |
| [device-ui-v3.log](../artifacts/device-ui-v3.log) · 最终 `ui` | 0.1.1 / schema 3 全流程 PASS，instrumentation code -1 | 实际 UI 增删改、完成/恢复、ACTION_SEND 提取、ACTION_PROCESS_TEXT 无日期预览/本地保存且不创建日历事件，以及分享进入沟通、本地分析和复制一致；未调用云模型。先前 `device-extended.log` 的 UI 结果保留为基线 |
| [calendar-permissions-v3.log](../artifacts/calendar-permissions-v3.log) | 0.1.1 / schema 3 复跑全部 PASS | 实际撤销两项日历权限；本地删除及新任务保存仍可用；旧事件进入补偿队列；恢复原有权限后删除遗留事件、清队列并补同步新任务；仅清理本轮合成任务。先前 [calendar-permissions-device.log](../artifacts/calendar-permissions-device.log) 保留为基线 |
| [overlay-device.log](../artifacts/overlay-device.log) · fixture-target | PASS：65 assertions，code -1 | 合成聊天入口/展开、本地标注、草稿与专门构造的非 editable password 节点排除、消息变化后卡片片段固定、复制一致、收起重开、新片段、650ms 拖动不关闭及离页清理 |
| [notification-batch-device.log](../artifacts/notification-batch-device.log) | 全部 PASS，共 4 项任务 | Inbox 两条独立任务；MessagingStyle 同文、相隔一天消息时间分别得到正确截止日；两类重复更新确经处理但任务/日历/截止时间不变；四项真实 Calendar Provider 核验并定向清理 |
| [device-import-deletion.log](../artifacts/device-import-deletion.log) · `import_deletion` / `core` | 两阶段 PASS，code -1 | 隔离数据库 schema 2→3 无损迁移、严格来源标记、删除后持久抑制、编辑保留原导入指纹、同文新截止可导入、人工重新导入和定向清理；当前版本的入库/日历/提醒行与删除核心检查复跑通过 |
| [notification-batch-v3-rebound.log](../artifacts/notification-batch-v3-rebound.log) | 0.1.1 / schema 3 复跑全部 PASS，共 4 项任务 | 重新连接本应用已授权的通知监听后，Inbox/MessagingStyle 四任务、各消息截止时间、重复更新、真实日历核验及清理均再次通过 |

该轮提醒生命周期检查明确输出系统通知重新授权 `NOT TESTED`，仅代表当次范围；后续 0.1.2 在真实 Settings 总开关上的恢复已通过，见下表。该生命周期检查也没有等待实际配置时刻；后续真实 00:00 的送达证据另列。以上通知、聊天和模型场景均不能替代真实 QQ/微信或真实云服务验证。

新版外部批量检查的首次运行保留在 [notification-batch-v3.log](../artifacts/notification-batch-v3.log)：等待 Inbox 两项任务超时。排查时 fixture 通知实际存在，但 instrumentation 后本应用通知监听回调停滞；仅重新连接原已授权的本应用监听服务后，复跑通过。此处记录的是测试过程后的服务重连条件，未归因为生产导入逻辑错误，也不证明所有后台状态都能自动恢复。该重连与“重新允许应用发布通知”是不同权限和路径；后者后续通过实际 Settings 总开关单独验证。

### 2026-10-03：后台与 Android 15 补充验证

下表多数来自 0.1.1 验收构建；0.1.2 的平台状态与常规广播通知生成单独标明。真实手机与项目专用模拟器的结论分别记录，详细条件见 [后台验证记录](background-validation.md)。

| 证据 | 实际结果 | 证明范围 |
| --- | --- | --- |
| [doze-device.log](../artifacts/doze-device.log) | P780 / API 30 PASS | 屏幕保持开启，实际确认强制 deep IDLE 前尚无本 UUID 通知，在该状态内出现真实提醒；随后 unforce 恢复 ACTIVE 并定向清理。不证明自然长时间省电。 |
| [daily-clock-device.log](../artifacts/daily-clock-device.log) | P780 / API 30 PASS，code -1 | 真实 2026-10-03 00:00，临时将两类计划设置为该时刻；未修改系统时钟、未直接广播。实际收到两类通知，标题、时间及本机计划内容一致，恢复原默认 08:00／21:00。 |
| [device-api35.log](../artifacts/device-api35.log) | 项目专用 API 35 模拟器 core / ui / model 均 PASS，model 64 assertions | Android 15 上日历存储、完整任务与分享 UI、本地沟通和模型内存契约。未使用真实客户端或联网模型；不外推真机厂商省电行为。 |
| [overlay-api35.log](../artifacts/overlay-api35.log) | API 35 模拟器 fixture-target PASS：65 assertions，code -1 | 合成浮层入口/展开、草稿及 password 排除、片段固定、复制、收起重开、拖动与离页清理；不代表真实客户端或锁屏场景。 |
| [screen-api35.log](../artifacts/screen-api35.log) | API 35 模拟器 PASS：22 assertions，code -1 | 无安全锁设备实际关屏，WindowManager 中浮层移除；唤醒时已未锁定，浮层恢复并清理。没有调用 `requestDismissKeyguard`，不能声称解除锁定回调、安全锁或重启已验证。 |
| [platform-api35.log](../artifacts/platform-api35.log) | 0.1.2 / code 3 平台预检 PASS | 采集时 notifications/calendar=true、exact_alarms=false、secure_lock=false、user_unlocked=true。是该次状态快照，不证明精确提醒送达。 |
| [device-api35-daily.log](../artifacts/device-api35-daily.log) | 0.1.2 / code 3 `daily` PASS，code -1 | 同步修复后的两类广播通知常规生成；没有等待真实配置整点，不覆盖全部并发交错。 |
| [reboot-emulator.log](../artifacts/reboot-emulator.log) | 0.1.2 / API 35 新建模拟器真实重启 PASS | 测试前已授予精确闹钟权限且无安全锁；boot_id 变化、boot_completed=1、RUNNING_UNLOCKED；未启动 MainActivity 或任何重启后 instrumentation 就出现本 UUID 真实提醒，随后核对持久任务与日历并清理。恢复记录 status=passed、recovery_required=false。 |
| [phone-0.1.2-install.log](../artifacts/phone-0.1.2-install.log) | USB P780 安装 0.1.2 / code 3 成功 | 原两类服务重连、无障碍 Bound，原小时 08:00/21:00 恢复、云双开关仍关闭；安全锁未修改、未尝试解锁。不表示全部旧版测试已在新包重跑。 |
| [notification-permissions-device-diagnostic.log](../artifacts/notification-permissions-device-diagnostic.log) | 历史 FAIL，code 0；状态已恢复、测试 UUID 已清理 | AppOp 方案未让 API 30 的 canNotify 变为 false，未进入恢复验证；保留失败，不与后续实际 Settings 测试混同。 |
| [notification-permissions-settings-device.log](../artifacts/notification-permissions-settings-device.log)、[设备端输出](../artifacts/notification-permissions-settings-device-output.log) | 0.1.2 / P780 API 30 实际 Settings 总开关恢复 PASS，code -1 | 关闭经截图确认的总开关，实际 canNotify=false、失败不记已提醒；恢复后仅同一个 MainActivity.onResume 重排，再收到真实未来到期通知；本 UUID 定向清理，总开关恢复原开启状态。没有写 AppOp。 |

模拟器重启检查已完整通过，范围仅为本轮新建 AVD；`platform-api35.log` 的 exact_alarms=false 是更早的状态快照，重启测试前已授予并实查精确闹钟权限为 true。P780 先前自动安全锁屏曾阻塞设置检查，后续已解锁并完成真实通知总开关验证；没有修改或绕过安全锁，也没有执行该真机重启。

收尾已恢复新 AVD 的精确闹钟原 default 模式，[platform-api35-restored.log](../artifacts/platform-api35-restored.log) 实查 exact_alarms=false；模拟器已正常关闭，AVD 文件保留。权限恢复后的快照不能反向解释为测试运行时未授予权限。

### 0.1.0 已有运行基线

| 证据 | 实际结果 | 验证范围 |
| --- | --- | --- |
| [device-final.log](../artifacts/device-final.log) · `core` | PASS | 日期解析入库、重复文本去重、独立本地日历归属、标题、dtstart、单条提前 15 分钟提醒、同事件改期、完成取消/恢复提醒和删除 |
| 同日志 · `alarm` | PASS | 约 10 秒后由 AlarmManager 触发 Receiver，查询到真实系统提醒通知 |
| 同日志 · `daily` | PASS | 直接触发早/晚 Receiver 后，查询到两类系统通知；未等待实际早/晚配置时间 |
| 同日志 · `model` | PASS：64 assertions | 请求/认证/响应/错误/脱敏/开关/取消/线程及实时模式双开关/配置门槛的内存 HTTPS 契约；未联网、未读真实模型配置 |
| 同日志 · `ui` | PASS | 实际 UI 新建/标题填写/默认日期确认/保存、编辑标题、完成/恢复、二次确认删除、ACTION_SEND 进入预览与保存；任务和对应日历核对通过，仅清理本轮合成任务 |
| [notification-final.log](../artifacts/notification-final.log) | 全部 PASS；处理通知增加 3，导入任务增加 1 | 外部 fixture 通知 → 监听 → 单任务；重复通知确已处理但未新增；闲聊反例确已处理且无任务；真实 Calendar Provider 事件存在、未删除且时间一致；清理 1 个本次测试任务 |
| [首页](../artifacts/phone-home.png)、[设置](../artifacts/phone-settings.png) | 已检视 | 首页与设置正常呈现；设置截图显示通知读取、日历、提醒和自动提取已开启；不是全部 UI 点击回归 |
| [浮动入口](../artifacts/phone-chat-badge.png)、[展开卡片](../artifacts/phone-chat-overlay.png) | 已检视 | 合成聊天页上的入口显示、卡片展开及“本地规则参考（非 AI，未上传）”；不证明真实 QQ/微信节点、拖动或复制操作 |
| [拖动前](../artifacts/phone-chat-before-drag.png)、[修复后拖动](../artifacts/phone-chat-drag-fixed.png) | 真机复测通过，截图已检视 | 650ms 拖动操作从 (600,285) 到 (390,420)，入口位置改变且 `chat_enabled=true`，没有再误触关闭；仅覆盖 fixture 场景 |
| [最终 fixture 入口](../artifacts/phone-final-badge.png)、[返回首页](../artifacts/phone-final-main.png) | 已检视，离页清理通过 | 从 fixture 进入主应用并等待 2 秒，浮层消失；首页为 0 项待办。锁屏清理未测试 |
| [reopen-device.log](../artifacts/reopen-device.log) | PASS | 创建合成任务 → 强停 → 重新打开 MainActivity → 发现本包、本次任务 UUID 的活动提醒 → 仅清理本次任务；不证明强停期间、手机重启或 Doze 提醒 |

上述基线完成了浮层拖动、fixture 离页清理、UI 任务、分享、实时云模式契约及强停后重开提醒的对应检查。此设备强停会将系统无障碍服务设置置空并禁用，因此聊天无障碍并未自动恢复；测试后需检查授权和连接并恢复此前设置。后续另有短时强制 Doze、真实 00:00 配置时刻及实际 Settings 通知总开关恢复证据；手机重启、锁屏浮层清理、默认 21:00 和自然长期省电仍未因此验证；默认 08:00 另有 0.1.4 只读事后送达证据，真实云服务和真实聊天页面自动请求亦未验证。相同场景已有本轮扩展日志时，以本轮证据为准；没有重跑的基线不扩大证明范围。

本轮测试结束后已重新启用此前授权的无障碍服务，确认 Bound services 包含本服务、Crashed services 为空，[恢复后的 fixture 入口](../artifacts/phone-post-reopen-badge.png) 再次显示。未发现本应用 AndroidRuntime 崩溃记录。这是测试后的主动恢复，不是强停后辅助服务自动恢复的证据。

## 需求对应与验收门槛

| 编号 | 需求与当前实现 | 当前证据 / 状态 | 通过所需运行证据 |
| --- | --- | --- | --- |
| A01 | App 安装、启动和四个页面；不依赖持续 USB 连接 | P780 安装运行；本轮任务 UI、分享进入沟通分析与复制通过；强停重开提醒有基线证据 | 断开电脑后的独立操作；更多进程/后台生命周期 |
| A02 | 手动创建、编辑、完成、恢复、删除任务 | `core` 与 `ui` 通过，编辑保持任务 ID 且日历同步；强停重开仍找到测试任务并提醒 | 手机重启后数据；更多边界日期表单操作 |
| A03 | 中文任务/截止日期提取、多任务、无日期待确认 | 核心断言通过；ACTION_SEND 预览/保存与本轮 PROCESS_TEXT 无日期待确认、本地保存且不写日历通过 | 默认时刻在预览/详情披露；直接粘贴入口边界 |
| A04 | 自动读取真实 QQ 群通知，无需扫码 | **0.1.4 / QQ 9.3.60 / P780：一条指定真实新通知 → 唯一任务 → 真实 Calendar 已通过**；期限及 15 分钟提醒行正确，设置/任务已恢复清理 | 更多通知样式、前后台/群免打扰/正文隐藏条件和客户端版本；本任务未等实际响铃，不扩大本次成功范围 |
| A05 | 自动读取真实微信群通知，无需扫码 | `MessageListener` 白名单实现；**真实微信待验证** | 真实微信新群消息到任务证据；若设备未装微信或未登录，记录外部条件不足，不写通过 |
| A06 | 系统通知接入管线 | 外部 `test-notification-device.py` 合成通知链路通过，真实 Provider 核对通过 | 已完成该合成来源范围；真实客户端另见 A04/A05 |
| A07 | 通知分组、多条消息及去重 | 本轮 Inbox 两任务、MessagingStyle 跨日同文两截止日、重复更新稳定及四项 Provider 实查通过；0.1.1/schema 3 在测试后重连监听再复跑通过 | 合成通知样式范围已验证；真实客户端分组/摘要及长期服务连接仍需分别观察 |
| A08 | 不保存无关通知、可关闭自动提取 | 闲聊反例处理增加且无新增任务通过；包名白名单/开关待动态验证 | 无关应用不增任务；关闭开关后不增任务；正文和密钥不出现在应用日志 |
| A09 | 写入系统日历并设置提醒 | `core` 基线及本轮 schema 3 复跑实查独立日历归属、标题、dtstart 和提前 15 分钟提醒；恢复日历权限后补同步通过 | 更换日历应用/机型后的可见性 |
| A10 | 修改、完成、删除与日历同步 | 0.1.3 core 及 reminder_snapshot 实查改期后最新日历时间、完成/删除竞争清理通过；已有 UI 改标题/删除及实际日历撤权恢复补偿通过 | 其余日历厂商与长期重试场景 |
| A11 | 截止倒计时与 App 闹钟提醒 | 0.1.3 生命周期/竞争回归通过：完成恢复、旧截止不提醒/新截止真实提醒、完成删除无遗留；实际总开关恢复后由同一 onResume 重排并真实到期通过；旧版短时强制 deep IDLE 证据保留 | 倒计时边界、任务通知点击定位；自然长时 Doze；其他系统/机型通知授权行为 |
| A12 | 早间清单与紧急程度排序 | 核心规则及正确计划 PendingIntent 通过；旧版真实 00:00 标题/正文一致；0.1.4 默认 08:00:01.661 送达已事后回查，标题/本地规则标签/PRIVATE 正确 | 默认 08:00 完整任务正文未比对；未连续观察整夜或 Doze，不外推自然长期后台 |
| A13 | 晚间完成复盘与明日计划 | 核心规则、实际 PendingIntent 打开正确复盘通过；P780 将晚间配置为真实 00:00 后收到通知，时间与本机复盘正文一致 | 默认 21:00 的独立等待及更多完成日期 UI 边界 |
| A14 | 调整早晚时间和权限状态 | 日历撤权/恢复、真实 00:00 后恢复原小时及 0.1.2 常规广播生成通过；0.1.3/API 30 实际 Settings 总开关关闭/恢复复跑通过，历史 AppOp 诊断失败另存 | 更多并发交错边界；Android 13+ 运行时通知权限及其他机型，不能由本次 API 30 总开关外推 |
| A15 | 手机重启、升级、改时区后的提醒恢复 | 0.1.2 / API 35 新建模拟器真实重启后，未手动启动应用就收到本 UUID 通知，任务/日历持久性及清理通过；P780 有安全锁，未重启 | 有安全锁真机及更多厂商；升级、改时区分别核查。AVD 测试前已授予精确闹钟权限，不外推默认授权状态 |
| A16 | 系统分享/选中文字进入任务或分析 | 本轮 ACTION_SEND 提取/保存、分享进沟通/本地分析/复制、ACTION_PROCESS_TEXT 无日期预览与本地保存均通过 | 不同来源应用实际分享或选中文字菜单的可用性 |
| A17 | 应用内沟通参考，不断言真实意图 | 14 条规则断言通过；本轮主应用分享进沟通、本地分析及复制一致通过；fixture 卡片复制一致通过 | 真实用户文字质量与意图判断不能由合成样例保证 |
| A18 | QQ/微信当前聊天页面浮层 | **0.1.5 QQ 9.3.60 指定文字聊天入口/时限/卡片/正文通过**；fixture 72 条含深层非重要正文及草稿子树/密码排除通过 | 真实 QQ 草稿/密码/复制未单独操作；真实微信、更多客户端版本与页面类型 |
| A19 | 浮层生命周期及分析内容一致 | 0.1.5 fixture 72 条的固定/重开/复制/拖动/离页清理通过；真实 QQ 返回“今天”浮层消失；历史 API 35 无安全锁关屏/唤醒 22 条通过 | 真实安全锁及 requestDismissKeyguard 回调分支、更多真实客户端页面、云结果身份一致、长期后台；强停后重新授权/连接 |
| A20 | 可选真实云模型分析 | 手动与可选实时模式已实现；地址测试通过；**真实服务待验证** | 用户自行配置有效服务/模型/密钥后成功返回；无正文/密钥日志；服务拒绝或断网可明确提示 |
| A21 | 云请求协议、错误、限额与取消 | API 30 真机及 API 35 模拟器 `model` 各 64 条内存 HTTPS 契约通过，含实时双开关与配置门槛 | 真实 TLS、鉴权、网络取消仍需另验，不能称已连通真实模型 |
| A22 | 隐私范围与本地优先 | 模型契约开关/配置门槛/脱敏/取消、闲聊通知不保存通过；本轮 fixture 草稿/password 排除、本地分析与复制通过 | 真实页面默认/手动模式无自动请求；实时上传范围与关闭取消；无关包名与后台生命周期 |
| A23 | Android 版本与长期后台兼容 | P780 API 30 的上述范围及 API 35 模拟器 core/ui/model/overlay/screen 通过；API 30 有短时强制 Doze，0.1.2 API 35 新 AVD 有真实重启证据 | API 26、31、33、API 35 真机与不同厂商须另验；自然长期省电与安全锁真机重启不由本轮模拟器外推 |
| A24 | 可选实时云建议与请求节流 | 双开关默认关闭及配置门槛的真机契约通过；0.1.3 节流 23 条本地检查通过，含旧卡片手动分析后当前请求恢复 | 真实可见片段自动上传、结果就绪提示、卡片不被替换及手动优先取消 |
| A25 | 强停后重新打开恢复本地任务和提醒 | 外部 reopen 脚本通过，确认本包本次 UUID 的真实活动提醒并清理 | 仅此强停重开路径已证实；另有上述短时强制 Doze 证据，手机重启仍未验；不代表无障碍服务自动恢复 |
| A26 | 删除已导入任务后抑制重复通知重新导入 | `import_deletion` 真机 PASS：隔离 schema 2→3 迁移、删除后持久抑制、编辑保留原指纹、同文新截止/人工重导可保存、定向清理不留新抑制记录 | 更广的历史数据库与真实客户端重复通知场景 |

## 调试检查执行说明

安装 debug 主应用与 fixture，开启通知读取和日历权限，确保主应用可以发布通知。Android 13+ 同时给 fixture 通知权限；精确提醒的权限和系统调度影响应记录在结果中。执行命令可见 [README](../README.md#测试)。

- `phase verify_requested_calendar`：只读查询明确指定的 `task_id` 与至少 8 字符的唯一 `marker`；要求真实 QQ/微信自动导入来源，核对同一任务的系统事件标题、截止时间、独立本地日历及单条 15 分钟提醒。不扫描其他任务、不修改或删除任务；0.1.4 已对指定真实 QQ 导入任务正向执行 PASS/code -1，核验不代表提醒实际响铃。
- `phase core`：真实 SQLite、Calendar Provider、完成/恢复、删除；不会代替 UI 操作测试或跨进程持久性测试。
- `phase ui`：实际点击任务表单、填写标题、保存、编辑、完成/恢复、二次确认删除及 ACTION_SEND 提取；也检查 PROCESS_TEXT 无日期任务不写日历、分享进入沟通/本地分析/复制一致。只清理本轮 UUID 任务，复制检查在内存保留并恢复原剪贴板。
- `phase reminder_snapshot`：跨 TaskStore 实例完成/删除与恢复/通知派发竞争，检查无遗留 PendingIntent/通知/标记；实际等待旧截止无提醒、新截止触发真实闹钟，并核对最新日历；只清理本轮 UUID。
- `phase reminder_lifecycle`：合成首条提醒、普通去重、完成取消/恢复后真实到期、早晚通知实际 PendingIntent 打开正确计划；清理本轮任务并恢复原早晚通知，不修改系统通知权限。
- `phase import_deletion`：隔离数据库迁移和导入删除抑制检查；只使用本轮合成数据，核对原指纹、新截止与人工重新导入边界，并定向清理。
- `python3 scripts/test-notification-device.py -s SERIAL`：从主应用进程外发送独立 fixture 通知，先完成接收/去重/闲聊反例断言，再用 `verify_calendar` 与 `cleanup` 对本次任务 ID 核验和清理。旧的通知 instrumentation 会暂停通知监听，不能继续用它判断接入是否正常。
- `python3 scripts/test-notification-batch-device.py -s SERIAL`：外部 fixture 发送 Inbox 与 MessagingStyle，核对多任务、各消息时间与重复更新，实查四项 Calendar Provider 事件并清理。
- `python3 scripts/test-calendar-permissions-device.py -s SERIAL`：初始两项日历权限齐全才开始；实际撤权后检查本地操作和删除补偿，恢复原权限后核对补同步/清理。此操作会中断本应用进程，之后须检查此前启用的通知监听与无障碍连接。
- 浮层使用独立 fixture-target instrumentation；运行方式及保护范围见 [浮层检查说明](overlay-device-checks.md)，避免目标进程 instrumentation 暂停所测辅助服务。
- `python3 scripts/test-reopen-device.py -s SERIAL`：只以本包与本轮 task UUID 的活动通知作为成功依据，强停前后区分历史记录与活动提醒；结束清理本轮任务。此机强停会禁用无障碍，测试后应检查/重新开启；不能将提醒恢复外推为所有服务恢复。
- `phase alarm`：建立约 10 秒后的合成截止任务，等待真实 AlarmManager 触发并查询本应用通知。
- `phase daily`：直接发包内早/晚广播并查询结果通知；**不验证真实早/晚时钟调度**。
- `phase daily_clock`：在真实下个整点前 15 秒至 15 分钟运行，将两类计划暂设为该整点并实际等待，核对时间和计划正文；持久保存小时恢复记录，结束等待接收器队列完成后恢复。中断后用 `phase daily_clock_restore` 恢复设置和重排。
- `python3 scripts/test-doze-device.py -s SERIAL`：保留屏幕开启，实际确认本轮强制 deep IDLE 内的本 UUID 通知，再 unforce 和定向清理；恢复元数据与报告同名，不证明自然长时间 Doze。
- `test-notification-permissions-device.py` 保留为 API 30 AppOp 诊断；已实测失败于 `canNotify` 未变为 false。后续实际 Settings 总开关由单次持续 `phase notification_permissions` 与已观察的设置页操作配合，通过关闭/恢复、同一 Activity.onResume 重排和真实到期断言；该脚本本身不等同于设置页测试。
- `test-reboot-device.py` 需要显式设备序列号及初始已解锁、无安全锁、通知/精确闹钟/日历条件齐全；执行一次真实重启，在任何重启后 instrumentation 或 MainActivity 启动前观察本 UUID 通知，再核对数据及定向清理。当前仅新建 API 35 AVD 已通过。
- `phase model`：模型请求/响应的内存契约测试，假密钥、假连接，不访问任何真实服务。可用 `adb shell am instrument -w -e phase model cn.edu.ustc.scheduler/.DeviceChecks`。

检查使用合成数据，不要把当前设备其他私人任务、通知正文或密钥作为测试日志提交。`phase snapshot` 会输出本机任务标题等数据，只在明确需要时查看，不作为常规验收日志采集。

## 真机证据记录

执行者应填写实际观察到的结果，失败或缺少前提时保留失败/待验证状态。截图、日志与 APK 放在 `artifacts/` 等本地位置时应记录路径；仓库默认忽略这些二进制和日志，不意味着已有证据被提交。

| 项目 | 实际值 |
| --- | --- |
| 执行日期、时区 | 2026-10-02 至 2026-10-03，Asia/Shanghai；真实整点检查为 10-03 00:00，其他精确日志时间见原始记录 |
| 手机型号、Android/API、系统构建 | P780，Android 11 / API 30，`RKQ1.210715.001 release-keys` |
| 当前交付 / 构建标识 | versionName `0.1.5`、versionCode `6`、schema 3；QQ 深层正文修复及通知指引，主应用/fixture 构建与安装成功，最终 fixture 72 条及真实 QQ 指定文字浮层通过 |
| 0.1.5 交付包 | [USTC-Scheduler-0.1.5-debug.apk](../artifacts/USTC-Scheduler-0.1.5-debug.apk) SHA-256：`680bd76ceacb31ac40c6cb09f39f4ee60580337d582cdd6504dc802b48f1a110` |
| 0.1.4 构建基线 | 主应用 debug/release/lint 成功，fixture 未重建；设置入口、真实 QQ 指定通知到任务/日历通过 |
| 0.1.4 交付包 | [USTC-Scheduler-0.1.4-debug.apk](../artifacts/USTC-Scheduler-0.1.4-debug.apk) SHA-256：`2dc39a3a9c4ac2be6a85f7af7ddae66e4d82582a4a3bd6f6d103924086fdb3ce` |
| 0.1.4 USB 安装 | [phone-0.1.4-install.log](../artifacts/phone-0.1.4-install.log)：Success，实际 code 5；Bound、NLS connected、自动导入开启、云双开关关闭、早晚 08/21 |
| 0.1.3 交付包 | [USTC-Scheduler-0.1.3-debug.apk](../artifacts/USTC-Scheduler-0.1.3-debug.apk) SHA-256：`86e9e91f318cab998d3cf7181648154a61bcc635bec22370f6fd6f099d62d3d9` |
| 0.1.3 USB 安装 | [phone-0.1.3-install.log](../artifacts/phone-0.1.3-install.log)：Success，实际 0.1.3/code 4；服务状态确认原授权保留、无障碍 Bound、NLS connected、自动导入开启、云双开关关闭 |
| USB 手机安装基线 | `artifacts/phone-0.1.2-install.log` 确认 0.1.2/code 3；当次原服务连接、08/21 时刻和云双开关关闭状态恢复，未解锁或修改安全锁；后续已解锁并完成 Settings 总开关验证 |
| 0.1.2 交付包 | [USTC-Scheduler-0.1.2-debug.apk](../artifacts/USTC-Scheduler-0.1.2-debug.apk) SHA-256：`7d51d8ec1178f4f56c263e8e39a2445c66b770a4e1d71f38b9fbf3ec9f2d32e0` |
| 0.1.1 构建基线 | versionCode `2`、schema 3；`artifacts/build-0.1.1.log` 构建成功，debug/release 与 fixture debug 产物已生成 |
| 0.1.1 交付包校验 | [USTC-Scheduler-0.1.1-debug.apk](../artifacts/USTC-Scheduler-0.1.1-debug.apk) SHA-256：`382aa19480c8c5c2718223f9791953ebe0847bbc6837bb9b596bf13209d82720` |
| 0.1.0 包基线 | versionName `0.1.0`、versionCode `1`，debug；原交付包 `artifacts/USTC-Scheduler-0.1.0-debug.apk` SHA-256：`95b9c41c1bc82976cf6d77d137432b5d5e2ab6a3d1ec3fd34b7f38c63270ca12`；不能将该 hash 用于 0.1.1 |
| QQ / 微信版本、登录与通知前提 | QQ `9.3.60` 一条指定真实通知链路通过；微信 `8.0.79` 登录/真实消息待验。QQ Android 总开关/普通消息、客户端系统通知/正文预览已恢复关闭，恢复记录为 false |
| 日历、通知读取、通知显示、精确闹钟、无障碍权限 | 设置截图显示前三项及自动提取开启；fixture 浮层证明当时无障碍服务工作；API 30 无 Android 12+ 精确闹钟特殊授权流程 |
| APK 构建与静态检查 | `artifacts/build-0.1.5.log` 主应用 debug/release、fixture debug、lint 成功，0 errors / 18 warnings；0.1.4 同计数主应用构建保留（当次 fixture 未重建）；0.1.3 同计数构建保留；0.1.2 同计数构建保留；0.1.1 构建及当次 0 errors / 17 warnings 保留为历史证据；`build-final.log` 为 0.1.0 基线 |
| 首版设备检查基线 | `artifacts/device-final.log` 五个阶段均 PASS；model 为 64 条内存契约，不联网 |
| 0.1.3 提醒回归 | `artifacts/device-0.1.3.log` 的 core、reminder_snapshot、reminder_lifecycle 与 platform_status 均 PASS/code -1；跨实例竞争、旧/新截止真实闹钟及最新日历通过 |
| 本轮提醒与扩展 UI | `artifacts/device-extended.log` 的提醒及早期扩展 UI 均 PASS/code -1；最终 schema 3 的完整 UI 复跑为 `artifacts/device-ui-v3.log`，PASS/code -1；当次系统通知重新授权为 NOT TESTED，后续独立 Settings 验证已通过 |
| 本轮日历撤权/恢复 | 最终 schema 3 的 `artifacts/calendar-permissions-v3.log` 实际撤权、本地保存/删除补偿、恢复补同步及清理均 PASS；`calendar-permissions-device.log` 保留为早期基线 |
| 外部通知检查 | 基线 `notification-final.log` 单任务链路 PASS；本轮 `notification-batch-device.log` 批量 PASS；0.1.1/schema 3 的 `notification-batch-v3-rebound.log` 四任务复跑 PASS，均为 synthetic fixture |
| 通知监听重连条件 | `notification-batch-v3.log` 首次超时保留；instrumentation 后监听回调停滞，重新连接本应用原已授权的监听后复跑通过，不称无条件后台可达 |
| 本轮浮层检查 | `overlay-0.1.5.log` 最终 fixture 72 assertions PASS/code -1；`qq-chat-live-0.1.5.log` 真实 QQ 指定文字片段通过、原授权/服务状态保留、云关闭；历史 65 条日志不重标版本 |
| schema 3 删除导入抑制 | `artifacts/device-import-deletion.log` 中 `import_deletion` 与 `core` 均 PASS/code -1；隔离迁移、持久抑制、指纹/新截止/人工重导边界已验证 |
| 强停重开提醒 | `artifacts/reopen-device.log` PASS；仅本包本轮 UUID 活动提醒；本机无障碍在强停后需恢复授权/连接 |
| 短时强制 Doze | `artifacts/doze-device.log` PASS；P780 本轮强制 deep IDLE 中收到真实通知，已 unforce 恢复 ACTIVE 并清理 |
| 真实配置时刻 | `artifacts/daily-clock-device.log` PASS/code -1；真实 00:00 两类时间/正文一致并恢复原设置；`daily-morning-0.1.4.log` 另于 12:22 事后确认默认早间 08:00:01.661 已送达，未比较完整任务正文或连续监测整夜 |
| API 35 模拟器 | `artifacts/device-api35.log` core/ui/model PASS、model 64 条；`artifacts/overlay-api35.log` 65 条 PASS；均为 0.1.1 验收构建，不是真实 QQ/微信或模型服务 |
| API 35 screen / 重启 | `screen-api35.log` 无安全锁关屏/唤醒 22 条 PASS；`reboot-emulator.log` 0.1.2 在已授予精确闹钟的新 AVD 真实重启后先收到通知，再核对数据/清理，PASS；JSON 无待恢复事项 |
| UI 与浮层截图 | 首页、设置、浮层入口、卡片及 `phone-chat-before-drag.png` / `phone-chat-drag-fixed.png` 已检视，位于 `artifacts/`；UI 增删改/完成恢复/分享日志通过；拖动后开关仍开启 |
| 真实 QQ/微信消息记录 | 0.1.4 QQ 指定新通知唯一导入、期限及 Calendar/15 分钟提醒行验证通过；任务正常 UI 删除、设置恢复、QQ 消息未删。真实微信仍待验证 |
| 真实模型服务请求 | 待填；无配置时保持未验证 |
| API 30 系统通知总开关 | `notification-settings-0.1.3.log` 最终 RESULT PASS、`notification-settings-0.1.3-output.log` code -1；新版实际 Settings 关闭/恢复、同一 Activity.onResume 重排及真实未来提醒通过，原总开关及本 UUID 已恢复清理；0.1.2 首次通过及历史 AppOp 失败均保留 |
| 仍未验证 | 自然长期 Doze、P780 安全锁浮层清理与重启、升级/改时区、默认 21:00；默认 08:00 的完整正文及整夜连续观察；不由短时强制 idle、无安全锁 AVD 重启、真实 00:00 或日历重新授权外推 |

## 原计划与当前能力的差异

原计划中的“消息自动进表”目前只覆盖系统实际交付且可解析的通知；“AI 实时分析”已实现默认关闭、需双开关与完整配置的当前可见片段自动云分析，同时保留本地规则和手动云分析。实时云模式的实际上传与真实服务效果尚未验证。没有完整历史抓取、无输入的意图推断、自动发送回复、语音/图片理解、云同步或自动完成状态识别。

这些边界不能用通过较小测试来消除。交付演示可说明已实现的链路，全面验收仍应逐项补上真实通知、真实客户端、真实服务和后台生命周期证据。
