# 后续真机验证

本轮延续项目计划，重点检查通知批次、提醒生命周期、日历权限变化与聊天辅助操作。仅将已执行的场景列为通过；合成通知与内存连接不能证明真实 QQ/微信或模型服务可用。

## 日历权限撤销与恢复

在 P780 / Android 11 上运行 `python3 scripts/test-calendar-permissions-device.py -s SERIAL`，首次记录为 `artifacts/calendar-permissions-device.log`；schema 3 最终复测记录为 `artifacts/calendar-permissions-v3.log`，均通过。

实际顺序及结果：

1. 两项日历权限原先均已授予，建立本轮唯一 UUID 的合成任务和真实系统日历事件。
2. 撤销本应用 READ_CALENDAR、WRITE_CALENDAR。任务仍能本地删除，遗留事件 ID 进入持久化删除队列；新的合成任务仍能保存，并保持未同步状态。
3. 恢复两项原有权限并执行正常同步。实查旧事件已删除、其队列记录已清理，新任务已生成标题、截止时间一致的真实日历事件。
4. 清理两个本轮合成任务，确认原有两项权限已恢复。

结果为 PASS。本轮没有更改其他应用的日历权限，没有按标题批量删除日历，也没有输出其他任务或日历正文。脚本拒绝在初始权限不全时开始，异常路径仍尝试恢复原有授权并清理自身任务；这些路径另有本地模拟测试。

运行该脚本会暂时撤销权限并中断本应用进程。结束后应检查此前启用的通知监听和无障碍服务连接；它不是无需更改权限的日常健康检查。

## 批量通知与每条消息的时间

同一台手机运行 `python3 scripts/test-notification-batch-device.py -s SERIAL`，记录为 `artifacts/notification-batch-device.log`，结果 PASS：

- Inbox 样式中的两条不同任务分别保存，各有独立日历事件。
- MessagingStyle 中的两条完全相同正文，以相隔一天的消息时间分别解析“明天18:00”，得到对应的两个截止日。
- 两种通知重复更新都确实经过监听处理，任务 ID、日历 ID 和截止时间均不变。
- 最后直接查询 Calendar Provider 核验四项事件，清理本轮四个任务。

测试的日期判断使用设备时区，未将日历中的“一天”固定视为任何时区下都等于 24 小时。这是 Android 通知样式与本应用处理逻辑的证据，未使用真实 QQ/微信账号或新消息。

## 提醒与早晚通知的修复

源码审查找到并修复了三个行为问题：

- 已经提醒过的任务，完成时清除旧提醒标记，因此恢复为待办后可针对仍在未来的相同截止时间重新提醒。普通已提醒任务继续去重。
- 通知被禁止时记录待恢复状态，回到界面或通知授权回调发现已允许后，重新安排未来未完成任务。此系统授权转换尚未真机验证。
- 早晚计划通知使用各自的打开参数和独立 PendingIntent，点击后打开相应计划对话框。

运行 `python3 scripts/test-device.py -s SERIAL --phases reminder_lifecycle ui --report artifacts/device-extended.log`。生命周期检查先用合成广播建立真实提醒，验证普通重排不清除去重标记，再完成、恢复并等到真实 AlarmManager 再次发出通知；之后从设置页执行两条通知的实际 PendingIntent，分别看到早间计划和晚间复盘。结果 PASS，结束清理本轮任务并恢复原有早晚通知。

UI 回归也已通过：除了已有的新建、编辑、完成/恢复、删除和分享提取，增加了 ACTION_PROCESS_TEXT 无日期预览与保存（保持日期待确认、不创建日历事件），以及分享文字进入沟通、本地分析、复制内容一致。复制测试仅在内存保留并恢复原剪贴板，未联网。schema 3 安装版再次完整复跑，`artifacts/device-ui-v3.log` 全部通过。

## 浮层交互与片段范围

独立 fixture-target instrumentation 实际运行通过，`artifacts/overlay-device.log` 为 65 条断言、最终 PASS、code -1。包含草稿及专门构造的非 editable password 节点排除、消息变化时已展开卡片保持原片段、复制、收起重开、新片段显示、650ms 拖动不关闭、离页清理。详见 [浮层检查说明](overlay-device-checks.md)。这项检查没有读取真实 QQ/微信正文，没有调用云模型。

## 删除后的自动通知去重与升级

`0.1.1` 的 schema 3 将自动导入标志与被删除记录的原始指纹持久保存，避免旧通知稍后更新时重新创建用户已经删除的任务。编辑不更换原始指纹，同文但新的截止时间仍可导入；明确的人工导入可以重新记录正文。测试与演示清理不新增用户忽略决定。

在手机执行 `--phases import_deletion core`，`artifacts/device-import-deletion.log` 两项 PASS。专用检查先创建 UUID 隔离数据库，验证 schema 2 的全部任务字段、索引和删除队列都保留，旧通知来源严格标记，再验证删除后重新打开仍抑制、编辑后仍按原指纹抑制、新截止日期、人工重导与定向清理；结束删除隔离库及其忽略记录。

升级后的外部通知首轮复跑因主应用 instrumentation 后监听回调停滞而超时，保留在 `artifacts/notification-batch-v3.log`。仅重新连接本应用已授权的通知监听后，`artifacts/notification-batch-v3-rebound.log` 完整通过四任务、重复更新、各条消息时间、真实日历及清理检查。主数据库实查版本为 3，本轮合成任务与忽略指纹均已清零。

`artifacts/build-0.1.1.log` 记录 debug/release 构建成功及 lint 0 errors / 17 warnings。可安装开发包为 `artifacts/USTC-Scheduler-0.1.1-debug.apk`；release 产物未签名，不作为可安装交付。
