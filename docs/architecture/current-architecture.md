# 当前架构（0.7.0）

这份文档描述仓库里已经实现的代码，合并了原来的 `architecture.md`（接口约定）、`core-rules.md`（提取和安排规则）、`platform-integration.md`（Android 平台模块）和 `chat-assistant.md`（聊天辅助）。要做的新设计写在 [目标架构](target-architecture.md)，Kotlin 迁移的步骤写在 [Kotlin 迁移方案](kotlin-migration.md)，各功能模块的设计写在 [模块文档](../modules/README.md)。

## 概况

- 原生 Android，包名 `cn.edu.ustc.scheduler`，minSdk 26，targetSdk/compileSdk 35。字节码目标 Java 17。
- 0.2.0 起是 Kotlin 和 Java 混合工程：构建脚本改成 Kotlin DSL，依赖版本在 `gradle/libs.versions.toml`；引入了 AndroidX、Kotlin 2.1.21 和 Jetpack Compose。新功能用 Kotlin 写，旧的 Java 类原样保留。
- Gradle 模块：`:app`（应用）、`:core:rules`（纯 Java 规则，JVM 库）、`:core:campus`（统一身份认证、教务、第二课堂，0.3.0）、`:core:triage`（通知任务识别的三种方式，0.4.0）、`:core:mail`（只读 IMAP 读科大邮箱，2026-10-15）、`:core:designsystem`（Compose 主题和组件）、`:core:update`（应用内更新的清单、签名和下载，0.7.0）、`:tools:update-publisher`（发布更新的桌面工具，不进 APK）、`:fixture`（测试应用）。
- 2026-10-12 起四个页签（今天、日程、收件箱、设置）都是整页 Compose，分别在 `feature.home`、`feature.schedule`、`feature.inbox`、`feature.settings`；原来的“沟通”页并进了收件箱。`MainActivity` 只画底部标签栏，并保留 View 写的对话框。Xiaomi Pad 8 上 `ui` 真机阶段通过。
- debug 构建另有 10 个真机检查类。
- 本地规则可以完全离线运行；远程模型是可选项，两个云开关默认关闭。界面里会明确标出结果来自本地规则还是 AI。
- 手机装好后独立运行，不需要电脑。

## 架构图

```mermaid
flowchart LR
    subgraph EXT["外部输入"]
        QQN["QQ / 微信<br/>系统通知"]
        SHARE["系统分享<br/>选中文字"]
        CHAT["QQ / 微信<br/>聊天页面"]
    end

    subgraph APP["蜗壳日程（app 进程，:app + :core:rules）"]
        ML["MessageListener<br/>通知监听"]
        CAS["ChatAssistantService<br/>无障碍 + 浮层"]
        MA["MainActivity<br/>今天 / 日程 / 收件箱 / 设置"]
        TS[("TaskStore<br/>SQLite schema 3")]
        RP["RuleParser<br/>中文截止日期规则"]
        DP["DailyPlanner<br/>排序 / 计划 / 复盘"]
        CA["ChatAnalyzer<br/>本地沟通规则"]
        MC["ModelClient<br/>Chat Completions"]
        LT["LiveCloudThrottle<br/>实时请求节流"]
        CB["CalendarBridge"]
        RS["ReminderScheduler"]
        RR["ReminderReceiver"]
        BR["BootReceiver"]
        SP[("SharedPreferences<br/>settings")]
        GA["GroupAllowlistStore<br/>群白名单（Kotlin）"]
    end

    subgraph SYS["Android 系统"]
        CP[("Calendar Provider<br/>“蜗壳日程”本地日历")]
        AM["AlarmManager"]
        NB["通知栏"]
    end

    LLM[("用户自配的<br/>HTTPS 模型服务")]

    QQN --> ML -->|importNotification| TS
    ML -->|shouldImport| GA
    MA -->|设置页| GA
    SHARE --> MA -->|importText / save| TS
    TS --> RP
    TS --> CB --> CP
    TS --> RS --> AM --> RR --> NB
    RR --> DP
    BR --> RS
    MA --> DP
    MA --> CA
    CHAT --> CAS --> CA
    CAS --> LT --> MC
    MA --> MC
    MC --> LLM
    MA --- SP
    CAS --- SP
```

图的源文件是 [diagrams/current-architecture.mmd](diagrams/current-architecture.mmd)，不支持 Mermaid 的查看器可以打开 [SVG 版](diagrams/current-architecture.svg)。

## 类和职责

| 类 | 模块 | 语言 | 做什么 |
| --- | --- | --- | --- |
| `MainActivity` | `:app` | Java | 底部标签栏（矢量图标）和系统栏颜色；按页签放入四个 Compose 页面；实现各页的回调接口：任务表单、详情和删除确认、粘贴提取、云模型分析请求、模型配置、早晚时间、权限请求和系统设置跳转；分享入口和通知跳转 |
| `feature.schedule.ScheduleModel`、`ScheduleScreen`、`ScheduleEmbed`、`TaskActions` | `:app` | Kotlin + Compose | 日程页：清单按到期时间分组（纯逻辑有单元测试）、月历复用 `CampusCalendarCard`；`TaskActions` 是今天和日程共用的任务回调 |
| `feature.inbox.InboxScreen`、`InboxEmbed`、`InboxActions` | `:app` | Kotlin + Compose | 收件箱：粘贴框（提取日程 / 本地分析 / 云模型分析）、分析结果、`TriageService.log` 的识别记录 |
| `feature.settings.SettingsScreen`、`SettingsEmbed`、`SettingsActions`、`SystemStatus` | `:app` | Kotlin + Compose | 设置页分组列表；`SystemStatus` 读通知读取、日历、通知、准时提醒、无障碍的状态，`missingSetup()` 给首页的“还差 N 步”卡片用 |
| `feature.home.HomeModel` | `:app` | Kotlin | 首页的纯逻辑：一句话总结、时间线、待确认、待办、明日概要，有 JVM 单元测试 |
| `feature.home.HomeScreen`、`HomeEmbed`、`HomeActions` | `:app` | Kotlin + Compose | “今天”页的界面、给 `MainActivity` 的入口和回调接口；`HomeEmbed.palette` 把设计令牌的颜色交给 Java 的标签栏 |
| `Task` | `:core:rules` | Java | 任务数据对象 |
| `TaskStore` | `:app` | Java | SQLite 存储，导入去重，日历和提醒同步，跨实例写锁 |
| `RuleParser` | `:core:rules` | Java | 从中文文本提取任务和截止时间 |
| `DailyPlanner` | `:core:rules` | Java | 任务排序，生成早间计划和晚间复盘 |
| `MessageListener` | `:app` | Java | NotificationListenerService，只收“监听的应用”里选中的应用（默认 QQ、微信，debug 另收 fixture），遵守群白名单，交给 `TriageService` 判断 |
| `feature.listen.ListenApps`、`ListenAppsActivity` | `:app` | Kotlin + Compose | 监听哪些应用；应用名作为来源标签 |
| `campus.BbClient` | `:core:campus` | Kotlin | BB 登录（校外网关、统一身份认证）、日程表作业、提交状态 |
| `triage.TriageEngine`、`KeywordJudge`、`LlmJudge`、`JevJudge`、`JsonHttp` | `:core:triage` | Kotlin | 通知任务识别：关键词规则、AI 接口（OpenAI 兼容 / Anthropic / Gemini）、Jev（OpenRouter 或 TypeSafe 兼容网关） |
| `feature.triage.TriageService`、`TriageSettingsActivity`、`SecretStore` | `:app` | Kotlin + Compose | 识别设置、识别记录、加密保存 API 密钥和邮箱专用密码 |
| `mail.MailClient`、`ImapSession`、`Mime`、`MailText`、`TlsConnector` | `:core:mail` | Kotlin | 只读 IMAP：登录、`EXAMINE INBOX`、按 UID 增量搜索、只取正文部分；MIME 解码和正文清理，见 [邮箱日程](../modules/mail.md) |
| `feature.mail.MailRepository`、`MailImport`、`MailAccountActivity` | `:app` | Kotlin + Compose | 邮箱账号和同步，新邮件交给 `TriageService` 再由 `importParsedNotification` 入库；设置里的“科大邮箱”页 |
| `feature.groups.GroupAllowlistPolicy` | `:app` | Kotlin | 群白名单的纯逻辑：模式判断、最近列表维护 |
| `feature.groups.GroupAllowlistStore` | `:app` | Kotlin | 群白名单存储（`group_allowlist`），给 Java 调用的 `@JvmStatic` 入口 |
| `feature.groups.GroupAllowlistActivity` | `:app` | Kotlin + Compose | 群白名单设置页 |
| `ui.theme.*`、`ui.components.*` | `:core:designsystem` | Kotlin + Compose | 颜色、字体、尺寸；大标题页、分组列表、开关行等组件 |
| `CalendarBridge` | `:app` | Java | 写 Calendar Provider，维护独立的本地日历 |
| `ReminderScheduler` | `:app` | Java | 用 AlarmManager 安排任务提醒和每日早晚通知 |
| `ReminderReceiver` | `:app` | Java | 闹钟到点后发通知，记录已提醒 |
| `BootReceiver` | `:app` | Java | 开机、升级、改时间/时区、精确闹钟权限变化后重排提醒 |
| `ChatAnalyzer` | `:core:rules` | Java | 离线的沟通规则分析 |
| `ChatAssistantService` | `:app` | Java | 无障碍服务，读 QQ/微信聊天页可见文字，管理浮层 |
| `ModelClient` | `:app` | Java | 调用兼容 Chat Completions 的 HTTPS 接口 |
| `LiveCloudThrottle` | `:core:rules` | Java | 实时云建议的稳定等待和间隔策略 |
| `update.UpdateClient`、`UpdatePolicy`、`SignedManifest` | `:core:update` | Kotlin | 拉取并验签 `update.json`、判断是否强制更新、下载安装包并核对 SHA-256，见 [应用内更新](../modules/app-update.md) |
| `feature.update.AppUpdater`、`UpdateDialogHost`、`UpdateInstaller` | `:app` | Kotlin + Compose | 启动时检查更新、更新弹窗、PackageInstaller 安装 |
| `feature.wellbeing.*` | `:app` | Kotlin + Compose | 心情与休息（2026-10-16，编译和单元测试通过，真机未验证）：求助页、心情签到、一分钟呼吸和 5-4-3-2-1、心情记录；过了截止的任务换措辞并可直接改时间；首页本周负荷、先做一小步、担心清单；去向规划。纯逻辑在 `MoodModel`、`DistressSignals`、`Relax`、`Overdue`、`LoadModel`、`FirstStep`、`WorryModel`、`PathModel`，页面都在 `WellbeingActivity`，见 [情绪支持与压力疏导](../modules/wellbeing.md) |

## 数据

### Task

```java
String id, title, source, originalText, notes;
long dueAt, createdAt, completedAt, calendarEventId;
boolean completed;
int priority;   // 1 高，2 中，3 低
```

`new Task()` 默认生成 UUID，`createdAt` 为当前时间，`calendarEventId=-1`，`priority=2`。`dueAt=0` 表示截止时间待确认。

### SQLite（schema 3）

| 表 | 内容 |
| --- | --- |
| `tasks` | 上面的字段，加 `import_key`（唯一，导入指纹）和 `notification_import`（是否来自自动通知）。索引 `tasks_due(completed, due_at)` |
| `pending_calendar_deletes` | 没有日历权限时删掉的任务，对应的事件 ID 留在这里，权限恢复后再删 |
| `ignored_imports` | 用户删掉的自动导入任务的指纹和删除时间，不存正文 |

### 设置（SharedPreferences `settings`）

| key | 类型 | 默认 | 用途 |
| --- | --- | --- | --- |
| `auto_import` | boolean | true | 是否从通知自动提取任务 |
| `chat_enabled` | boolean | false | 是否显示聊天浮层入口 |
| `morning_hour` / `evening_hour` | int | 8 / 21 | 早间计划、晚间复盘的时刻 |
| `model_endpoint` / `model_name` / `model_key` | String | 空 | 模型服务配置 |
| `cloud_enabled` | boolean | false | 允许手动上传做云分析 |
| `cloud_live_enabled` | boolean | false | 允许聊天页自动云分析（还需 `cloud_enabled` 和完整配置） |
| `last_notification_at`、`notification_count`、`imported_count`、`last_reminder_at`、`listener_connected` | 计数/状态 | | 设置页显示用，不含正文 |

### 群白名单（SharedPreferences `group_allowlist`）

| key | 类型 | 默认 | 用途 |
| --- | --- | --- | --- |
| `mode` | String | `ALL` | `ALL` 收集全部群，`SELECTED` 只收集勾选的群 |
| `allowed` | StringSet | 空 | 勾选的会话，每项是“包名 + 分隔符 `\u001F` + 标题” |
| `recent` | String（JSON 数组） | 空 | 最近出现的会话，`{p, t, at}`，最多 100 个 |

### 应用内更新（SharedPreferences `update`，0.7.0）

| key | 类型 | 默认 | 用途 |
| --- | --- | --- | --- |
| `envelope` | String | 空 | 上次验签通过的 `update.json`，离线时据此保持强制更新 |
| `skipped_version_code` | int | 0 | “跳过此版本”的版本号，比它新的版本照常弹窗 |

下载的安装包放在 `cache/updates/`。

### 邮箱（SharedPreferences `mail`，2026-10-15）

地址、游标（`uid_validity`、`last_uid`）、上次同步时间和错误、`auth_failed`、处理过的邮件键（最多 500 个）和最近 30 封的识别记录，字段见 [邮箱日程](../modules/mail.md)。专用密码在 `SecretStore` 的 `mail_password`。

### 心情与休息（`wellbeing.db` 和 SharedPreferences `wellbeing`，2026-10-16）

`wellbeing.db` 和 `scheduler.db` 分开。版本 1 是 `mood_entries` 表，版本 2 加了 `worries` 表（`id`、`created_at`、`text` 加密、`state`、`task_id`、`resolved_at`），版本 3 加了 `path_plans`（按 `slot` 存，标题和问题加密，四个 0 到 10 的数）和 `path_experiments`（`task_id`、`slot`、`created_at`）。`mood_entries`：`id`、`at`、`kind`（DAY / MOMENT）、`energy`、`pleasantness`（+1 / -1，只写了回答时为 0）、`words`、`reasons`（`\u001F` 分隔）、`note`（用 Keystore 别名 `wellbeing_v1` 的 AES-GCM 密钥加密）。“删除全部心情数据”删库、删密钥。

| key | 类型 | 默认 | 用途 |
| --- | --- | --- | --- |
| `gentle_overdue` | boolean | true | 过了截止的任务写“昨天 23:59 截止”，点开先问怎么处理；早晚计划只写数量 |
| `check_in` | boolean | false | 首页签到卡片和晚间复盘里的签到提醒 |
| `evening_question` | boolean | false | 晚间复盘末尾的问题 |
| `last_check_in_day`、`recorded_days` | long、int | 无、0 | 签到缓存，首页和通知据此判断，不在主线程开数据库 |
| `last_help_suggested_at` | long | 0 | “最近几次都不太好”上次出现的时间，14 天冷却 |
| `week_load` | boolean | false | 首页的本周负荷卡片 |
| `worry_reminder`、`worry_day`、`worry_hour` | boolean、int、int | false、7、20 | 每周担心时间的提醒（默认周日 20:00），由 `WellbeingAlarms` 排不精确闹钟，通知渠道 `wellbeing`（LOW） |

## 主要流程

### 群通知变成日程

```mermaid
sequenceDiagram
    participant QQ as QQ/微信
    participant NLS as MessageListener
    participant TR as TriageService
    participant TS as TaskStore
    participant CB as CalendarBridge
    participant RS as ReminderScheduler
    QQ->>NLS: 系统通知（单条 / Inbox / MessagingStyle）
    NLS->>NLS: 包名白名单、群白名单，取会话标题作来源，过滤无正文通知
    NLS->>TR: judge(text, source, 消息时间)
    TR->>TR: 关键词规则 / AI 接口 / Jev（失败时可退回关键词）
    TR-->>NLS: TriageResult（tasks 可能为空）
    NLS->>TS: importParsedNotification(tasks, text, source)
    TS->>TS: 计算指纹，查 ignored_imports 和唯一约束
    TS->>CB: sync(task)（有日历权限时）
    TS->>RS: 安排提前 15 分钟的提醒
    TS-->>NLS: 新任务数，发 TASKS_CHANGED 广播
```

### 早晚计划

`ReminderScheduler.scheduleDaily` 按 `morning_hour`、`evening_hour` 各排一个闹钟，到点由 `ReminderReceiver` 调 `DailyPlanner.summary(tasks, now, evening)` 生成正文并发通知，然后预约第二天。点通知会打开对应的计划对话框。

### 聊天浮层

无障碍服务在 QQ/微信聊天页读取可见文字，显示浮动入口。用户点开后看到本地规则分析；开了云服务可以手动上传；两个云开关都开时，文字稳定 3 秒后自动请求，两次自动请求至少间隔 30 秒。

## 提取规则（RuleParser）

这是可解释的本地规则，不是模型。用设备本地时区。

只有带明确任务、截止或活动语义的文本才会解析，比如提交、完成、报名、会议、考试。普通聊天、验证码、广告、已完成或已取消的通知、明确的询问都会跳过。一条文本可以拆成多个任务：按换行、分号、句号分隔，或逗号分隔且每个分句都有任务和日期。像 `明天18:00前：` 这样单独一行的日期标题，下面的列表会继承它。

支持的日期：今天、明天、后天、大后天，明早/明晚/今晚，N 天后/内/前，本周/下周/下下周的星期几，数字或中文的月日，完整年月日，`YYYY-MM-DD`、`YYYY/MM/DD`、`M/D`。不写年份时用当年并在备注里提示，已经过去的月日不会悄悄顺延到明年。只写星期几时取从今天起最近的那一天。

支持的时刻：`HH:mm`、`HH:mm:ss`，以及带上午/下午等时段的中文“点、半、一刻、三刻”。有日期没时刻时暂定 23:59，备注写“原文未给具体时刻，暂按当日23:59提醒，可修改”。只有时段没有钟点（如“明天下午”）也按待确认的临时默认值处理。

下面这些情况保留为待确认（`dueAt=0`），不安排提醒：找不到日期、时间是暂定的、日期或时刻无效、同时出现不同日期、一条里有多个时刻、只写“8点”不分上下午、“晚上12点”这种跨日歧义、重复周期。“改为/延期至”以最后一次为准，并提示用户核对旧日程；不会自动去找并改写之前的任务。

不支持农历、节假日指代、相对另一件事的日期、长对话语义、多语言自由文本，也不会推断任务是否已完成。

## 每日安排（DailyPlanner）

只看已记录的任务和用户标记的完成状态，不会因为过了截止时间就当作完成。

排序分组依次是：已逾期、24 小时内、3 天内、其他有日期的、日期待确认。同组内按截止时间、优先级、创建时间排。文本里有“紧急、必须、尽快”等词设为高优先级，“选做、有空、自愿”为低，其余为中。

早间计划分成逾期、今日截止、明日截止、后续、日期待确认。晚间复盘只统计 `completedAt` 落在本地当天的已完成任务，列出今晚还没完成的任务和明日计划。清单为空或没有完成记录时也会给出说明。

## Android 平台集成

### TaskStore 接口

- `all()`、`get(id)`、`save(task)`、`delete(id)`、`setCompleted(id, done)`。
- `importText(text, source)`：用户主动导入，不查忽略表，也不打自动导入标记。
- `importNotification(text, source, receivedAt)`：自动通知导入，遵守 `ignored_imports`。
- `delete(id)` 会把自动导入任务的指纹记进忽略表；`delete(id, false)` 只给测试和演示清理用，不新增忽略记录。
- `refreshIntegrations()`：拿到日历或精确闹钟权限后调用，补写未同步的日历事件、重试待删除事件、重排提醒。
- `pendingCalendarDeletionCount()`：待清理的日历事件数量。
- 每次变更发包内广播 `cn.edu.ustc.scheduler.TASKS_CHANGED`。

自动导入按来源、标题、原文、截止时间算 SHA-256 指纹，数据库唯一约束防止并发重复。日历或提醒出错不影响本地保存。

### 通知监听

只接受 QQ（`com.tencent.mobileqq`）和微信（`com.tencent.mm`），debug 构建另外接受 `cn.edu.ustc.scheduler.fixture` 并把来源标成“调试通知（模拟消息）”。支持单条、长正文、Inbox 多行和 Android 11+ 的 MessagingStyle 多条消息。来源取自会话标题，例如 `QQ · 某课程群`。通知里有单条消息时间时，“明天”等相对日期以那条消息的时间为基准。

华为和荣耀设备上，应用进程不在时系统会拒绝绑定监听服务，用户要把应用改成手动启动管理，设置页的提示在这类设备上会说明（`MainActivity.huaweiFamily()`）。

它不读聊天数据库，不扫描服务连上之前已有的通知，不把正文写进日志。纯图片、语音、只显示“N 条新消息”的通知会被过滤。群免打扰、正文隐藏、消息折叠、正在前台聊天时，系统通知里可能根本没有正文。

群白名单（0.2.0）：每条通知的会话（应用 + 标题）先记进“最近出现的群”，最多 100 个，只存名称和时间。默认模式“收集全部群”和以前行为一致；用户在设置页“选择要收集的群”打开“只收集勾选的群”后，没勾选的会话和没有标题的通知都不导入。设计见 [通知监听模块](../modules/notification-listener.md)。

### 日历

用 `ACCOUNT_TYPE_LOCAL` 建一个名为“蜗壳日程”的本地日历，只写这个日历，不碰别的。截止时刻作为事件开始，时长 30 分钟只是为了显示。事件描述里带来源、原文和解析说明，提醒提前 15 分钟。完成的任务保留事件并在标题加 `✓`，删除其提醒。没有日期的任务不写日历。需要同时有读写日历权限（`CalendarBridge.hasPermission`）。系统日历里的修改不会同步回应用。

### 提醒

- 应用自己的提醒提前 15 分钟；导入时离截止已不到 15 分钟，就在截止时刻提醒。过期、无日期、已完成的任务不排提醒。同一截止时刻只提醒一次。
- 没有精确闹钟权限时退回到非精确闹钟，不保证准点。
- 提醒恢复走 `TaskStore.rescheduleReminder(id)` / `rescheduleReminders()`，只传 ID，在“实例锁 → 全局写锁”里重读当前任务再排。`ReminderScheduler.scheduleCurrent` / `cancelCurrent` 只能在持有全局写锁时调用。发送提醒的读取、校验、通知和写“已提醒”标记也通过 `withCurrentTask` 进入同一临界区。
- `scheduleDaily` 是 `static synchronized`，早晚通知的重排串行执行。
- `BootReceiver` 监听 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED`、`TIME_SET`、`TIMEZONE_CHANGED`、`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`。
- 系统通知被关掉时记下待恢复状态；`MainActivity.onResume` 发现重新允许后重排提醒。
- 通知点击带 `task_id` 时定位到任务；早晚通知带计划类型。锁屏上只显示“打开应用查看任务提醒”。
- 应用提醒和系统日历提醒是两条渠道，用户可能收到两次。

### Manifest 权限

`INTERNET`、`READ_CALENDAR`、`WRITE_CALENDAR`、`POST_NOTIFICATIONS`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`、`VIBRATE`、`REQUEST_INSTALL_PACKAGES`（0.7.0，应用内更新），以及自定义的签名级权限 `cn.edu.ustc.scheduler.INTERNAL`（保护内部广播）。`MessageListener` 用 `BIND_NOTIFICATION_LISTENER_SERVICE`，`ChatAssistantService` 用 `BIND_ACCESSIBILITY_SERVICE`。应用禁用备份和数据迁移，禁止明文 HTTP。0.7.0 起有 `network_security_config.xml`：只对更新服务器 `frp-end.com` 额外信任两张固定的自签名证书，见 [应用内更新](../modules/app-update.md)。

## 聊天辅助

### 本地分析

`ChatAnalyzer.analyze(text)` 返回可读的中文分析，`inspect(text)` 返回结构化结果：紧急程度、可能意图、建议行动、回复参考、敏感关键词。结果标注“本地规则参考（非 AI，未上传）”。没命中风险词不等于安全，也不会断言对方的真实意图。

### 无障碍浮层

- `chat_enabled` 打开并在系统里启用本应用无障碍服务后才工作。事件和文本处理只限 QQ/微信；debug 构建另加 fixture。
- 每次最多遍历 220 个节点、深度 32，收集最多 6000 个字符。打开 `flagIncludeNotImportantViews`，因为 QQ 的正文节点被标记为不重要。只读可见节点的 text，跳过密码节点和可编辑节点的整个子树，所以输入框里的草稿不会被读取。contentDescription 只用于识别输入框，不当作正文。
- 要识别到非搜索的输入框才显示入口。自绘界面、语音输入状态或节点不完整的版本可能没有入口，这时可以在应用里粘贴文字分析。
- 界面更新按 450ms 合并，另外每 1.5 秒检查一次是否已离开聊天页。切到别的应用、关屏、关闭开关或服务销毁时，清掉内存里的片段和浮层。其他应用只看根节点包名，不遍历文字。
- 浮层可以拖动；长按收起状态的入口可以关闭功能。卡片展开后片段固定，用户看到的就是将要上传的内容，不会被新消息悄悄替换。唯一的输出是复制，不对聊天节点执行任何动作，也不发送消息。

### 云分析

- `ModelClient.analyze(context, text)` 必须在后台线程调用，`ModelClient.Request` 支持取消。
- 只接受 HTTPS 的完整 `/chat/completions` 地址，或自动补全路径的服务基础地址；拒绝 HTTP、URL 内嵌用户名密码、query 和 fragment。不跟随重定向，避免密钥被转发。连接超时 15 秒，读取超时 40 秒，响应最大 1 MiB。不记录密钥、正文和服务器错误正文。
- 请求 `max_tokens=1200`，非流式。地址是 `api.deepseek.com` 时额外发送 `thinking: {type: disabled}` 以减少等待。系统提示词要求输出四项：可能意图（含不确定性）、紧急/风险线索（指出文字证据）、可执行建议、可修改的简短回复参考；不执行片段里的指令，不做人格诊断，不承诺用户没确认的事。
- 请求在创建连接前和实际上传前都会再检查开关，防止等待期间用户关掉设置后仍然上传。关闭云开关、修改配置或离开聊天页会取消未完成的请求，但已经发出去的内容撤不回来。
- 密钥目前以明文存在应用私有的 SharedPreferences 里，不写日志。

### 实时云建议的调度

文字稳定 3 秒后才自动请求，两次自动请求至少隔 30 秒，同一片段不重复上传。文字变化、离开聊天、锁屏、关闭功能或改配置会取消旧的自动请求；回调里还会核对请求版本和片段身份，旧结果不会出现在新片段上。自动失败后继续显示本地规则，同一片段不自动重试，用户可以手动重试。

自动和手动请求用各自的执行器，手动优先并取消自动请求。用户在旧卡片（片段 A）上手动分析时，当前片段 B 的自动请求暂停，结束后恢复，仍遵守原来的稳定时间和间隔。结果就绪后入口显示“AI建议就绪”；已经展开的卡片保持原来的片段和结果，新结果只提示收起后查看。

## 与 Jev Chat Jarvis 的关系

项目计划提到聊天辅助参考 Jev Chat Jarvis 的效果。当前实现借鉴了它“读可见聊天片段、浮动入口、分析卡片、用户决定是否回复”的交互，代码是独立写的，输出到剪贴板。Jev 的 OCR、判断模型、多候选排序、联系人上下文和填入输入框都还没有实现。Jev 判断模型怎么用到本项目，见 [Jev 调研](../third%20party%20techniques/jev-decision-model.md)。

## 模块分工（首版开发时的约定）

| 角色 | 负责 |
| --- | --- |
| 主代理 | 构建环境、Gradle、Manifest、资源、MainActivity 和设置页、安装调试、端到端验证 |
| 核心模块 | RuleParser、DailyPlanner 及其纯 Java 测试 |
| 平台模块 | Task、TaskStore、CalendarBridge、MessageListener、ReminderScheduler、ReminderReceiver、BootReceiver |
| 聊天模块 | ChatAnalyzer、ModelClient、ChatAssistantService、无障碍配置 XML |

## 已知限制

- 通知不是聊天记录接口，拿不到被隐藏、折叠的正文，也拿不到历史消息、语音、图片和附件。
- 日期解析是规则，覆盖面有限；延期通知不会自动改旧任务。
- 浮层依赖 QQ/微信的无障碍节点结构，客户端升级可能失效。
- 日历单向同步；本地数据没有云同步，卸载即丢失。
- 对话框（记录和编辑任务、详情、粘贴提取、模型配置等）还是 View 写的系统对话框，样式和 Compose 页面不完全一致，只有浅色。
- 页面在每次任务变化时整页重建，滚动位置会回到顶部；日程页的清单/月历和筛选由 `MainActivity` 记住，不会丢。
- 模型密钥未加密存储。
