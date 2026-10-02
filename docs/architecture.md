# 蜗壳日程实现约定

原生 Android Java，包名 `cn.edu.ustc.scheduler`，minSdk 26 / targetSdk 35。无需电脑即可运行。界面、通知监听、日历、提醒与聊天辅助分别解耦；本地规则可离线使用，远程模型为可选配置，不将规则冒充模型分析。

## 共享接口（并行开发约定）

* `Task`：公开字段 `String id,title,source,originalText,notes; long dueAt,createdAt,completedAt,calendarEventId; boolean completed; int priority;`。priority 1=高、2=中、3=低。`Task()` 默认 id UUID、createdAt 当前时刻、calendarEventId=-1、priority=2，其余字符串空。由平台模块实现。
* `RuleParser.extract(String text, String source, long now)` 静态方法返回 `List<Task>`；必须有任务/截止语义才提取，缺失日期则 dueAt=0 并 notes 标明待确认，避免擅自编造。支持中文相对日期、周几、月日、HH:mm、下午/晚上。由核心模块实现。
* `DailyPlanner.summary(List<Task> tasks,long now,boolean evening)` 返回本地计划/复盘；`DailyPlanner.sorted(List<Task>,long)` 返回未完成任务按紧急程度排序。由核心模块实现。
* `TaskStore(Context)`：`List<Task> all()`、`Task save(Task)`、`void delete(String id)`、`void setCompleted(String id,boolean)`；数据库 SQLite，保存时同步日历及提醒（有授权时）。`importText(text,source)` 用于明确的人工导入，`importNotification(text,source,receivedAt)` 用于自动通知并遵守已删除任务的原始指纹。`delete(id)` 默认记住自动导入记录；`delete(id,false)` 用于测试/演示清理，不新增忽略记录。schema 3 在无损升级时标识既有通知来源，编辑保留原始导入指纹。发送包内广播 `cn.edu.ustc.scheduler.TASKS_CHANGED`。由平台模块实现。
* `CalendarBridge.sync(Context,Task)`、`CalendarBridge.delete(Context,Task)`、`CalendarBridge.hasPermission(Context)`；Calendar Provider 有权限时创建本应用本地日历，事件写入该日历。失败不得影响本地任务保存。
* 提醒恢复使用 `TaskStore.rescheduleReminder(id)` / `rescheduleReminders()`；旧列表只提供 ID，按“实例锁 → 全局写锁”读取最新任务后排程。底层 `ReminderScheduler.scheduleCurrent` / `cancelCurrent` 仅限持有全局写锁时调用，外部不得提交旧 Task 快照。任务提醒发送的读取、校验、通知与去重标记也经 `withCurrentTask` 使用相同临界区。`scheduleDaily(Context)` 单独串行重排早晚提醒；`ReminderReceiver`、`BootReceiver`、`MessageListener` 同属平台模块。
* `ChatAnalyzer.analyze(String)` 静态返回可读中文分析，清楚写明规则参考，包含可能意图/紧急等级/建议行动/可复制回复，不断言他人真实意图。`ChatAssistantService` 无障碍服务仅白名单微信/QQ，获取可见文本；使用 TYPE_ACCESSIBILITY_OVERLAY 浮动入口，用户点开后展示分析，支持 SharedPreferences `settings` 中的 `chat_enabled` 开关。由聊天模块实现。
* 配置统一使用 SharedPreferences `settings`。key：`auto_import` boolean 默认 true；`chat_enabled` 默认 false；`morning_hour` int 默认8；`evening_hour` int 默认21；`model_endpoint`, `model_name`, `model_key` String 默认空；`cloud_enabled` 和 `cloud_live_enabled` boolean 默认false。后者只有用户主动启用、前者开启且服务配置完整时，才允许聊天界面的实时云请求。所有模块可直接 Context.getSharedPreferences("settings",0)。由主代理实现配置UI。
* `ModelClient.analyze(Context,String)` 可选云分析，后台线程调用，未配置抛明晰异常；不记录正文或密钥，不自动发送聊天，云服务开启前 UI 明示上传内容。由聊天模块实现。

## 职责

主代理：构建环境、Gradle、Manifest、资源、MainActivity/设置、安装调试与端到端验证。
核心模块：RuleParser、DailyPlanner、相应纯Java测试和测试脚本。
平台模块：Task、TaskStore、CalendarBridge、MessageListener、ReminderScheduler、ReminderReceiver、BootReceiver。
聊天模块：ChatAnalyzer、ModelClient、ChatAssistantService、无障碍配置XML（主代理负责Manifest注册）。

## 验收

通知到日程、去重、截止提取、完成状态、系统日历、提醒、每日计划/复盘、分享文本、聊天浮层、本地与云模式明确区分、设置/权限状态、手机重启后的提醒恢复。真实QQ/微信消息与云密钥缺失时须明确记录未验证部分，不以模拟消息代替真实链路。
