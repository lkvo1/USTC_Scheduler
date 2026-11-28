# 当前架构

这份文档描述仓库里已经实现的代码，合并了原来的 `architecture.md`（接口约定）、`core-rules.md`（提取和安排规则）、`platform-integration.md`（Android 平台模块）和 `chat-assistant.md`（聊天辅助，2026-10-16 整个删除）。要做的新设计写在 [目标架构](target-architecture.md)，Kotlin 迁移的步骤写在 [Kotlin 迁移方案](kotlin-migration.md)，各功能模块的设计写在 [模块文档](../modules/README.md)。

## 0.19.0 的两端和数据边界

Android 由 Compose 和系统服务负责提醒、通知和日历。桌面服务位于 `:desktop:server`，只监听本机回环地址，向浏览器提供 React 页面和本地 API。两端共用 `:core:campus`、`:core:rules`、`:core:triage` 和 `:core:mail`。桌面使用独立 SQLite 数据库。

启用跨设备同步后，两端各向科大云盘的同一 WebDAV 资料库写一个 JSON 文件。共享模块中的 `Replica` 按字段合并修改，单独记录删除。各设备保存自己的同步基线和上次成功上传的摘要。单设备文件上限为 32 MiB。附件、登录会话、模型密钥和待识别图片留在各自设备。恢复桌面备份会暂停这台电脑的同步。[桌面数据与恢复](../web/desktop.md#数据与恢复)

## Android 概况

- 原生 Android，包名 `cn.edu.ustc.scheduler`，minSdk 26，targetSdk/compileSdk 35。字节码目标 Java 17。
- 0.2.0 起是 Kotlin 和 Java 混合工程：构建脚本改成 Kotlin DSL，依赖版本在 `gradle/libs.versions.toml`；引入了 AndroidX、Kotlin 2.1.21 和 Jetpack Compose。新功能用 Kotlin 写，旧的 Java 类原样保留。
- Gradle 模块：`:app`（应用）、`:core:rules`（纯 Java 规则，JVM 库）、`:core:campus`（统一身份认证、教务、第二课堂，0.3.0）、`:core:triage`（通知任务识别的三种方式，0.4.0）、`:core:mail`（只读 IMAP 读科大邮箱，2026-10-15）、`:core:designsystem`（Compose 主题和组件）、`:core:update`（应用内更新的清单、签名和下载，0.7.0）、`:tools:update-publisher`（发布更新的桌面工具，不进 APK）、`:fixture`（测试应用）。
- 主导航由今天（`feature.home`）、日程（`feature.schedule`）、课程（`feature.campus.CourseTab`）、设置（`feature.settings`）四个 Compose 页面组成。`feature.shell` 绘制导航，`feature.task` 提供记录表单和任务对话框，`MainActivity` 管理入口和各页回调。
- debug 构建另有一组真机检查类，由 `DeviceChecks` 按阶段分派。
- 本地规则可以完全离线运行；通知识别的 AI 接口和 Jev 是可选项，默认用关键词规则。
- 2026-10-16 删掉了聊天辅助（QQ/微信聊天页浮层、收件箱的沟通分析、聊天云分析），连同 `ChatAssistantService`、`ModelClient`、`ChatAnalyzer`、`LiveCloudThrottle` 和它们的设置。
- 0.13.0 起有后台任务（JobScheduler，每 2 小时），应用不打开也会同步校园数据和邮箱，并重连通知监听。
- 手机装好后独立运行，不需要电脑。

## 架构图

```mermaid
flowchart LR
    subgraph IN["输入"]
        QQN["QQ / 微信 / 其他应用<br/>系统通知"]
        SHARE["粘贴 / 系统分享<br/>选中文字"]
        USER["手动记录<br/>重复任务"]
    end

    subgraph APP["蜗壳日程（:app）"]
        ML["MessageListener<br/>通知监听 + 群白名单"]
        MA["MainActivity + Compose 页面<br/>今天 / 日程 / 课程 / 设置"]
        BG["BackgroundSyncService<br/>JobScheduler 每 2 小时"]
        CR["CampusRepository<br/>:core:campus"]
        MR["MailRepository<br/>:core:mail"]
        TRS["TriageService<br/>:core:triage + :core:rules"]
        RT["RecurringTasks"]
        TS[("TaskStore<br/>SQLite schema 5")]
        CB["CalendarBridge"]
        RS["ReminderScheduler"]
        RR["ReminderReceiver<br/>提醒 · 后台维护"]
        BR["BootReceiver"]
        DRIVE["DriveSync<br/>本机合并状态"]
    end

    DESK["桌面浏览器与本机服务<br/>React · Kotlin · SQLite"]
    subgraph NET["外部服务"]
        USTC["统一身份认证<br/>教务 · 第二课堂 · BB · 助教"]
        MAILS["科大邮箱 IMAP"]
        LLM["AI 接口 / Jev（可选）"]
        DAV["个人科大云盘<br/>WebDAV"]
    end

    subgraph SYS["Android 系统"]
        CP[("Calendar Provider<br/>“蜗壳日程”本地日历")]
        AM["AlarmManager"]
        NB["通知栏"]
    end

    QQN --> ML -->|judge| TRS
    SHARE --> MA -->|judgePasted| TRS
    USER --> MA
    MA --> RT
    BG --> CR
    BG --> MR
    BG -.->|重连| ML
    BR --> BG
    MR -->|judge| TRS
    TRS -->|importParsed*| TS
    CR -->|upsertExternal| TS
    RT -->|upsertExternal| TS
    MA --> TS
    CR --> USTC
    MR --> MAILS
    TRS -.-> LLM
    TS <--> DRIVE
    DRIVE <-.-> DAV
    DESK <-.-> DAV
    TS --> CB --> CP
    TS --> RS --> AM --> RR --> NB
    BR --> RS
```

图的源文件是 [diagrams/current-architecture.mmd](diagrams/current-architecture.mmd)，不支持 Mermaid 的查看器可以打开 [SVG 版](diagrams/current-architecture.svg)。

## 类和职责

| 类 | 模块 | 语言 | 做什么 |
| --- | --- | --- | --- |
| `MainActivity` | `:app` | Java | 导航（`ShellEmbed`：手机底部导航栏、平板侧边导航栏）、Snackbar 消息层和系统栏颜色；按页签呈现四个 Compose 页面；实现各页的回调接口，经 `TaskDialogs`（`feature.task`，Compose）打开任务表单、详情、删除确认和导入预览；权限请求和系统设置跳转；分享入口（直接打开记录表单的分析模式）和通知跳转。内容根 `shell` 承载对话框宿主和页面容器。已打开的课程页在切换页签时保留 |
| `feature.schedule.ScheduleModel`、`ScheduleScreen`、`ScheduleEmbed`、`TaskActions` | `:app` | Kotlin + Compose | 日程页：清单按到期时间分组（纯逻辑有单元测试）、月历复用 `CampusCalendarCard`；`TaskActions` 是今天和日程共用的任务回调 |
| `feature.task.RecordTaskDialog` | `:app` | Kotlin + Compose | 加号打开记录表单，手动记录可开启重复任务，选图识别后勾选日程并确认添加；系统分享文字可预览后保存 |
| `feature.settings.SettingsScreen`、`SettingsEmbed`、`SettingsActions`、`SystemStatus` | `:app` | Kotlin + Compose | 设置页分组列表；`SystemStatus` 读通知读取、日历、通知、准时提醒的状态，`missingSetup()` 给首页的“还差 N 步”卡片用；`LegacySettings` 清掉已删除功能留下的旧设置 |
| `feature.task.TaskDialogs`、`feature.shell.ShellEmbed` | `:app` | Kotlin + Compose | 任务的对话框和底部面板（记录、编辑、详情、删除、提取、过了截止），一次开一个；导航栏（手机底部、600dp 起侧边） |
| `feature.recurring.RecurringRule`、`RecurrenceParser`、`RecurringTasks`、`RecurringListActivity` | `:app` | Kotlin + Compose | 重复任务（0.12.0）：一句话识别规则，提前建未来 7 天内的每一次，设置里列出和停止，见 [重复任务](../modules/recurring-tasks.md) |
| `feature.home.HomeModel` | `:app` | Kotlin | 首页的纯逻辑：一句话总结、时间线、待确认、待办、明日概要，有 JVM 单元测试 |
| `feature.home.HomeScreen`、`HomeEmbed`、`HomeActions` | `:app` | Kotlin + Compose | “今天”页的界面、给 `MainActivity` 的入口和回调接口；`HomeEmbed.palette` 把设计令牌的颜色交给 Java 的标签栏 |
| `Task` | `:core:rules` | Java | 任务数据对象 |
| `TaskStore` | `:app` | Java | SQLite 存储，导入去重，日历和提醒同步，跨实例写锁 |
| `RuleParser` | `:core:rules` | Java | 从中文文本提取任务和截止时间 |
| `DailyPlanner` | `:core:rules` | Java | 按截止时间和优先级排列待办 |
| `MessageListener` | `:app` | Java | NotificationListenerService，只收“监听的应用”里选中的应用（默认 QQ、微信，debug 另收 fixture），遵守群白名单，交给 `TriageService` 判断 |
| `feature.listen.ListenApps`、`ListenAppsActivity` | `:app` | Kotlin + Compose | 监听哪些应用；应用名作为来源标签 |
| `campus.CasClient`、`EamsClient`、`ExamParser`、`YoungClient`、`CampusSync` | `:core:campus` | Kotlin | 用 TGC 换票据登录教务和第二课堂；课表、教学周、考试安排、第二课堂活动；`CampusSync` 依次跑各数据源，单个失败保留上次结果 |
| `campus.BbClient` | `:core:campus` | Kotlin | BB 登录（校外网关、统一身份认证）、按学期读作业、提交状态与可访问选课。课程页从 `BbLibrary` 读取当前学生的各项成绩，兼容 Original 学生成绩页。提醒同步的退路是日程表 |
| `campus.BbSubmission`、`feature.campus.BbSubmissionActivity` | `:core:campus`、`:app` | Kotlin | 课程里的学生表单复用 BB 会话，支持文本和系统文件选择器。提交次数和回执由学校确认。返回课程后重新读取提交状态。 |
| `feature.campus.CampusRepository`、`CasLoginActivity`、`CredentialVault`、`ExamTasks`、`BbCleanup` | `:app` | Kotlin（登录页是 View） | 校园同步的单线程入口（`StateFlow<CampusState>`，JSON 快照缓存）、WebView 登录、Keystore 加密保存 TGC 和学号密码、考试和 BB 作业变成任务、BB 上没有了的作业移除 |
| `campus.CasLogin` | `:core:campus` | Kotlin | 用学号密码登录统一身份认证（AES 加密密码后提交），给“过期后自动重新登录”用，见 [校园账号与数据源](../modules/ustc-sources.md) |
| `triage.TriageEngine`、`KeywordJudge`、`LlmJudge`、`JevJudge`、`JsonHttp` | `:core:triage` | Kotlin | 通知任务识别：关键词规则、AI 接口（OpenAI 兼容 / Anthropic / Gemini）、Jev（OpenRouter 或 TypeSafe 兼容网关） |
| `feature.triage.TriageService`、`TriageSettingsActivity`、`SecretStore` | `:app` | Kotlin + Compose | 识别设置、识别记录、加密保存 API 密钥和邮箱专用密码 |
| `mail.MailClient`、`ImapSession`、`Mime`、`MailText`、`TlsConnector` | `:core:mail` | Kotlin | 只读 IMAP：登录、`EXAMINE INBOX`、按 UID 增量搜索、只取正文部分；MIME 解码和正文清理，见 [邮箱日程](../modules/mail.md) |
| `feature.mail.MailRepository`、`MailImport`、`MailAccountActivity` | `:app` | Kotlin + Compose | 邮箱账号和同步，先过滤 BB 作业提交回执，其余新邮件交给 `TriageService` 再由 `importParsedNotification` 入库；设置里的“科大邮箱”页 |
| `feature.groups.GroupAllowlistPolicy` | `:app` | Kotlin | 群白名单的纯逻辑：模式判断、最近列表维护 |
| `feature.groups.GroupAllowlistStore` | `:app` | Kotlin | 群白名单存储（`group_allowlist`），给 Java 调用的 `@JvmStatic` 入口 |
| `feature.groups.GroupAllowlistActivity` | `:app` | Kotlin + Compose | 群白名单设置页 |
| `ui.theme.*`、`ui.components.*` | `:core:designsystem` | Kotlin + Compose | 颜色、字体、尺寸；大标题页、分组列表、开关行等组件 |
| `CalendarBridge` | `:app` | Java | 写 Calendar Provider，维护独立的本地日历 |
| `ReminderScheduler` | `:app` | Java | 用 AlarmManager 安排任务提醒和每日后台维护 |
| `ReminderReceiver` | `:app` | Java | 闹钟到点后发通知，记录已提醒 |
| `BootReceiver` | `:app` | Java | 开机、升级、改时间/时区、精确闹钟权限变化后重排提醒，并排上后台任务 |
| `feature.background.BackgroundSync`、`BackgroundSyncService`、`BackgroundPolicy` | `:app` | Kotlin | 后台任务（0.13.0）：JobScheduler 每 2 小时，校园和邮箱同步、通知监听重连，见 [通知监听](../modules/notification-listener.md#后台任务0130) |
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

### SQLite（schema 5）

| 表 | 内容 |
| --- | --- |
| `tasks` | 上面的字段，加 `event_duration`、`event_location`（活动时长和地点）、`import_key`（唯一，导入指纹）和 `notification_import`（是否来自自动通知）。索引 `tasks_due(completed, due_at)` |
| `pending_calendar_deletes` | 没有日历权限时删掉的任务，对应的事件 ID 留在这里，权限恢复后再删 |
| `ignored_imports` | 用户删掉的自动导入任务的指纹和删除时间，不存正文 |
| `import_aliases`、`imported_deliveries` | 保存导入别名和已处理内容的摘要，避免同一安排再次入库。云盘启用时另建 `cloud_replica` 保存合并状态。 |

### 设置（SharedPreferences `settings`）

| key | 类型 | 默认 | 用途 |
| --- | --- | --- | --- |
| `auto_import` | boolean | true | 是否从通知自动提取任务 |
| `morning_hour` / `evening_hour` | 旧版 int | — | 升级时清除这两个设置和旧计划闹钟 |
| `last_notification_at`、`notification_count`、`imported_count`、`last_reminder_at`、`listener_connected` | 计数/状态 | | 设置页显示用，不含正文 |

聊天辅助用过的 `chat_enabled`、`chat_status`、`cloud_enabled`、`cloud_live_enabled`、`model_endpoint`、`model_name`、`model_key`（明文密钥）已不再使用；`LegacySettings.clear` 在打开应用和升级（`MY_PACKAGE_REPLACED`）时把它们删掉。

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

### 其他 SharedPreferences

| 文件 | 内容 |
| --- | --- |
| `campus_prefs` | 校园同步的开关（`bb_enabled`、`tam_enabled`）和自动重新登录的状态（`auto_login_blocked`、`auto_login_error`） |
| `campus_vault` | `CredentialVault`：Keystore 加密的 `SOURCEID_TGC`，开启自动重新登录时还有学号密码 |
| `recognition_retry.db` | AI 等待重试和待用户确认的数据。每条内容 AES-GCM 加密。AI 首次失败后进入等待状态，系统后台任务使用 AI 按原接收时刻重试，成功后去重入库或等待手动确认 |
| `triage`、`triage_secrets` | 任务与图片识别的共享接口配置和识别记录。Keystore 加密的 API 密钥和邮箱专用密码（`SecretStore`） |
| `listen_apps` | 监听哪些应用 |
| `recurring` | 重复任务的规则（0.12.0），见 [重复任务](../modules/recurring-tasks.md) |
| `background_sync` | 后台任务上次运行的时间、各项结果和排任务失败的原因（0.13.0），只有状态词，不含账号数据 |

### 心情与休息（`wellbeing.db` 和 SharedPreferences `wellbeing`，2026-10-16）

`wellbeing.db` 和 `scheduler.db` 分开。版本 1 是 `mood_entries` 表，版本 2 加了 `worries` 表（`id`、`created_at`、`text` 加密、`state`、`task_id`、`resolved_at`），版本 3 加了 `path_plans`（按 `slot` 存，标题和问题加密，四个 0 到 10 的数）和 `path_experiments`（`task_id`、`slot`、`created_at`）。`mood_entries`：`id`、`at`、`kind`（DAY / MOMENT）、`energy`、`pleasantness`（+1 / -1，只写了回答时为 0）、`words`、`reasons`（`\u001F` 分隔）、`note`（用 Keystore 别名 `wellbeing_v1` 的 AES-GCM 密钥加密）。“删除全部心情数据”删库、删密钥。

| key | 类型 | 默认 | 用途 |
| --- | --- | --- | --- |
| `gentle_overdue` | boolean | true | 过了截止的任务写“昨天 23:59 截止”，点开先问怎么处理 |
| `check_in` | boolean | false | 首页的心情签到入口 |
| `evening_question` | boolean | false | 晚上签到时多问一个问题 |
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
    TR->>TR: 调用所选识别方式
    alt AI 暂时不可用
        TR-->>NLS: 返回待重试状态
        NLS->>NLS: AiRetries 加密保存，交给系统作业重试
    else 已得到结果
    TR-->>NLS: TriageResult（tasks 可能为空）
    NLS->>TS: importParsedNotification(tasks, text, source)
    TS->>TS: 计算指纹，查 ignored_imports 和唯一约束
    TS->>CB: sync(task)（有日历权限时）
    TS->>RS: 安排提前 15 分钟的提醒
    TS-->>NLS: 新任务数，发 TASKS_CHANGED 广播
    end
```

### 每日后台维护

`ReminderScheduler.scheduleMaintenance` 以次日零点为目标设置非精确闹钟。到点后补建重复日程、按需重连通知监听，再预约下一次维护。0.15.0 起取消了早间计划和晚间复盘推送。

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

首页和日程页使用 `DailyPlanner.sorted` 排列尚未完成的任务。

## Android 平台集成

### TaskStore 接口

- `all()`、`get(id)`、`save(task)`、`delete(id)`、`setCompleted(id, done)`。
- `importText(text, source)`：用户主动导入，不查忽略表，也不打自动导入标记；用内置关键词规则解析。
- `importParsedText(parsed, text, source)`：同样是用户主动导入，但任务已经由 `TriageService.judgePasted` 按“任务识别方式”提取好（粘贴框、分享和选中文字用它，保存的就是预览里的任务）。
- `importNotification(text, source, receivedAt)` / `importParsedNotification(tasks, text, source)`：自动导入（通知、邮件），遵守 `ignored_imports`；现在通知和邮件都先经 `TriageService.judge` 再走 `importParsedNotification`。
- `upsertExternal(...)`：外部数据源（BB、考试、助教、重复任务）按键更新；BB 传 `honorDeletions=false`，以 BB 为准。`removeExternal` 在 BB 完整同步后移除 BB 上已经没有的作业，不记入忽略表。
- `delete(id)` 会把自动导入任务的指纹记进忽略表；`delete(id, false)` 只给测试清理和 `removeExternal` 用，不新增忽略记录。
- `refreshIntegrations()`：拿到日历或精确闹钟权限后调用，补写未同步的日历事件、重试待删除事件、重排提醒。
- `pendingCalendarDeletionCount()`：待清理的日历事件数量。
- 每次变更发包内广播 `TaskStore.ACTION_CHANGED`（`cn.edu.ustc.scheduler.TASKS_CHANGED`）。

自动导入按来源、标题、原文、截止时间算 SHA-256 指纹，数据库唯一约束防止并发重复。2026-10-20 起所有导入（通知、邮件、粘贴、分享）存之前还查同名同时间（到分钟）的已有任务，有就跳过（`TaskMatch`、`findDuplicate`）。日历或提醒出错不影响本地保存。

重复任务（`feature.recurring`）：规则存在 SharedPreferences `recurring`，`RecurringTasks.sync` 只把未来 7 天内的每一次（没有就下一次）用 `upsertExternal` 建成普通任务，键 `repeat:<规则 id>:<日期>T<时刻>`；打开应用、回到前台、每日后台维护和开机时都会补建。见 [重复任务](../modules/recurring-tasks.md)。

### 通知监听

只接受“监听的应用”里选中的应用（`ListenApps`，默认 QQ `com.tencent.mobileqq` 和微信 `com.tencent.mm`），debug 构建另外接受 `cn.edu.ustc.scheduler.fixture` 并把来源标成“调试通知（模拟消息）”。支持单条、长正文、Inbox 多行和 Android 11+ 的 MessagingStyle 多条消息。来源取自会话标题，例如 `QQ · 某课程群`。通知里有单条消息时间时，“明天”等相对日期以那条消息的时间为基准。

华为和荣耀设备上，应用进程不在时系统会拒绝绑定监听服务，用户要把应用改成手动启动管理。设置页“后台运行”分组（0.13.0）由 `BackgroundHint` 按 `Build.MANUFACTURER` / `Build.BRAND` 给出本机品牌的做法（华为、荣耀、小米、OPPO、vivo、三星），并能申请不受电池优化限制。监听断开后，打开主界面、定期同步和每日后台维护都会经 `ListenerConnection` 请求重连。

它不读聊天数据库，不扫描服务连上之前已有的通知，不把正文写进日志。纯图片、语音、只显示“N 条新消息”的通知会被过滤。群免打扰、正文隐藏、消息折叠、正在前台聊天时，系统通知里可能根本没有正文。

群白名单（0.2.0）：每条通知的会话（应用 + 标题）先记进“最近出现的群”，最多 100 个，只存名称和时间。默认模式“收集全部群”和以前行为一致；用户在设置页“选择要收集的群”打开“只收集勾选的群”后，没勾选的会话和没有标题的通知都不导入。设计见 [通知监听模块](../modules/notification-listener.md)。

### 日历

用 `ACCOUNT_TYPE_LOCAL` 建一个名为“蜗壳日程”的本地日历，只写这个日历，不碰别的。事件从记录的时刻开始，有时长的活动使用其实际时长，其余默认显示 30 分钟。事件描述里带来源、原文和解析说明，提醒提前 15 分钟。完成的任务保留事件并在标题加 `✓`，删除其提醒。没有日期的任务不写日历。需要同时有读写日历权限（`CalendarBridge.hasPermission`）。系统日历里的修改不会同步回应用。

### 提醒

- 应用自己的提醒提前 15 分钟；导入时离截止已不到 15 分钟，就在截止时刻提醒。过期、无日期、已完成的任务不排提醒。同一截止时刻只提醒一次。
- 没有精确闹钟权限时退回到非精确闹钟，不保证准点。
- 提醒恢复走 `TaskStore.rescheduleReminder(id)` / `rescheduleReminders()`，只传 ID，在“实例锁 → 全局写锁”里重读当前任务再排。`ReminderScheduler.scheduleCurrent` / `cancelCurrent` 只能在持有全局写锁时调用。发送提醒的读取、校验、通知和写“已提醒”标记也通过 `withCurrentTask` 进入同一临界区。
- `scheduleMaintenance` 串行安排每日后台维护。
- `BootReceiver` 监听 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED`、`TIME_SET`、`TIMEZONE_CHANGED`、`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`。
- 系统通知被关掉时记下待恢复状态；`MainActivity.onResume` 发现重新允许后重排提醒。
- 点击带 `task_id` 的通知会定位到对应任务。锁屏上只显示“打开应用查看任务提醒”。
- 应用提醒和系统日历提醒是两条渠道，用户可能收到两次。

### Manifest 权限

`INTERNET`、`ACCESS_NETWORK_STATE`（0.13.0，带网络条件的后台任务）、`READ_CALENDAR`、`WRITE_CALENDAR`、`POST_NOTIFICATIONS`、`RECEIVE_BOOT_COMPLETED`、`SCHEDULE_EXACT_ALARM`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（0.13.0，“不受电池优化限制”）、`VIBRATE`、`REQUEST_INSTALL_PACKAGES`（0.7.0，应用内更新），以及自定义的签名级权限 `cn.edu.ustc.scheduler.INTERNAL`（保护内部广播）。`MessageListener` 用 `BIND_NOTIFICATION_LISTENER_SERVICE`，`BackgroundSyncService` 用 `BIND_JOB_SERVICE`；没有无障碍服务。应用禁用系统备份和数据迁移。明文 HTTP 仅对课程订阅使用的 `staff.ustc.edu.cn` 放行。0.7.0 起有 `network_security_config.xml`：只对更新服务器 `frp-end.com` 额外信任两张固定的自签名证书，见 [应用内更新](../modules/app-update.md)。

## 模块分工（首版开发时的约定）

| 角色 | 负责 |
| --- | --- |
| 主代理 | 构建环境、Gradle、Manifest、资源、MainActivity 和设置页、安装调试、端到端验证 |
| 核心模块 | RuleParser、DailyPlanner 及其纯 Java 测试 |
| 平台模块 | Task、TaskStore、CalendarBridge、MessageListener、ReminderScheduler、ReminderReceiver、BootReceiver |
| 聊天模块 | ChatAnalyzer、ModelClient、ChatAssistantService、无障碍配置 XML（2026-10-16 删除） |

## 已知限制

- 通知监听只处理系统通知提供的正文和图片。隐藏的消息、聊天历史和会话附件仍需在原应用中查看。
- 日期解析是规则，覆盖面有限；延期通知不会自动改旧任务。
- 系统日历只接收蜗壳写入的事件。启用个人云盘后，手机和电脑可以合并支持的日程与课程数据。只保存在本机的内容会随卸载清除。
- 心情与休息页（`WellbeingActivity`）的几个对话框和日期、时间选择器还是 View 写的系统对话框，靠 `AppDialog` 主题和 Compose 页面配色一致；主界面的对话框 2026-10-19 起都是 Compose。
- 首页、日程页各筛选及月历、设置页分别保存浏览位置。返回日程详情的上一级时可继续原来的浏览位置。
