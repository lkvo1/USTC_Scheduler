# 智能分诊（Jev）

## 负责什么

拿到一条消息（群通知、教务或 BB 推送、用户粘贴的文字）后，判断它是什么、跟用户有没有关系、有多急、该怎么提醒，并给出最终动作。

不负责：拿消息（通知监听、数据源模块）、执行动作（提醒、日历模块）。

技术调研和题目设计的完整版见 [Jev 判断模型调研](../third%20party%20techniques/jev-decision-model.md)。

## 现在

只有本地规则：`RuleParser` 判断有没有任务语义、抽取日期时间；`DailyPlanner` 按截止时间和关键词（紧急、必须、尽快 / 选做、有空、自愿）定优先级。没有类别，没有“是否和我有关”，也不会发现延期通知对应的旧任务。

## 设计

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
