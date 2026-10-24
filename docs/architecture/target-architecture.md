# 目标架构

这是 USTC Scheduler 下一阶段要做成的样子。现在已经实现的部分见 [当前架构](current-architecture.md)，开发顺序见 [plan.md](../../plan.md)。

## 要解决的问题

科大学生的日程散在好几个地方：教务系统里的课表和考试，BB 上的作业，QQ/微信课程群和课题组群里的通知，导师临时约的组会。应用要把这些收到一处，判断哪些是真正要紧的，自动写进日历、定好闹钟或弹窗，每天在首页给出总结、明日计划和待办清单。

## 分层

```mermaid
flowchart LR
    subgraph AUTH["账号"]
        direction TB
        CAS["USTC 统一身份认证<br/>WebView 登录"]
        VAULT[("Keystore 加密<br/>凭据与密钥")]
        CAS --- VAULT
    end

    WM["WorkManager<br/>定时同步"]

    subgraph SRC["① 数据来源"]
        direction TB
        S3["教务系统<br/>课表 / 考试"]
        S4["BB 平台<br/>作业 / 公告"]
        S1["指定 QQ / 微信群<br/>通知监听"]
        S5["手动 / 分享 / 粘贴"]
    end

    subgraph PIPE["② 理解管线"]
        direction TB
        NORM["规范化<br/>RawItem"] --> PRE["本地预筛<br/>与日期抽取"] --> JEV["Jev 分诊<br/>类别 / 紧急度 / 动作"] --> POLICY["决策策略<br/>阈值与兜底"]
    end

    DB[("③ 本地数据（Room）<br/>原始消息 · 任务 · 课程<br/>判断记录 · 动作记录")]

    subgraph ACT["④ 动作执行"]
        direction TB
        A1["系统日历"]
        A2["应用提醒<br/>AlarmManager"]
        A3["系统闹钟<br/>AlarmClock"]
        A4["高优先级通知<br/>全屏提醒"]
    end

    subgraph UI["⑤ 界面"]
        direction TB
        U1["首页<br/>今日总结 · 明日计划 · 待办"]
        U2["日程<br/>周视图课表 + 任务"]
        U3["收件箱<br/>消息与判断 · 待确认"]
        U4["设置<br/>账号 · 群白名单 · 模型"]
    end

    LLM[("可选文本模型<br/>总结润色")]

    CAS --> S3
    CAS --> S4
    WM --> S3
    WM --> S4
    S1 & S3 & S4 & S5 --> NORM
    POLICY --> DB
    DB --> ACT
    DB --> UI
    U1 -.-> LLM
```

源文件是 [diagrams/target-architecture.mmd](diagrams/target-architecture.mmd)，[SVG 版](diagrams/target-architecture.svg)。

### ① 数据来源

每个来源实现同一个接口，输出统一的 `RawItem`：

```kotlin
interface SourceAdapter {
    val id: String                       // "qq_group" / "eams" / "bb" ...
    suspend fun fetch(since: Instant): List<RawItem>   // 拉取型来源
}

data class RawItem(
    val sourceId: String,        // 来源 + 外部 ID，用来去重
    val channel: String,         // qq_group / wechat_group / eams / bb / manual
    val label: String,           // 群名、课程名
    val text: String,
    val receivedAt: Instant,
    val structured: Map<String, String> = emptyMap()   // 教务、BB 已经结构化的字段
)
```

| 来源 | 方式 | 说明 |
| --- | --- | --- |
| QQ/微信群通知 | `NotificationListenerService`（已有） | 新增群白名单：设置页列出最近出现过的会话标题，用户勾选要收集的群 |
| 教务系统 | CAS ticket 登录后调 JSON 接口 | 课表和教学周已有 pyustc 参考实现，考试接口要自己找 |
| BB 平台 | CAS 登录后解析网页 | 需要实测，见 [pyustc 调研](../third%20party%20techniques/pyustc-ustc-services.md) |
| 手动 | 表单、分享、选中文字（已有） | 科研课题、导师口头安排走这里 |

教务和 BB 的数据本身已经结构化（课程名、时间、截止时间），可以跳过 Jev，直接按规则生成课程和任务。

### 账号

用 WebView 打开统一身份认证登录页，用户自己登录，应用只取 `SOURCEID_TGC` Cookie，用 Android Keystore 加密保存。需要访问教务或 BB 时用它换 ticket。凭据失效时，首页提示重新登录，不在后台反复尝试。0.9.0 起用户可以选择保存学号密码（同样加密），凭据失效时在后台登录一次；密码被拒、要验证码或短信验证就停下，等用户手动登录。

### ② 理解管线

1. 规范化：统一时区、去掉多余空白和表情、按 `sourceId` 去重。
2. 本地预筛和日期抽取：沿用 `RuleParser`。没有任务语义的消息只进收件箱。
3. Jev 分诊：一次请求问类别、是否需要行动、是否和我有关、是否是旧任务的更新、紧急度、建议动作。题目设计见 [Jev 调研](../third%20party%20techniques/jev-decision-model.md)。没有配置 Jev 或请求失败时跳过这一步。
4. 决策策略：确定性代码根据规则结果、Jev 概率和用户设置决定动作；置信度不够的进入“待确认”。

### ③ 本地数据

从手写 SQLite 迁到 Room。新增的表：

| 表 | 内容 |
| --- | --- |
| `raw_items` | 收到的原始消息（可设置保留天数），来源、标签、时间 |
| `tasks` | 沿用现有字段，加 `category`、`urgency`、`origin_item_id`、`status`（待确认 / 待办 / 完成 / 忽略） |
| `courses`、`course_sessions` | 课表和每次上课的时间地点 |
| `judgements` | 每次 Jev 判断的原始概率、题目版本、费用 |
| `actions` | 每个任务实际执行过的动作（日历事件 ID、闹钟、通知），方便撤销 |

迁移时保留现在 schema 3 的数据和 `ignored_imports` 规则。

### ④ 动作执行

| 动作 | 实现 | 什么时候用 |
| --- | --- | --- |
| 写日历 | Calendar Provider（已有） | 有明确时间的考试、组会、作业截止 |
| 应用提醒 | AlarmManager（已有） | 默认提前 15 分钟，可按类别配置 |
| 系统闹钟 | `AlarmClock.ACTION_SET_ALARM` | 考试、早课、早上的组会；用户在设置里打开后才自动定 |
| 高优先级通知 | 高重要度通知渠道，必要时用全屏 intent | 两小时内必须处理的事 |
| 待办 | 只进列表 | 没有时间或不确定的事 |

所有自动动作都记到 `actions` 表，任务被删除或改期时一并撤销或更新。

### ⑤ 界面

最初的设想是参考 iOS 的视觉语言。2026-10-19 改为 Material 3 加自己的配色（“蜗壳 · 生长纹”：苔绿、地衣、蜂蜜色），导航、控件和对话框都用 Android 标准件，手机和平板都适配（600dp 起侧边导航）。界面层已经全部用 Jetpack Compose 重写，主题和组件在 `:core:designsystem`，设计决策见 [界面与设计系统](../modules/ui-design.md) 和仓库根目录的 `DESIGN.md`。

| 页面 | 内容 |
| --- | --- |
| 首页 | 顶部日期和一句话总结；“今天”卡片（课程、截止、组会按时间排）；“需要你确认”卡片；“明日计划”；待办清单 |
| 日程 | 周视图课表叠加任务和考试，点开看原文和来源 |
| 收件箱 | 所有收集到的消息，按来源分组，显示 Jev 的类别和紧急度，可以一键转任务或忽略 |
| 设置 | 统一身份认证、群白名单、Jev 与文本模型配置、提醒偏好、权限状态、费用统计 |

## 关键流程

### 群里来了一条组会通知

```mermaid
sequenceDiagram
    participant G as 课题组 QQ 群
    participant N as 通知监听
    participant P as 理解管线
    participant J as Jev（OpenRouter）
    participant D as 本地数据
    participant A as 动作执行
    participant U as 用户
    G->>N: “明早9点组会，每人汇报本周进展”
    N->>N: 群在白名单内？
    N->>P: RawItem
    P->>P: 规则抽取：明天 09:00
    P->>J: state + 分诊题目
    J-->>P: group_meeting · 紧急度 4 档 · alarm
    P->>D: 任务 + 判断记录
    D->>A: 写日历，提前 15 分钟提醒，08:00 设闹钟
    A-->>U: 通知“已为你加入明早 9:00 组会”
```

### 每天早上

```mermaid
sequenceDiagram
    participant W as WorkManager
    participant S as 教务 / BB 适配器
    participant D as 本地数据
    participant R as 总结生成
    participant U as 首页 / 通知
    W->>S: 06:30 同步课表、作业、考试
    S->>D: 新增或更新课程与任务
    W->>R: 07:50 生成今日计划
    R->>D: 读取今天和明天的课程、任务、待确认项
    R->>R: 规则排序（可选 Jev 打分、文本模型润色）
    R-->>U: 08:00 早间通知，首页卡片更新
```

## 技术选型建议

| 方面 | 现在（0.13.0） | 建议 |
| --- | --- | --- |
| 语言 | Kotlin 为主，`MainActivity`、`TaskStore`、日历、提醒、通知监听和 `:core:rules` 仍是 Java | 旧 Java 类在重构对应模块时再改写，纯规则类保留 Java |
| 界面 | 全部页面和对话框是 Compose 加 `:core:designsystem`（Material 3），只有统一身份认证登录页故意用 View 承载 WebView，心情与休息页还有几个 View 对话框 | 把剩下的 View 对话框换掉 |
| 存储 | 手写 SQLite（schema 3），设置在 SharedPreferences，校园数据是 JSON 快照 | Room，写迁移保留旧数据 |
| 后台 | 提醒用 AlarmManager；0.13.0 起同步用平台 JobScheduler（每 2 小时，要有网络），没有引入 WorkManager | 先在国产系统真机上看 JobScheduler 够不够用，再决定要不要换 WorkManager |
| 网络 | `HttpURLConnection`，自写 `CookieJar`，各客户端在纯 JVM 模块里，对着本地假服务器测试 | 需要统一重试和缓存时再考虑 OkHttp |
| 密钥 | Android Keystore AES-GCM（`CredentialVault`、`SecretStore`、心情记录用的 `WellbeingCipher`） | 保持 |
| 依赖注入 | 无，单例 `object` 加手动构造 | 规模变大后再考虑 Hilt |

0.2.0 引入了 AndroidX、Kotlin 和 Compose，minSdk 仍是 26。迁移步骤和依赖版本见 [Kotlin 迁移方案](kotlin-migration.md)，各模块的详细设计见 [模块文档](../modules/README.md)。

## 隐私和合规

- 所有数据默认只在手机上。上传给 Jev 或文本模型的内容由用户开关控制，上传前去掉人名、手机号和学号。
- 只收集白名单里的群，其他群的通知不处理、不保存。
- 不读 QQ/微信数据库，不 hook，不自动发消息，不碰支付相关界面。
- 统一身份认证只用用户本人账号，凭据加密存在本机。
