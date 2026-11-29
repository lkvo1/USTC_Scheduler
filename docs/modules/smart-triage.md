# 智能分诊（任务识别）

## 负责什么

拿到一条消息（群通知、教务或 BB 推送、用户粘贴的文字）后，判断它是什么、跟用户有没有关系、有多急、该怎么提醒，并给出最终动作。

不负责：拿消息（通知监听、数据源模块）、执行动作（提醒、日历模块）。

技术调研和题目设计的完整版见 [Jev 判断模型调研](../third%20party%20techniques/jev-decision-model.md)。

## 现在（0.18.0）

通知是不是任务，由“设置 → 通知与网页 → 任务与图片识别”里选的模式决定，三种模式共用一套入库逻辑（去重、删除后抑制、写日历、提醒）。代码在 `:core:triage`（纯 Kotlin，可在电脑上测试），设置和调用入口在 `app/.../feature/triage/`。

```mermaid
flowchart LR
    N["MessageListener<br/>收到群通知"] --> S["TriageService.judge"]
    S --> M{"模式"}
    M -- 关键词规则 --> K["KeywordJudge<br/>RuleParser + 自定义词表"]
    M -- AI 接口 --> P{"预筛：有日期<br/>或任务词？"}
    M -- Jev --> P
    P -- 否 --> X["不上传，不导入"]
    P -- 是 --> C["LlmJudge / JevJudge"]
    C -. Jev 失败且允许回退 .-> K
    C -. AI 接口识别失败 .-> Q["本机加密留存，联网重试"]
    K --> T["TaskStore.importParsedNotification"]
    C --> T
```

| 模式 | 怎么判断 | 标题和日期从哪来 | 网络 |
| --- | --- | --- | --- |
| 关键词规则（默认） | 一句话里有任务关键词、没有排除词；默认还要求有日期 | `RuleParser` | 不联网 |
| AI 接口 | 把固定提示词“判断该通知是否是任务日程，并提取”、当前时间、教学周起始日和 JSON 格式要求连同通知原文发给模型 | 模型返回的 `title`、`due`、`priority`、`notes` | 用户填的接口 |
| Jev 判断模型 | 一次请求三道题：`is_task`（是非）、`category`（单选）、`urgency`（6 档打分）；`is_task` 的概率达到阈值才导入 | `RuleParser`（Jev 不输出文字） | 用户选的服务商 |

### 关键词规则

- 任务关键词和排除关键词可以编辑，默认值来自 `RuleParser.DEFAULT_TRIGGERS`、`DEFAULT_EXCLUDES`；清空某个列表时退回内置列表。
- “必须包含日期”默认打开。原来只要出现“开会”“准备”“完成”这类词就会建任务，“我在开会”也会变成待确认任务；打开后没有日期的句子不导入。
- 自定义日期正则（每行一个）用来认出规则不认识的写法，比如“月底前”。匹配上但换算不出具体时间时，任务照样导入，备注写“请手动确认”。设置页会标出编译不通过的正则。
- 教务同步过课表后，“第8周周三”按第 1 教学周的周一换算成具体日期（`RuleParser.Options.firstTeachingMonday`）。以前会被当成“最近的周三”。
- 内置的“已完成 / 已取消”“疑问句”过滤始终有效。

### AI 接口

| 协议 | 地址 | 鉴权头 |
| --- | --- | --- |
| OpenAI 兼容 | `{Base URL}/chat/completions`（Base URL 已经以它结尾时原样使用） | `Authorization: Bearer` |
| Anthropic | `{Base URL}/v1/messages` | `x-api-key`，`anthropic-version: 2023-06-01` |
| Google Gemini | `{Base URL}/v1beta/models/{模型}:generateContent` | `x-goog-api-key` |

文字通知、手动提取和订阅网页共用同一套接口配置。图片默认共用，也可以在同一页开启「图片单独选择模型」。升级保留原有模型和图片开关。选择「科大词元计划」或「自定义服务商」后，可以连接并获取账号可用的模型，在列表中搜索、选择，也可以手动填写模型名。选择完成后点击接口下方的「保存设置」。查询可用模型仅使用接口的模型列表，不发送通知或网页内容。

选择科大词元计划时，应用复用已有校园登录打开校方控制台。本人复制个人项目密钥，再点击导入，应用自动填入并查询授权模型。第三方应用管理接口的服务端凭据须由学校批准签发。校外接入见 [校园网络说明](webvpn.md)。[个人申请流程](https://llm.ustc.edu.cn/guide/application/) · [官方模型接口](https://llm.ustc.edu.cn/guide/api-usage/) · [学校应用接入说明](https://llm.ustc.edu.cn/guide/application-access/)

回复里允许夹带代码块或说明文字，取第一个 `{` 到最后一个 `}` 解析。`due` 只给日期时按 23:59，给不出或格式不对时导入为“日期待确认”。

### Jev

照搬 Jev Chat Jarvis 判断路由的服务商设置（`cn/app/.../core/Prefs.kt`）：

| 服务商 | 地址 | 路径 | 预设模型 |
| --- | --- | --- | --- |
| OpenRouter | `https://openrouter.ai/api` | `/alpha/decisions` | `typesafe/jev-1.13` |
| 博查 Jev（限时免费） | `https://jev.bocha.cn` | `/v1/systemone` | `bocha-jev-v1` |
| TypeSafe 官方 | `https://api.typesafe.ai` | `/v1/systemone` | `jev-latest` |
| Vercel AI Gateway | `https://ai-gateway.vercel.sh/typesafe` | `/v1/systemone` | `typesafe-ai/jev` |
| OpenCode Zen | `https://opencode.ai/zen` | `/v1/systemone` | `jev-1.13` |
| 自定义 | 用户填完整地址 | | 用户填写 |

两种路径的请求体相同（`model`、`state`、`questions`），返回都在 `answers` 里。地址和模型留空时用预设。阈值默认 0.5，可在 0.3 到 0.9 之间调。导入的任务备注里写“Jev：是任务 0.92 · 作业（0.80） · 紧急度 3.00/5”，紧急度 3.5 以上设为高优先级，1.5 以下为低优先级。

Jev 打开“跳过动作词”的规则抽取，每一句都是候选，所以导入时先取有日期的句子，没有再取带任务词的句子，都没有就用第一行生成一条“日期待确认”的任务。

### 共同规则

- 预筛（默认打开）：AI 和 Jev 只收到含日期或任务词的通知，闲聊不上传、不花钱。设置页上显示为反过来的开关“所有通知都交给 AI 判断”（Jev 模式写“交给 Jev”，默认关），打开后不预筛，没有日期和任务词的通知和邮件也发送，由模型决定是不是日程，每条都调用一次接口。存储仍是 `triage` 里的 `prefilter`，老用户的选择不变。被预筛挡下的通知在识别记录里写“没有日期和任务关键词，没有发送给…（可在「任务与图片识别」里改成所有通知都发送）”。
- 选择 AI 后，服务拒绝密钥、网络中断、返回内容无法解析等失败会保留待处理材料。自动来源处理成功后按既有规则去重，明确判断没有任务后结束。分享的文字恢复后到设置页的「重新识别」区确认，图片恢复后同样等待勾选。Jev 可继续选择失败时使用关键词。
- 网络：只允许 HTTPS，不跟随重定向，响应上限 1 MiB，连接 10 秒、读取 30 秒超时；AI 识别遇到 429、503、529 时同样进入后台重试。Jev 和模型列表等请求可在一次连接中短暂退避重试。错误信息只含状态码和响应前 120 字，不含密钥。
- 密钥用 Android Keystore 的 AES-GCM 密钥加密，存在 `triage_secrets`；其余设置在 `triage`，写入是同步的，避免监听进程读到旧设置。
- 识别记录：最近 30 条，只存时间、来源标签、模式、是否导入和原因，不存通知原文。
- 设置页的“试一试”用页面上尚未保存的设置判断一段文字，不入库；AI 和 Jev 模式会真的调用接口。

### 后台重试（0.17.0 起）

0.18.0 修正了旧版失败分支仍计算关键词并写入识别记录的问题。选择 AI 后，每轮只请求一次。超时、缺少配置、鉴权失败和无效回复均保留为未完成；识别记录显示「等待 AI 重试」。选择 Jev 时才可开启失败后使用关键词。已进入队列的 AI 输入在重试时直接送给 AI，沿用第一次接收的时间。「试一试」仅展示本次测试错误。

待重试原文、压缩图片和网页变化按条目加密在设备上。系统在有网络时调度，首次最早约 15 分钟后重试，连续失败延长至最多每 6 小时一次，实际时机取决于 Android。重试保留接收时刻供相对日期换算。通知来源权限、图片开关、邮箱账号和网页订阅会重新核对，删除或停用相关来源后停止处理该来源。设置页可清除等待队列。

### 手动选图添加日程（0.18.3 起）

在「记录任务 → AI 处理日程 → 图片处理」选择图片后，一次视觉模型请求返回图中的各项安排。模型使用选图时的北京时间和当时的教学周起点来理解「明天」或「第六周」。活动可保留地点和时长，只写了要做什么的事项保留为日期待确认。明确的空结果会结束这次导入。

图片先压缩并加密存入手机。识别成功后显示候选清单，默认都未勾选。可逐项选择或全选，点「添加所选」才写入日程，重复事项会跳过。关闭预览可稍后到「任务与图片识别 → 重新识别」继续，也可丢弃结果。接口失败时保留原图和选图时间，重试成功后清除原图并保存待确认结果。开启通知图片识别后，图片中的普通日程和重复安排也在这里勾选。

### 粘贴、分享和选中的文字

在「记录任务 → AI 处理日程 → 文字处理」可输入或粘贴通知，也可编辑从系统分享或选中文字带入的原文。点「提取并预览」按已保存的文字模型或规则识别。AI 失败时保存草稿。这个入口使用 `TriageService.judgePasted`，对文字判断有两处调整。

- 不预筛：文字是用户自己交来的，没有日期和任务词也发给 AI 或 Jev。比如“10月19日20点，中区体育馆体测”，以前因为没有动作词被关键词规则拦下。
- 关键词规则（包括 Jev 失败退回时）不要求日期：没写日期的任务照旧预览成“待确认截止时间”。

识别在单独的线程上做，按钮显示“正在识别…”；保存时把预览里的任务原样交给 `TaskStore.importParsedText`，不会再判断一次。没识别到时，关键词模式还是原来的提示，AI / Jev 模式显示识别记录里的原因。这次判断也记进“最近的识别记录”。

### 测试

- `:core:triage` 单元测试：关键词模式（必须含日期、自定义词表、自定义日期正则、无效正则、教学周换算）、三种 AI 协议的请求和解析、Jev 两种路径和阈值、预筛、粘贴文字跳过预筛并保留无日期任务、未配置 AI、401、读超时和无效 JSON 时保留错误并等待重试，Jev 按设置回退，HTTP 重试策略、拒绝明文地址。测试用本地假服务器。
- 真机：`scripts/test-triage-device.py` 在电脑上起一个假的 AI/Jev 服务，经 `adb reverse` 让平板访问（debug 包只对 127.0.0.1 放行明文），用 fixture 通知走真实的通知监听，逐个模式核对入库结果和服务器收到的请求。用法见 [真机检查手册](../testing/device-checks.md#任务识别方式)。

## 下一步设计

下面是完整的 Jev 分诊设计，0.4.0 只实现了其中的 `is_task`、`category`、`urgency` 三题和“概率达到阈值就导入”的策略。

### 管线

```mermaid
flowchart LR
    A["RawItem"] --> B{"规则预筛<br/>有任务语义？"}
    B -- 否 --> X["只进收件箱"]
    B -- 是 --> C["规则抽取<br/>日期 / 时刻"]
    C --> D{"Jev 可用？"}
    D -- 是 --> E["Jev 分诊<br/>一次请求六道题"]
    D -- 否 --> F["规则结果"]
    E --> G["决策策略"]
    F --> G
    G --> H["TriageResult"]
```

### 接口

```kotlin
data class TriageInput(
    val item: RawItem,
    val extraction: RuleExtraction,          // 来自 RuleParser
    val profile: UserProfile?,               // 年级、专业、本学期课程（来自教务）
    val openTasksFromSameSource: List<TaskSummary>,
)

data class TriageResult(
    val actionable: Boolean,
    val category: Category,                  // EXAM, HOMEWORK, GROUP_MEETING, CLASS_CHANGE, ...
    val urgency: Int,                        // 0..5
    val action: Action,                      // TODO_ONLY, CALENDAR, ALARM, POPUP_NOW, IGNORE
    val updatesTaskId: String?,              // 识别为某个旧任务的改期或取消
    val needsConfirmation: Boolean,          // 置信度不够，交给用户
    val source: Source,                      // RULES_ONLY 或 JEV
    val judgementId: String?,                // 指向 judgements 表里的原始概率
)

interface Triage {
    suspend fun triage(input: TriageInput): TriageResult
}
```

两个实现：`RuleTriage`（只用规则，离线兜底）和 `JevTriage`（调 Jev，失败时委托给 `RuleTriage`）。

### Jev 客户端

```kotlin
class JevClient(private val http: OkHttpClient, private val keyProvider: () -> String?) {
    suspend fun decide(state: JsonObject, questions: JsonObject): JevResponse
}
```

- `POST https://openrouter.ai/api/alpha/decisions`，模型 `typesafe/jev-1.13`。
- 只走 HTTPS，不跟随重定向，响应上限 1 MiB，超时 20 秒。
- 429、529 指数退避重试最多 3 次。
- 日志里不出现密钥和正文。
- 每次响应的 `usage.cost` 累加到设置页的费用统计。

### 题目集

六道题一次发：`is_actionable`（是非）、`category`（单选）、`applies_to_me`（是非）、`is_update_of`（单选，选项是同来源的未完成任务）、`urgency`（6 档打分）、`best_action`（单选）。题目用英文写，消息正文保留中文。题目和阈值放在 `assets/triage/questions-v1.json`，带版本号，判断记录里存题目版本。

### 决策策略

初始阈值，校准后调整：

| 条件 | 结果 |
| --- | --- |
| `is_actionable < 0.5` 或 `applies_to_me < 0.4` | 只进收件箱 |
| `category` 或 `best_action` 的 confidence < 0.6 | `needsConfirmation = true` |
| 规则没抽到日期 | 不设闹钟，只建待办并标“日期待确认” |
| `best_action = alarm` 且 `urgency ≥ 4` | 设系统闹钟（用户允许时） |
| `best_action = popup_now` | 立即高优先级通知 |
| `is_update_of` 选中某任务且概率 > 0.7 | 提示更新原任务，不直接覆盖 |

### 隐私

- 默认关闭，在设置“智能”组里单独打开。
- 上传前把人名、手机号、学号、邮箱替换成占位符。
- 打开时显示会上传的字段示例。

## 测试和验收

- `RuleTriage`、决策策略：JVM 单元测试。
- `JevClient`：用假的 HTTP 服务测请求格式、重试、超时、脱敏。
- 校准：`tools/jev/` 下的标注集（80 到 100 条）和脚本，统计每题命中率、紧急度误差、延迟和费用。
- 验收：校准集上“是否需要行动”和“类别”命中率达到团队目标（建议 85%），紧急度平均误差不超过 1 档。

## 待定

- 标注集从哪里来：测试群里人工构造，加上队员自愿提供的去标识化真实通知。
- 是否在本地缓存相同文本的判断结果（同一条通知被多个群转发）。
