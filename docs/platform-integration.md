# Android 平台模块

## 对主界面的接口

- `TaskStore` 实现约定中的所有接口，另有 `get(id)`、`refreshIntegrations()`、`pendingCalendarDeletionCount()`。用完可 `close()`。授予日历/精确闹钟权限后调用 `refreshIntegrations()`，补写尚未同步的日历、重试待删除的日历事件，并重新安排提醒；它会发送包内 `TASKS_CHANGED` 广播。
- `CalendarBridge.hasPermission(context)` 需要同时具备读写日历权限。`Task.calendarEventId >= 0` 代表成功写入过事件；权限被撤销或事件被外部修改后的状态须重新刷新确认。
- `ReminderScheduler.hasExactAlarmAccess(context)`、`ReminderReceiver.canNotify(context)` 可用于设置页显示状态。没有精确闹钟权限会使用系统允许的非精确提醒，不承诺准点。
- 设置文件 `settings` 增加计数：`last_notification_at`（long）、`notification_count`（int）、`imported_count`（int）、`last_reminder_at`（long）、`listener_connected`（boolean）。计数不包含正文，不可当作真实 QQ/微信链路已经通过的证明。
- 通知点击携带 `task_id`；`MainActivity` 可用它定位任务。没有 `task_id` 的每日/导入通知打开总览。

## Manifest

权限：`READ_CALENDAR`、`WRITE_CALENDAR`、`POST_NOTIFICATIONS`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`、`VIBRATE`。

`MessageListener` 需要 `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE` 与 `android.service.notification.NotificationListenerService` action；由系统通知使用权页面授权。此绑定权限用于 service 声明，不作为普通运行时申请权限。

`ReminderReceiver` 声明 `exported=false`。`BootReceiver` 接收：

```
android.intent.action.BOOT_COMPLETED
android.intent.action.MY_PACKAGE_REPLACED
android.intent.action.TIME_SET
android.intent.action.TIMEZONE_CHANGED
android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
```

精确闹钟授权是特殊设置权限；Android 13+ 另需运行时通知权限。系统强行停止应用后，其提醒可能暂停，重新打开应用恢复。Android 官方说明见 [闹钟调度](https://developer.android.com/develop/background-work/services/alarms)。

## 已实现的行为

1. SQLite 保存全部任务。自动导入按来源、标题、原文、截止时间的 SHA-256 去重，数据库唯一约束避免并发重复。平台接入错误与本地保存隔离；多个 TaskStore 实例的写入串行化，避免同时创建同一任务的日历事件。
2. 通知只接受 QQ（`com.tencent.mobileqq`）和微信（`com.tencent.mm`）；DEBUG 构建额外接受 `cn.edu.ustc.scheduler.fixture`，且来源明确显示为模拟消息。支持单条、长正文、Inbox 多行、Android 11+ MessagingStyle 多条；不读取历史聊天数据库，不扫描连接前已有通知，不把正文写到日志。
3. 通知按其对话标题分来源，过滤通用消息数量、纯图片/语音等无正文通知。若通知包含单条消息时间，解析“明天”等相对日期以该时间为基准。无法从通知获取被隐藏或折叠掉的正文。
4. 使用 `ACCOUNT_TYPE_LOCAL` 建立独立“蜗壳日程”日历，不更改其他日历。截止时刻为事件起点，30 分钟仅用于日历中的显示长度。日历事件带来源/原文/解析说明；事件提醒提前 15 分钟。完成任务保留 `✓` 日历记录并删除其提醒；无日期任务不写日历。此本地日历不会由本模块上传云端。[Calendar Provider](https://developer.android.com/identity/providers/calendar-provider)
5. App 自身提醒提前 15 分钟；导入时已不足 15 分钟则在截止时提醒。过期/无日期/已完成任务不建立新的截止闹钟。每个截止时刻只发一次本应用提醒；同时开启系统日历提醒时，日历应用也可能发出独立提醒。
6. 清晨/晚间按 `morning_hour`（默认 8）和 `evening_hour`（默认 21）独立调度，每次触发后预约下一天。计划与复盘明确写明“根据本机任务生成 · 本地规则”。重启、升级、系统时钟或时区改变后恢复未来提醒。
7. 所有通知带来源说明，锁屏公共版本仅显示“打开应用查看任务提醒”。关闭通知权限不会删除本地任务。

## 端到端验收建议

- 开启通知读取并授予日历权限，fixture 发送带明确年月日/时分的作业消息；检查数据库新任务、独立日历事件、15 分钟日历提醒及 AlarmManager 中任务记录。重复同一条通知不增加任务和事件。
- 用 Inbox 与 MessagingStyle 各发送两条任务，验证来源、两条任务、相对日期基准；发送无关包名和无任务语义正文应无新增任务。关闭 `auto_import` 后 fixture 再发送任务也应无新增。
- 修改截止日期，确认事件更新且旧 Alarm 取消；标完成，确认事件前缀、无提醒；删除任务，确认自己日历的事件移除。
- 用几分钟后的截止任务实际等待提醒，检查通知包含来源、点击打开 App。模拟每天事件只验证处理逻辑；实际等待/重启后的调度才验证完整后台行为。
- 撤销日历与通知权限后仍能保存任务；恢复权限后调用 `refreshIntegrations()` 补写尚未同步任务。
- fixture 只能验证系统通知监听管线，不可替代真实 QQ/微信通知字段、静音/免打扰、省电环境测试。

## 尚需注意的边界

- 用户撤销日历权限后删除已同步任务，模块无法立即删除其系统日历事件；会保留独立删除队列，恢复权限并 `refreshIntegrations()` 后重试，期间可用 `pendingCalendarDeletionCount()` 显示待清理数量。
- 系统日历中的手动修改不反向覆盖本地任务。应用刷新集成时会以本地任务为准。
- QQ/微信通知实现因版本而不同，必须实测可收到的群正文；群聊天通知使用权不等同于历史聊天读取。
