# Jev 判断模型调研与接入设计

调研日期：2026-10-09。来源见文末。

## “Jev”指的是什么

“Jev”有两层含义，容易混淆：

1. Jev Chat Jarvis（仓库 `jev-chat/jev-chat-jarvis`，MIT 协议）：一组聊天辅助应用。安卓国内版“Jev 聊天助手”在 2026-10-05 发布 v1.7，海外版 Jev for WhatsApp 在 2026-10-06 发布 v0.1.0 预览版。另有 Windows、macOS、iOS 键盘版。`plan.md` 里说“聊天辅助功能可以参考 Jev Chat Jarvis 的效果”，指的是这组应用。
2. Jev 判断模型：TypeSafe 公司的结构化决策模型，型号 `typesafe/jev-1.13`（版本快照 `jev-1.13-20260917`，别名 `~typesafe/jev-latest` 指向最新版），通过 OpenRouter 的 Decisions API 调用。上面那组应用的核心就是它。

本文说的“Jev 技术”指第二层：用 Jev 判断模型做分类、打分和是非判断，并借鉴 Jev Chat Jarvis 的工程做法。

## Jev 判断模型能做什么

Jev 不生成文字。调用方给它一段应用状态（`state`，任意 JSON）和若干道题（`questions`），它对每道题返回带概率的结构化答案，不返回理由或自由文本。

### 接口

```http
POST https://openrouter.ai/api/alpha/decisions
Authorization: Bearer <OpenRouter API key>
Content-Type: application/json

{
  "model": "typesafe/jev-1.13",
  "state": { ... },
  "questions": {
    "<题目名>": { "type": "noul" | "choice" | "score", "instructions": "...", "criteria": ... }
  }
}
```

这个接口和 OpenAI 风格的 `/chat/completions` 不兼容，现有的 `ModelClient` 不能直接复用，要单独写客户端。只需要一个 OpenRouter API key，不用另开 TypeSafe 账号。

### 三种题型

| 类型 | 用途 | criteria 写法 | 返回 |
| --- | --- | --- | --- |
| `noul` | 是非题 | 可选，`{"true": "...", "false": "..."}` | `{"type":"noul","noul":0.0~1.0}`，即“是”的概率 |
| `choice` | 单选 | 必填，`{"key": "描述"}`，最多 255 项 | `{"type":"choice","choice":"key","probabilities":{...},"confidence":0~1}` |
| `score` | 分档打分 | 必填，有序数组，2 到 10 档，每档写具体情景而不是“轻微/严重”这种抽象程度 | `{"type":"score","score":加权位置,"legend":{...},"probabilities":{...},"confidence":0~1}` |

响应里还有 `usage`（`input_tokens`、`output_tokens`、`cost`，单位美元）和 `provider`。

### 限制和成本

- 上下文 32,000 token，state 和题目一起算。
- 只按输入 token 计费，输出免费。具体单价以 OpenRouter 模型页为准。
- Jev Chat Jarvis 的实测：一次请求 7 道题，约 900 ms，约 1000 输入 token，约 0.00004 美元。这是他们的数据，我们的题目和状态长度不同，需要自己测。
- 错误码：401 密钥错误，422 请求体不合法，429 限流，529 服务过载。429 和 529 应该指数退避重试，最多 3 次。
- 路径里有 `/alpha/`，接口可能还会变。

### Jev Chat Jarvis 总结出的用法

- 题目的 `instructions` 和 `criteria` 用英文写，模型主要用英文训练，中文效果明显差一些。`state` 里的聊天内容保留中文原文，不要翻译。唯一例外是候选回复排序题，选项本身就是中文原文。
- 一次请求把所有题一起发（他们称为 speculative fan-out），省时间也省钱。
- 题目之间不能互相矛盾。他们实测过“该不该马上给出具体内容”给出 0.77，而“最佳动作”却选了“先翻聊天记录” 0.60，两题打架，后来通过改写措辞和标注集解决。
- 用人工标注集做校准（他们要求不少于 25 条，危险等级覆盖 0 到 9 全部档位），统计每道题的命中率、打分题的平均绝对误差、平均置信度、延迟和总花费。
- OpenRouter 文档建议：置信度低的时候交给人来判断。

## Jev Chat Jarvis 的工程做法

国内版安卓工程（Kotlin，传统 View，minSdk 30）的结构值得参考：

- 先判断，后写字。流程是“读取屏幕上的对话 → Jev 判断意图、风险和该怎么回 → 另一个模型起草几条回复 → Jev 给候选排序 → 用户点一下填进输入框”。从不自动发送。
- 模型客户端分三路：`JudgeClient`（判断）、`ReplyClient`（生成回复）、`VisionClient`（视觉，给 OCR 用），各自配置。
- 采集层按应用分发：每个聊天应用一个适配器（`ChatAppAdapter`），服务按前台包名查表。适配器返回 `null` 表示不在聊天窗口，返回空列表表示在聊天窗口但节点树里没有正文，只有后者才启用截图 OCR 兜底（ML Kit 中文离线模型）。截图限频至少 1 秒，失败后退避到 30 秒封顶。
- `NewMessageGate`：只有对方发来新消息时才重新分析，滚动看历史不触发。判断和生成各有 30 秒超时，可以重试。
- 联系人知识库放在本地 JSON（笔记、联系人、按联系人分的记录），写入用“先写 .tmp 再改名”的原子方式。不自动建档，历史上下文默认关闭。
- 硬约束：不 hook、不改目标应用、不读它的数据库；只读无障碍服务正常能拿到的内容；不碰转账、红包、收款码界面；密钥不进日志、不进代码仓库。
- 他们记录的 QQ 9.3.50 节点：正文 `com.tencent.mobileqq:id/mjn`，群昵称 `id/mjq`，标题 `id/371`，输入框 `id/input`。QQ 整个聊天都在 `SplashActivity` 里，不能按 Activity 判断是否在聊天页。我们测的是 QQ 9.3.60，ID 是否相同需要复核。
- 他们在 README 里提醒：在 QQ 等第三方应用里使用这类助手可能违反该应用的用户协议，账号有被限制的风险。

## 0.4.0 已经实现的部分

设置页“任务识别方式”里的 Jev 模式按 Jev Chat Jarvis 判断路由的设置实现（`cn/app/src/main/java/com/jev/probe/core/Prefs.kt`、`jev/JudgeClient.kt`、`jev/HttpJson.kt`，仓库提交 `fdf8d28`，2026-10-06）：

- 服务商和 Jev Chat 一样有六个选项：OpenRouter（`/alpha/decisions`，`typesafe/jev-1.13`）、博查 Jev（`https://jev.bocha.cn`，`/v1/systemone`，`bocha-jev-v1`，限时免费）、TypeSafe 官方（`https://api.typesafe.ai`，`jev-latest`）、Vercel AI Gateway（`typesafe-ai/jev`）、OpenCode Zen（`jev-1.13`）和自定义完整地址。`/v1/systemone` 和 `/alpha/decisions` 的请求体都是 `model`、`state`、`questions`，返回都在 `answers` 里。
- 网络层照 `HttpJson`：Bearer 密钥，429/529 指数退避最多 3 次，其他 4xx 不重试，错误信息只带状态码和响应前 120 字；访问 OpenRouter 时带 `HTTP-Referer` 和 `X-Title`。
- 只发三道题：`is_task`（noul）、`category`（choice，9 类）、`urgency`（score，6 档）。题目英文，`state.message.text` 保留中文原文，另带 `now` 和规则抽出的候选（标题、截止时间）。
- `is_task` 的概率达到阈值（默认 0.5）才导入；Jev 不写文字，标题和日期仍由规则提取。
- 还没做：`applies_to_me`、`is_update_of`、`best_action`，待确认队列，费用统计，校准集。

代码在 `core/triage/src/main/kotlin/cn/edu/ustc/scheduler/triage/Triage.kt` 的 `JevJudge`，设计和测试见 [智能分诊](../modules/smart-triage.md)。

## 用在 USTC Scheduler 上

我们要解决的问题是“从一堆群消息、教务和 BB 通知里，判断哪些是紧要的日程和任务，以及该怎么提醒”。这正好是分类和打分，Jev 合适；但它不会抽取日期，也不会写总结，所以要和现有的规则、可选的文本模型配合。

### 分工

| 环节 | 谁来做 | 原因 |
| --- | --- | --- |
| 去掉验证码、广告、纯闲聊 | 本地规则（RuleParser 的现有过滤） | 免费、离线，能减少一大半请求 |
| 抽取日期、时间、地点 | 本地规则；规则失败时可选文本模型 | Jev 只回答选择题，不输出文本 |
| 判断类别、紧急度、是否和我有关、是否是旧任务的更新、该采取什么动作 | Jev | 结构化、带概率，便宜，延迟约 1 秒 |
| 根据判断决定写日历、定闹钟、弹窗 | 应用里的确定性策略代码 | 动作要可预测、可解释 |
| 每日总结、明日计划的文字 | 模板为主，可选文本模型润色 | 同上，Jev 不生成文字 |
| 聊天浮层的回复参考 | 文本模型生成，Jev 排序 | 照搬 Jev Chat 的“先判断后写字” |

### 通知分诊流程

```mermaid
flowchart LR
    RAW["原始消息<br/>群通知 / 教务 / BB / 手动"] --> PRE{"本地预筛<br/>有任务语义？"}
    PRE -- 否 --> DROP["只进收件箱<br/>不打扰"]
    PRE -- 是 --> EXT["规则抽取<br/>日期 / 时刻 / 地点"]
    EXT --> JEV["Jev 分诊<br/>一次请求多题"]
    JEV --> POL{"策略<br/>置信度够吗？"}
    POL -- 够 --> ACT["自动执行<br/>日历 / 闹钟 / 弹窗 / 待办"]
    POL -- 不够 --> ASK["进“待确认”<br/>由用户一键决定"]
    JEV -. 网络失败 / 未配置 .-> FALL["退回纯规则结果"]
    FALL --> POL
```

### state 示例

只放判断需要的最少信息。人名、手机号、学号这类字段在上传前替换成占位符。

```json
{
  "user": {
    "role": "undergraduate",
    "grade": 2024,
    "major": "计算机科学与技术",
    "courses_this_term": ["数据结构", "概率论与数理统计", "大学物理B"],
    "research_group": "某实验室（用户手动填写）"
  },
  "message": {
    "channel": "qq_group",
    "group_label": "数据结构2026秋",
    "sent_at": "2026-10-09T20:15:00+08:00",
    "text": "第三次作业截止时间改为下周一晚上十点，请大家提交到BB"
  },
  "rule_extraction": {
    "due_at": "2026-10-13T22:00:00+08:00",
    "due_confidence": "explicit",
    "notes": ""
  },
  "open_tasks_from_same_source": [
    {"id": "t1", "title": "第三次作业", "due_at": "2026-10-10T22:00:00+08:00"}
  ]
}
```

### 题目集草案

题目用英文写。下面是第一版，需要用标注集校准后再定稿。

```json
{
  "is_actionable": {
    "type": "noul",
    "instructions": "Does this message ask the reader to do something, attend something, or meet a deadline? Pure chat, thanks, and announcements that need no action are false.",
    "criteria": {
      "true": "There is a concrete action, event, or deadline for some readers of this group.",
      "false": "Chat, emoji, thanks, questions to others, or information that needs no action."
    }
  },
  "category": {
    "type": "choice",
    "instructions": "What kind of academic notice is this? Pick the single best fit.",
    "criteria": {
      "exam": "An exam, quiz, or midterm: time, room, seat, or scope.",
      "homework": "An assignment, lab report, or project with a submission deadline.",
      "group_meeting": "A research group meeting, seminar presentation, or advisor meeting.",
      "class_change": "A class is cancelled, moved, rescheduled, or changes room.",
      "registration": "A sign-up, form, survey, or application with a deadline.",
      "lecture_or_event": "A talk, competition, or campus event the reader may choose to attend.",
      "admin_notice": "An administrative announcement such as fees, dorm, or policy.",
      "research_task": "A research topic, data, or code task assigned to group members.",
      "other": "None of the above."
    }
  },
  "applies_to_me": {
    "type": "noul",
    "instructions": "Given the user's role, grade, major, and course list in state, does this message apply to this user? If the message targets a group the user is not in, answer false."
  },
  "is_update_of": {
    "type": "choice",
    "instructions": "Is this message an update (new time, new place, cancellation) of one of the open tasks listed in state? Choose none if it is a new item.",
    "criteria": {
      "none": "A new item, not an update of any listed task.",
      "t1": "第三次作业（截止 2026-10-10 22:00）"
    }
  },
  "urgency": {
    "type": "score",
    "instructions": "How soon and how strongly must the user act? Use the current time in state and the extracted due time.",
    "criteria": [
      "No action needed, or the item is purely optional information.",
      "Optional event or task more than a week away; missing it has little cost.",
      "Required task due in more than three days.",
      "Required task due within three days, or an exam within two weeks.",
      "Required task due within 24 hours, a group meeting today, or an exam within three days.",
      "Must act within two hours: a meeting or exam starts soon, or a room change for a class today."
    ]
  },
  "best_action": {
    "type": "choice",
    "instructions": "Which reminder action fits this item best? Ignore whether the user has already seen it.",
    "criteria": {
      "todo_only": "Add to the to-do list without a timed reminder.",
      "calendar_event": "Create a calendar event with a normal reminder before it.",
      "alarm": "Set a loud alarm because missing the time has a high cost, such as an exam or an early meeting.",
      "popup_now": "Show a heads-up notification right away because it needs attention within hours.",
      "ignore": "Do not add anything."
    }
  }
}
```

`is_update_of` 的选项从数据库里同一来源的未完成任务动态生成，键是任务 ID，值是任务标题和截止时间。这可以补上现在“延期通知不会自动改旧任务”的缺口：概率高时提示用户“这条看起来是第三次作业的改期，要更新吗？”。

### 决策策略

Jev 返回的是概率，最后的动作由我们自己的代码决定，阈值写在配置里，校准后调整。初始建议：

- `is_actionable < 0.5` 或 `applies_to_me < 0.4`：只进收件箱，不提醒。
- `category` 或 `best_action` 的 confidence 低于 0.6：放进“待确认”，首页显示一张卡片让用户一键确认或忽略。
- 规则没抽到日期：无论 Jev 怎么说都不设闹钟，只建待办并标“日期待确认”。
- `best_action=alarm` 且 `urgency` 至少第 4 档：在截止前设系统闹钟（需要用户在设置里允许“自动定闹钟”）。
- `best_action=popup_now`：立即发高优先级通知。
- `is_update_of` 选中某任务且概率超过 0.7：提示更新原任务，不直接覆盖。

每次判断的原始概率存进数据库，界面上可以展示“为什么提醒你”：规则抽到的时间、Jev 选的类别和紧急度。Jev 不给理由，解释只能靠这些结构化结果和原文。

### 首页总结也能用 Jev

每天早上把当天和明天的任务列表放进 state，对每项问一道 `score` 题“今天投入时间的优先级”，再用模板拼出“今日最重要的三件事”。开了文本模型的用户，可以把排序结果交给文本模型写成一段自然的话。没有网络时退回现在 `DailyPlanner` 的规则排序。

### 聊天浮层的升级

照搬 Jev Chat 的题目思路（字面意思还是话里有话、真实意图、对话紧张程度、该不该给实质内容、下一步动作），把现在 `ChatAnalyzer` 的关键词规则换成 Jev 判断，再用文本模型生成 2 到 3 条回复，由 Jev 排序。仍然只复制或填入输入框，不发送。

## 安卓端实现要点

- 新增 `JevClient`，沿用 `ModelClient` 的安全做法：只用 HTTPS，不跟随重定向，限制响应大小，日志里不出现密钥和正文。429/529 退避重试最多 3 次，超时 20 秒。
- 请求放在 WorkManager 任务里批量做，不在通知回调线程里同步调用。同一来源短时间内的多条消息合并成一次请求。
- Jev 未配置、没网或失败时，管线退回纯规则结果，功能不中断。
- 密钥用 Android Keystore 加密保存，不再明文放在 SharedPreferences。
- 设置页单独有“启用 Jev 智能分诊”开关，默认关闭；打开时明确告诉用户哪些字段会发给 OpenRouter 和 TypeSafe。
- 每次请求的 `usage.cost` 累计显示在设置页，用户能看到花了多少钱。

## 校准计划

1. 从测试群和公开课程群收集 80 到 100 条通知，去掉个人信息，人工标注类别、是否需要行动、紧急档位和期望动作。至少覆盖考试、作业、组会、调课、报名、讲座、行政通知和闲聊。
2. 写一个电脑端脚本（参照 Jev Chat 的 `calibrate.py`，标准库即可），串行跑完标注集，统计每题命中率、紧急度平均绝对误差、置信度分布、延迟和费用。
3. 改写和真实标注冲突最多的题目，重复到命中率稳定，再把阈值写进应用配置。
4. 标注集和脚本放进仓库（`tools/jev/`），以后改题目都要重跑。

## 风险

- Decisions API 还在 alpha 阶段，接口和价格可能变。客户端要容易替换，失败时退回规则。
- 消息会发给第三方服务。默认关闭，上传前去标识化，设置页说明清楚。
- Jev 不给理由，误判时用户看不到原因。界面上展示原文、规则抽取结果和类别，提供一键纠正，纠正记录可以回流到标注集。
- 在 QQ/微信上做自动化存在违反用户协议的风险。我们只读系统通知和无障碍可见内容，不自动发送，不碰支付界面。

## 来源

- Jev Chat Jarvis 仓库：<https://github.com/jev-chat/jev-chat-jarvis>，发布说明：<https://github.com/jev-chat/jev-chat-jarvis/releases>
- 国内版开发约定（接口、题型、实测数据）：仓库内 `cn/CLAUDE.md`、`cn/tools/jev/TASK.md`、`cn/tools/jev/jev_client.py`、`cn/tools/jev/questions.py`
- OpenRouter 的 Jev 说明：<https://openrouter.ai/docs/guides/community/jev>
- 模型页：<https://openrouter.ai/models/typesafe/jev-1.13>
