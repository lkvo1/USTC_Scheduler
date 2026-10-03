# 开发记录

## 2026-10-02：0.1.0 原生安卓首版基线

依据 `plan.md` 与比赛海报启动实现。使用 AI 辅助拆分界面、中文日期规则、通知/日历/提醒与聊天辅助四部分，并在同一份接口约定上并行开发、交叉审查。

构建：Java 17 语言级别、Gradle 8.11.1、AGP 8.9.2、Android SDK 35。Gradle Wrapper 固定官方发行包 SHA-256。App 最低 API 26；实际测试设备是 P780 / Android 11 / API 30，其他系统版本没有因此被证明兼容。

实现：四页中文界面、SQLite 持久化、QQ/微信通知白名单、中文截止日期提取、重复通知去重、独立本地日历与提前提醒、完成状态与每日复盘、系统分享入口、当前可见聊天片段浮层、本地规则与可配置 HTTPS 模型接口。云服务与实时云建议为两个独立开关，默认均关闭；只开云服务时手动点击上传，同时启用实时建议及完整配置后可自动分析当前白名单聊天的可见文字。

已执行的测试记录在 `docs/acceptance.md`；原始手机输出位于本地 `artifacts/`。测试使用合成数据，避免将个人群聊内容纳入测试日志。

调试中解决了以下实际问题：

- 首轮静态检查发现低版本导航栏样式与广播注册问题，分别增加资源版本隔离和签名权限保护。
- 日历授权后自动补同步；删除时权限不足保留待清理记录，恢复权限后重试。
- 云请求和本地写入分开执行；草稿变化、关闭功能及退出页面时取消或丢弃旧云结果。
- 合成通知的外部发送已完成真实通知监听到日历验证。目标进程内 instrumentation 会打断 NotificationListener，因此改用电脑端脚本发通知，最后单独核对 Calendar Provider。
- 真机发现浮层拖动误触长按关闭，已改为统一手势识别。650ms 拖动从 (600,285) 到 (390,420) 后浮层移动、`chat_enabled` 保持 true；已核对 `phone-chat-before-drag.png` 与 `phone-chat-drag-fixed.png`，fixture 场景复测通过。

补充验证及最终复跑已记录在 `artifacts/device-final.log`（早期记录保留在 `device-latest.log`）：日历测试实际查询独立本地日历归属、标题和 dtstart，检查单条提前 15 分钟提醒、同事件改期、完成取消及恢复提醒和删除。UI 回归通过实际界面新建、填写标题、确认默认时间、保存、编辑标题、完成/恢复、二次确认删除，以及 ACTION_SEND 进入提取预览后保存；同步核对 SQLite 和真实 Calendar Provider，只清理本轮合成记录。最终外部通知检查也通过，见 `artifacts/notification-final.log`，三条合成通知只导入一项任务并完成真实日历核验与清理。

实时云建议等待文字稳定 3 秒，自动请求至少间隔 30 秒，同一当前片段不重复上传。请求在创建和提交前核验开关；文字变化、离页、锁屏或配置变化会取消旧自动请求，过期结果不覆盖新片段，手动请求优先，已展开卡片保持原片段。该策略的纯 Java 测试已执行通过；包含新增实时双开关及配置门槛的模型假 HTTPS 契约也已最终复跑通过。测试全程使用假连接与合成配置，不证明真实模型服务、真实客户端自动上传或完整后台生命周期。

首版最终构建日志 `artifacts/build-final.log` 通过，lint 为 0 errors / 17 warnings，警告来自调试测试同步 preferences 与中文字符串。原交付开发包为 `artifacts/USTC-Scheduler-0.1.0-debug.apk`，与当时安装的 debug 产物 SHA-256 一致：`95b9c41c1bc82976cf6d77d137432b5d5e2ab6a3d1ec3fd34b7f38c63270ca12`。此 hash 仅属于 0.1.0，不用于下方 0.1.1。只读包元数据确认 QQ 9.3.60 与微信 8.0.79 已安装，未推断登录状态或真实消息可达性。

强行停止后重新打开的提醒恢复已实测通过，见 `artifacts/reopen-device.log`：以合成任务 UUID 建立提醒，强停后重新打开 MainActivity，核对本包、本 UUID 的活动通知并清理本轮任务。该结果不证明强停期间能提醒、手机重启恢复或 Doze 行为。此 P780 强停会使系统无障碍服务设置置空并禁用；instrumentation 也可能打断连接，因此测试后需检查并恢复既有授权/连接，不能将提醒恢复称为全部后台服务自动恢复。

最终安装版的 fixture 离页清理也已复测：`phone-final-badge.png` 有入口，转入主应用并等待 2 秒后，`phone-final-main.png` 中入口消失且首页无待办。已清理调试来源的测试遗留与 fixture 通知，未更改真实数据；锁屏清理未验。手机重启、实际早晚时间和长时省电验收仍未完成。

强停测试结束后重新启用了原有无障碍授权，确认服务处于 Bound、Crashed services 为空，`phone-post-reopen-badge.png` 再次显示 fixture 入口；未发现本应用 AndroidRuntime 崩溃记录。此次恢复属于测试后的重新启用，未将它计作无障碍自动恢复通过。

首版阶段真实 QQ/微信消息、真实模型服务以及长时间后台行为分别保留待验证；后续 QQ 实测另列，不以编译、静态测试或合成会话替代。

## 2026-10-02：0.1.1 修复与扩展真机验证

版本更新为 `versionName 0.1.1`、`versionCode 2`，数据库升级到 schema 3。[本轮构建日志](../artifacts/build-0.1.1.log) 为 `BUILD SUCCESSFUL`，主应用 debug/release 与 fixture debug 构建通过；本轮 lint 仍为 **0 errors / 17 warnings**。release 可构建不代表已完成发布签名或上架。上节首版证据保留为基线，本轮只将下列实际复跑场景提升为当前版本的运行证据，详细范围与 [后续真机验证](extended-validation.md)、[验收矩阵](acceptance.md) 对齐。

审查每日安排和提醒后修复了三个实际行为问题：已提醒任务在完成时清除旧提醒标记，恢复为待办后可针对原来的未来截止时间再次提醒，普通已提醒去重和逾期处理保持原意；应用发现系统重新允许发布通知后，重新安排未来未完成任务；早晚通知带独立 PendingIntent 和计划类型，点击打开相应计划。系统通知重新授权路径只完成实现，尚未实际切换系统权限验证。

[device-extended.log](../artifacts/device-extended.log) 的 `reminder_lifecycle` 与扩展 `ui` 均 PASS/code -1。提醒检查先用合成广播创建真实通知，验证普通重排保留去重、完成取消与清标记，再恢复相同截止时间并等待真实 AlarmManager 再提醒；随后从设置页执行两条通知的真实 PendingIntent，分别看到早间计划和晚间复盘。它没有等待真实早晚配置时刻，并明确输出系统通知重新授权 `NOT TESTED`。UI 检查复跑增删改、完成/恢复和 ACTION_SEND 提取，新增 PROCESS_TEXT 无日期预览/保存且不创建日历事件，以及分享进入沟通、本地分析和复制内容一致；未调用云模型，原剪贴板在内存保留并恢复。

[calendar-permissions-device.log](../artifacts/calendar-permissions-device.log) 完成实际日历撤权与恢复：本轮任务在撤权后可本地删除，旧事件 ID 进入持久化补偿队列；新任务仍可本地保存且保持未同步。恢复原有 READ_CALENDAR/WRITE_CALENDAR 后，实查旧事件删除、队列清空、新任务补同步成正确日历事件，最后仅清理本轮任务并恢复原权限。脚本会中断本应用进程，之后须检查此前启用的通知监听和无障碍连接；这不等同于系统通知重新授权测试。

[overlay-device.log](../artifacts/overlay-device.log) 的独立 fixture-target 检查取得 **65 条断言 PASS/code -1**：入口与展开、本地标注、草稿及专门构造的非 editable password 节点排除、消息变化时已展开片段固定、复制一致、收起重开新片段、650ms 拖动不关闭和离页清理。只使用合成聊天页，未读取真实 QQ/微信正文，也未联网。

批量通知首先在 [notification-batch-device.log](../artifacts/notification-batch-device.log) 全部通过：Inbox 两条不同任务各一份，MessagingStyle 同文按相隔一天的消息时间得到两个正确截止日；重复更新确经监听处理，任务 ID、日历 ID 和截止时间不变；四项事件都经过真实 Calendar Provider 核验后定向清理。

schema 3 增加删除已导入任务后的持久抑制，避免相同通知更新将用户刚删除的任务重新导入。[device-import-deletion.log](../artifacts/device-import-deletion.log) 的 `import_deletion`、`core` 两阶段均 PASS/code -1：隔离数据库 schema 2→3 无损迁移、严格来源标记、持久抑制、编辑仍保留原导入指纹、同文新截止仍可导入、人工重新导入和定向清理不留下新抑制记录；当前版本的存储、日历归属/时间、提前提醒行、改期、完成恢复和删除也已复跑通过。

0.1.1/schema 3 的外部批量复跑首次在 [notification-batch-v3.log](../artifacts/notification-batch-v3.log) 等待 Inbox 两任务超时。排查确认 fixture 通知存在，但 instrumentation 后通知监听回调停滞；仅重新连接本应用原已授权的通知监听服务后，[notification-batch-v3-rebound.log](../artifacts/notification-batch-v3-rebound.log) 的四项任务、消息时间、重复更新、真实日历及清理再次全部 PASS。保留首次失败及重连后日志，未将它归因为生产导入逻辑错误，也未称无条件后台通过。通知读取服务重连不代表系统重新允许发布通知的恢复路径已验证。

该轮结束时仍未实测真实 QQ/微信新消息和页面、真实云模型请求或自动分析、系统通知从禁止到重新授权、锁屏、手机重启、实际早晚时刻及长期省电。后续新增证据见下一节；合成通知、隔离数据库与内存 HTTPS 契约的通过均不扩大到其他范围。

最终 schema 3 安装版再跑 [device-ui-v3.log](../artifacts/device-ui-v3.log) 与 [calendar-permissions-v3.log](../artifacts/calendar-permissions-v3.log)，上述完整 UI 流程和实际日历权限撤回/恢复均通过。本次 debug APK 的 SHA-256 为 `382aa19480c8c5c2718223f9791953ebe0847bbc6837bb9b596bf13209d82720`，与已复制交付文件一致。

## 2026-10-03：后台、Android 15 验证与 0.1.2 修复

本阶段早期设备检查使用 0.1.1 验收构建，随后升级为 **0.1.2 / versionCode 3**，数据库保持 schema 3。[build-0.1.2.log](../artifacts/build-0.1.2.log) 的主应用 debug/release、fixture 与 lint 成功，lint 为 **0 errors / 18 warnings**，新增警告包含调试恢复记录的同步 preferences 写入。交付包为 [USTC-Scheduler-0.1.2-debug.apk](../artifacts/USTC-Scheduler-0.1.2-debug.apk)，SHA-256：`7d51d8ec1178f4f56c263e8e39a2445c66b770a4e1d71f38b9fbf3ec9f2d32e0`。上节 0.1.1 和首版 0.1.0 的交付文件及原 hash 保留为历史证据，不能替换成新版本 hash，也不能套用于新增调试检查后的其他构建。

本阶段唯一新增生产修复是将 `ReminderScheduler.scheduleDaily` 设为 `static synchronized`。用户修改早晚小时设置与接收器在发出通知后安排下一次提醒可能同时执行，原先存在旧时刻最后覆盖新时刻的竞争；现在同进程的读取小时、取消旧提醒和重新安排串行完成。0.1.2 的 [device-api35-daily.log](../artifacts/device-api35-daily.log) 证实两类广播通知常规生成通过；它没有重新等待整点，也不代表所有并发交错均已覆盖。

P780 / Android 11 的 [doze-device.log](../artifacts/doze-device.log) 已通过短时强制 Doze：屏幕保持开启，创建本轮 25 秒截止的 UUID 任务，确认进入 `force=true`、`deep=IDLE` 时尚无本轮通知，再于该状态中观察到本包本 UUID 的真实活动提醒。`finally` 已 unforce，确认回到 `force=false`、`deep=ACTIVE`，定向清理任务、日历和提醒；本地恢复元数据标记无需继续恢复。没有关屏、模拟拔电、加白名单或改安全锁，不能外推自然长时间 Doze、厂商长期省电或重启。

[daily-clock-device.log](../artifacts/daily-clock-device.log) 在 **2026-10-03 00:00（Asia/Shanghai）** 取得 PASS/code -1。临时将两类计划配置为真实 00:00，`target_epoch_ms=1790956800000`；未修改时钟、未直接广播，由真实 AlarmManager 发出两类通知，发布时间、标题、按发出日期计算的本机计划正文均核对一致。恢复原先不存在的小时键、默认 08:00/21:00 调度及原通知。调试检查增加持久恢复 journal 和接收器工作队列屏障，避免恢复时被尚未结束的接收器重排覆盖；中断后可执行 `daily_clock_restore`。该次不等于分别等待默认 08:00/21:00，也不证明长期后台可靠性；后续默认 08:00 的事后回查另见 0.1.4 记录，21:00 仍待验。

项目专用 Android 15 / API 35 模拟器的 [device-api35.log](../artifacts/device-api35.log) 中 core、完整 UI、model 三阶段均 PASS/code -1，model 为 **64 条内存 HTTPS 契约**。日历归属/时间、提前提醒行、改期、完成恢复及删除，任务表单、分享提取、PROCESS_TEXT 无日期不写日历、分享进沟通与本地分析复制均通过。独立 [overlay-api35.log](../artifacts/overlay-api35.log) 取得 **65 条断言 PASS/code -1**，覆盖合成浮层、草稿/password 排除、片段保持、复制、收起重开、拖动和离页清理。没有真实 QQ/微信正文或真实模型请求；模拟器结果不证明真机厂商后台行为。

[screen-api35.log](../artifacts/screen-api35.log) 最终 **22 条断言 PASS/code -1**：无安全锁 AVD 实际关屏后，WindowManager 中的本应用浮层窗口移除；唤醒后合成浮层恢复并清理，回到原亮屏主应用。唤醒时系统已经未锁定，无需 `requestDismissKeyguard`，因此没有把解除锁定回调分支或真实安全锁计为通过。

API 30 通知恢复检查保留了 [首次失败](../artifacts/notification-permissions-device.log) 与 [白名单诊断复测](../artifacts/notification-permissions-device-diagnostic.log)。后者明确为 `step=deny` 后“等待超时：canNotify 实际变为 false”、code 0：单独修改 `POST_NOTIFICATION` appop 没有关闭本机应用所观察到的 NMS 总开关状态，未进入恢复提醒断言。原 default 模式及本轮 UUID 已恢复和清理，没有将该机制失败写作系统通知重新授权通过，也未归因为 AppOp 杀进程。诊断只记录固定检查标签、已知异常类别和 instrumentation code，不保存任意设备正文。

准备读取真实系统通知设置总开关时，P780 已自动安全锁屏；只读状态为 `screen=false`、`keyguard showing=true`、`secure=true`。当时等待用户解锁或另 API 30 测试设备，未绕过或修改安全锁，也不猜开关 resource-id、坐标或 Binder 编号。后续解锁并实际验证的结果见下一节。API 35 设置结构或权限行为不能直接外推到该手机。

0.1.2 的 [platform-api35.log](../artifacts/platform-api35.log) 最初记录 notifications/calendar=true、exact_alarms=false、secure_lock=false、user_unlocked=true。之后仅为本轮新 AVD 授予精确闹钟权限，真实重启预检已确认该权限为 true；不能继续把较早的 false 当作重启测试条件，也不宣称新安装默认获得精确闹钟权限。

[reboot-emulator.log](../artifacts/reboot-emulator.log) 的真实重启恢复最终 PASS，仅限 0.1.2 / API 35 新建无安全锁 AVD。建立 180 秒截止的唯一 UUID 任务与系统日历后，真实执行一次重启，核对内核 boot_id 变化、boot_completed=1 与原用户 RUNNING_UNLOCKED。没有启动 MainActivity，也没有运行任何重启后的 instrumentation，就先观察到本包、本 UUID 的真实活动提醒；之后才核对持久任务与 Calendar Provider 标题/截止时间并定向清理。恢复 JSON 最终为 status=passed、recovery_required=false。USB 安全锁手机没有重启，模拟器通过不外推到它。

收尾把新 AVD 精确闹钟 appop 恢复为初始 default，[platform-api35-restored.log](../artifacts/platform-api35-restored.log) 实查 exact_alarms=false；这不改变测试期间已授予权限的事实。随后正常关闭模拟器释放内存，项目 AVD 文件保留。

[phone-0.1.2-install.log](../artifacts/phone-0.1.2-install.log) 确认 USB 手机已成功安装 0.1.2/code 3，原通知监听与无障碍连接已恢复，无障碍 Bound；原 08/21 时刻、云双开关关闭状态已保留。安全锁设置未改变，没有尝试解锁。安装和状态核对不代表全部 0.1.1 业务检查已经在新包重跑。[device-script-tests-background.log](../artifacts/device-script-tests-background.log) 的全部 **87 条 Python 脚本模拟测试通过**，其范围是宿主编排和故障恢复逻辑，不能代替真机执行。

截至上述阶段，真实 QQ/微信、真实云模型、实际 API 30 系统通知总开关、自然长期 Doze、真实安全锁与更多机型仍待验证；系统通知总开关在下述后续阶段补齐。已完成范围和中断恢复见 [后台验证记录](background-validation.md)。

## 2026-10-03：实际系统通知设置恢复与 0.1.3 修复

该阶段源码更新为 **0.1.3 / versionCode 4**，数据库保持 schema 3。[build-0.1.3.log](../artifacts/build-0.1.3.log) 中 debug/release、fixture、lint 均 BUILD SUCCESSFUL，lint 为 **0 errors / 18 warnings**。交付包 [USTC-Scheduler-0.1.3-debug.apk](../artifacts/USTC-Scheduler-0.1.3-debug.apk) 的 SHA-256 已核对为 `86e9e91f318cab998d3cf7181648154a61bcc635bec22370f6fd6f099d62d3d9`；[USB 安装](../artifacts/phone-0.1.3-install.log) Success。新版 [device-0.1.3.log](../artifacts/device-0.1.3.log) 的 platform_status、core、reminder_snapshot 和 reminder_lifecycle 已全部 PASS/code -1。0.1.2、0.1.1 和 0.1.0 的产物及原 hash 保留。

本轮修复三个实际问题：“已完成初稿，请明天提交终稿”或“已经报名的同学请…”不再因前置完成背景漏掉新请求，原适用对象条件保留，后置已提交状态仍保守拒绝；开机、重新授权等恢复列表只提供任务 ID，在跨 TaskStore 实例的共享锁中重读当前任务，任务通知读取、校验、发送及写已提醒标记同锁，避免旧快照覆盖改期或在完成/删除后重建提醒；旧卡片的手动云分析暂时取消当前片段自动请求后，当前片段仍可按原有稳定等待和请求间隔恢复。聊天策略区分“手动处理当前片段”与“旧片段中断当前请求”，同片段去重、失败后不反复自动重试仍保持。[core-0.1.3.log](../artifacts/core-0.1.3.log) 的 **193 条核心断言**、[chat-0.1.3.log](../artifacts/chat-0.1.3.log) 的 **23 条节流、14 条规则、11 条地址检查**与 [device-script-tests-0.1.3.log](../artifacts/device-script-tests-0.1.3.log) 的 **87 条 Python 模拟测试**均通过，没有连接真实云服务。新增 `reminder_snapshot` 真机检查证实独立 TaskStore 实例的完成/删除与恢复/派发竞争不留通知、标记或 PendingIntent；旧截止无通知，新截止由真实 AlarmManager 触发，通知标题、已提醒标记和真实 Calendar 时间均为最新值。仅定向清理本轮 UUID，提醒生命周期与 core 同时复跑通过。

手机本轮已解锁，先通过截图核对本应用 Android Settings 的实际通知总开关，再配合持续 instrumentation 操作开关。[notification-permissions-settings-device.log](../artifacts/notification-permissions-settings-device.log) 最终 `RESULT: PASS`，[设备端输出](../artifacts/notification-permissions-settings-device-output.log) 为 code -1；这一测试运行的是 **0.1.2 安装包**，没有写 AppOp。关闭总开关后实际 `canNotify=false`，合成失败发送没有活动通知也没有写“已提醒”标记；恢复原开启状态后，保持同一个 MainActivity，排除 onCreate 重建及直接调用调度器，仅由既有 onResume 重排，再等待真实未来截止时间收到 AlarmManager 通知。唯一合成 UUID `b5adf278-ac85-4dc6-90e0-e9dbafd7dacf` 已定向清理，原通知/测试设置恢复。

[开始前](../artifacts/notification-settings-run-before.png) 与 [禁止时](../artifacts/notification-settings-run-denied.png) 截图保留。已编译设备输出仍含“恢复原 appop”的旧提示，实际操纵方法以宿主日志与截图为准；源码提示已改为中性描述。第一次手动往返超过 20 秒握手窗口的 [失败输出](../artifacts/notification-permissions-settings-device-raw.log) 也保留，开关已恢复且无残留，随后连续执行实际设置操作通过。历史 AppOp 诊断失败不删除，也不改写成该机制通过。

早先安全锁屏造成的设置测试阻塞已解除；没有修改或绕过安全锁，也没有重启 USB 手机。本轮补齐的是 API 30 实际通知总开关恢复，不代表 Android 13+ 运行时权限、真实 QQ/微信、真实云模型、自然长期 Doze 或其他厂商兼容性已验收。

0.1.3 随后在同台手机复跑实际 Settings 总开关：[notification-settings-0.1.3.log](../artifacts/notification-settings-0.1.3.log) 最终 RESULT PASS，[设备端输出](../artifacts/notification-settings-0.1.3-output.log) code -1。关闭后 canNotify=false、失败不记已提醒；恢复原开关后，仅同一 MainActivity.onResume 重排，等待真实 AlarmManager 送达，定向清理本轮 UUID；输出已采用中性“恢复原通知设置”。[安装记录](../artifacts/phone-0.1.3-install.log) 补充实查 versionName 0.1.3/code 4，[收尾服务状态](../artifacts/phone-0.1.3-services.log) 确认原通知监听与无障碍授权保留、无障碍 Bound、NLS connected、自动导入开启、云双开关关闭。0.1.3 阶段尚无真实 QQ/微信或云服务证据，后续 QQ 结果另列；不在文档保存实际群号、群名或成员信息。

## 2026-10-03：0.1.4 通知前提说明与联调准备

当前交付升级为 **0.1.4 / versionCode 5**，数据库仍为 schema 3。[build-0.1.4.log](../artifacts/build-0.1.4.log) 中主应用 debug/release 与 lint BUILD SUCCESSFUL，lint **0 errors / 18 warnings**；本次没有重建 fixture。交付包 [USTC-Scheduler-0.1.4-debug.apk](../artifacts/USTC-Scheduler-0.1.4-debug.apk) SHA-256 已核对为 `2dc39a3a9c4ac2be6a85f7af7ddae66e4d82582a4a3bd6f6d103924086fdb3ce`。[安装记录](../artifacts/phone-0.1.4-install.log) 确认安装 Success、实际 versionName 0.1.4/code 5，无障碍 Bound、NLS connected、自动导入开启、云双开关关闭，早晚时刻仍为 08:00/21:00。

生产改动仅在设置页增加通知接收前提说明，以及 QQ/微信系统通知设置链接。[notification-guide-0.1.4.log](../artifacts/notification-guide-0.1.4.log) 记录手机手动验证：说明与链接可见，两项链接分别打开对应客户端的系统通知设置页，随后返回；入口验证本身没有更改第三方频道。0.1.3 的 193 核心断言、聊天 14/11/23、87 条 Python 模拟测试及真机回归保留原版本归属，不标为 0.1.4 重新执行。

联调准备发现 QQ 通知总开关及普通消息频道原先均关闭，已临时开启，原状态与待恢复标志留在本地 `artifacts/qq-settings-recovery.json`。该准备阶段尚未观察到指定真实测试标记，没有将准备工作或监听连接状态记为通过；后续实际成功及设置恢复见下文。文档不写入实际群号、群名、成员或聊天内容。

新增 debug `verify_requested_calendar` 仅只读核验明确指定的任务 UUID 和唯一测试标记，检查真实通知自动导入来源、系统日历事件与提醒行。该阶段检查尚未取得正向运行证据，没有因源码已构建而写通过；后续已对真实 QQ 任务完成正向核验，详见下文。真实微信及云模型仍待验。

2026-10-03 12:22 进行只读回查，[daily-morning-0.1.4.log](../artifacts/daily-morning-0.1.4.log) 确认安装版为 0.1.4、最后更新时间 01:23:48；活动 `daily:morning` 通知创建于当天 **08:00:01.661**，标题、本地规则标签与 PRIVATE 可见性正确。未发送广播、改时钟或改提醒小时。这是默认 08:00 的实际送达事后证据，未核对完整任务正文、未连续观察整夜/Doze，不外推长时后台可靠性；默认 21:00 仍待验。

同次状态确认手机再次安全锁定，尚未观察到真实 QQ 指定测试标记；已请求用户解锁并发送指定消息。没有改锁或绕过锁屏，也不在文档引用私人锁屏截图。当时 QQ 临时通知设置仍待收尾恢复，后续实际恢复结果见下文。

## 2026-10-03：真实 QQ 通知通过与 0.1.5 浮层适配

0.1.4 在 QQ 9.3.60 / P780 API 30 完成一条指定真实新通知到唯一任务的自动导入，[qq-notification-live-result.json](../artifacts/qq-notification-live-result.json) 记录截止正确为 2026-10-04 18:00。[qq-calendar-live-0.1.4.log](../artifacts/qq-calendar-live-0.1.4.log) 的 `verify_requested_calendar` PASS/code -1，只读确认指定任务对应真实日历的标题、截止时间、独立本地日历与单条提前 15 分钟提醒。未等待实际响铃，[qq-real-0.1.4.log](../artifacts/qq-real-0.1.4.log) 明确记录该限制。

首次用户测试消息在 QQ 界面可见，但没有系统通知或自动导入；Android 总开关与普通消息频道当时已开启。随后允许 QQ 客户端内系统消息通知与正文预览，用户重发后成功。不能把成功归为某个单一开关的作用，也不能把首次没有系统通知归为解析器故障。四项临时设置均按恢复记录还原为关闭，`artifacts/qq-settings-recovery.json` 中 restore_required=false；客户端系统消息通知原状态依客户端提示推定，依据保留。测试任务通过正常 UI 删除，QQ 消息未删，云始终关闭，不将群聊标识、成员或测试原文写进文档。

通知导入通过后，0.1.4 真实 QQ 浮层仍只出现入口/卡片而未捕获正文。初次诊断发现正文深度 24 超过旧 MAX_DEPTH 20，页面 133 节点；0.1.5 中间版只提高深度到 32，合成 69 条通过，但真实 QQ 依旧缺正文。中间构建、安装、浮层日志按 `*-0.1.5-depth-only` 单独保留，不作为最终交付证明。[qq-node-comparison.log](../artifacts/qq-node-comparison.log) 进一步确认同页压缩树仅 47 节点且无测试正文，完整树有正文：生产服务还需 `flagIncludeNotImportantViews`。

最终 **0.1.5 / versionCode 6** 同时使用深度 32、该标志及 editable 子树整体跳过，仍限定 QQ/微信可见节点、最多 220 节点；没有把 contentDescription 加入消息正文。设置页补齐 QQ 客户端“系统消息通知”和“通知显示消息预览”的准确指引，[说明截图](../artifacts/phone-0.1.5-notification-guide.png) 已核对。[build-0.1.5.log](../artifacts/build-0.1.5.log) 最终主应用 debug/release、fixture debug、lint BUILD SUCCESSFUL，lint 0 errors / 18 warnings；[最终 APK](../artifacts/USTC-Scheduler-0.1.5-debug.apk) SHA-256 为 `680bd76ceacb31ac40c6cb09f39f4ee60580337d582cdd6504dc802b48f1a110`。[安装记录](../artifacts/phone-0.1.5-install.log) 主应用与 fixture 均 Success、实际 0.1.5/code 6。

[overlay-0.1.5.log](../artifacts/overlay-0.1.5.log) 最终 **72 assertions、PASS/code -1**：实际正文/草稿/密码深度 29、editable 子节点深度 30，正文 important=false，共 40 节点；深层非重要正文读取、草稿子树/密码排除、固定片段、复制、拖动和离页清理均通过。不能将这份最终 72 条与中间版 69 条混同。

[qq-chat-live-0.1.5.log](../artifacts/qq-chat-live-0.1.5.log) 记录 QQ 9.3.60 / P780 的最终真实文字聊天验证：入口及时限提示、卡片展开、指定测试正文、本地规则标签及云按钮禁用均正确，返回自身“今天”后浮层消失。原服务授权精确保留、Bound/NLS=true，云双开关关闭。真实 QQ 草稿、密码、复制未单独操作，不能由 fixture 外推；真实微信和真实云仍待验，不保存私人聊天截图或测试原文。

[qq-live-cleanup.log](../artifacts/qq-live-cleanup.log) 确认测试任务正常 UI 删除、无日历删除队列或该任务闹钟引用，四项临时 QQ 设置恢复关闭，QQ 聊天未删。删除后未直接查询 Calendar Provider，不能声称这一清理结果包含事件删除后的 Provider 实查。真实通知→任务→日历通过归属 0.1.4，最终真实 QQ 浮层通过归属 0.1.5。
