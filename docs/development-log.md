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

真实 QQ/微信消息、真实模型服务以及长时间后台行为分别保留待验证，不以编译、静态测试或合成会话替代。

## 2026-10-02：0.1.1 修复与扩展真机验证

版本更新为 `versionName 0.1.1`、`versionCode 2`，数据库升级到 schema 3。[本轮构建日志](../artifacts/build-0.1.1.log) 为 `BUILD SUCCESSFUL`，主应用 debug/release 与 fixture debug 构建通过；本轮 lint 仍为 **0 errors / 17 warnings**。release 可构建不代表已完成发布签名或上架。上节首版证据保留为基线，本轮只将下列实际复跑场景提升为当前版本的运行证据，详细范围与 [后续真机验证](extended-validation.md)、[验收矩阵](acceptance.md) 对齐。

审查每日安排和提醒后修复了三个实际行为问题：已提醒任务在完成时清除旧提醒标记，恢复为待办后可针对原来的未来截止时间再次提醒，普通已提醒去重和逾期处理保持原意；应用发现系统重新允许发布通知后，重新安排未来未完成任务；早晚通知带独立 PendingIntent 和计划类型，点击打开相应计划。系统通知重新授权路径只完成实现，尚未实际切换系统权限验证。

[device-extended.log](../artifacts/device-extended.log) 的 `reminder_lifecycle` 与扩展 `ui` 均 PASS/code -1。提醒检查先用合成广播创建真实通知，验证普通重排保留去重、完成取消与清标记，再恢复相同截止时间并等待真实 AlarmManager 再提醒；随后从设置页执行两条通知的真实 PendingIntent，分别看到早间计划和晚间复盘。它没有等待真实早晚配置时刻，并明确输出系统通知重新授权 `NOT TESTED`。UI 检查复跑增删改、完成/恢复和 ACTION_SEND 提取，新增 PROCESS_TEXT 无日期预览/保存且不创建日历事件，以及分享进入沟通、本地分析和复制内容一致；未调用云模型，原剪贴板在内存保留并恢复。

[calendar-permissions-device.log](../artifacts/calendar-permissions-device.log) 完成实际日历撤权与恢复：本轮任务在撤权后可本地删除，旧事件 ID 进入持久化补偿队列；新任务仍可本地保存且保持未同步。恢复原有 READ_CALENDAR/WRITE_CALENDAR 后，实查旧事件删除、队列清空、新任务补同步成正确日历事件，最后仅清理本轮任务并恢复原权限。脚本会中断本应用进程，之后须检查此前启用的通知监听和无障碍连接；这不等同于系统通知重新授权测试。

[overlay-device.log](../artifacts/overlay-device.log) 的独立 fixture-target 检查取得 **65 条断言 PASS/code -1**：入口与展开、本地标注、草稿及专门构造的非 editable password 节点排除、消息变化时已展开片段固定、复制一致、收起重开新片段、650ms 拖动不关闭和离页清理。只使用合成聊天页，未读取真实 QQ/微信正文，也未联网。

批量通知首先在 [notification-batch-device.log](../artifacts/notification-batch-device.log) 全部通过：Inbox 两条不同任务各一份，MessagingStyle 同文按相隔一天的消息时间得到两个正确截止日；重复更新确经监听处理，任务 ID、日历 ID 和截止时间不变；四项事件都经过真实 Calendar Provider 核验后定向清理。

schema 3 增加删除已导入任务后的持久抑制，避免相同通知更新将用户刚删除的任务重新导入。[device-import-deletion.log](../artifacts/device-import-deletion.log) 的 `import_deletion`、`core` 两阶段均 PASS/code -1：隔离数据库 schema 2→3 无损迁移、严格来源标记、持久抑制、编辑仍保留原导入指纹、同文新截止仍可导入、人工重新导入和定向清理不留下新抑制记录；当前版本的存储、日历归属/时间、提前提醒行、改期、完成恢复和删除也已复跑通过。

0.1.1/schema 3 的外部批量复跑首次在 [notification-batch-v3.log](../artifacts/notification-batch-v3.log) 等待 Inbox 两任务超时。排查确认 fixture 通知存在，但 instrumentation 后通知监听回调停滞；仅重新连接本应用原已授权的通知监听服务后，[notification-batch-v3-rebound.log](../artifacts/notification-batch-v3-rebound.log) 的四项任务、消息时间、重复更新、真实日历及清理再次全部 PASS。保留首次失败及重连后日志，未将它归因为生产导入逻辑错误，也未称无条件后台通过。通知读取服务重连不代表系统重新允许发布通知的恢复路径已验证。

本轮仍未实测真实 QQ/微信新消息和页面、真实云模型请求或自动分析、系统通知从禁止到重新授权、锁屏、手机重启、实际早晚时刻及长期省电。合成通知、隔离数据库与内存 HTTPS 契约的通过均不扩大到这些范围。

最终 schema 3 安装版再跑 [device-ui-v3.log](../artifacts/device-ui-v3.log) 与 [calendar-permissions-v3.log](../artifacts/calendar-permissions-v3.log)，上述完整 UI 流程和实际日历权限撤回/恢复均通过。本次 debug APK 的 SHA-256 为 `382aa19480c8c5c2718223f9791953ebe0847bbc6837bb9b596bf13209d82720`，与已复制交付文件一致。
