# 聊天辅助（Jev Chat）

## 负责什么

用户在 QQ/微信聊天页面时，读取屏幕上可见的对话，帮用户判断对方的意思和事情的紧急程度，给出几条可以修改的回复。用户自己决定发不发，应用不自动发送。

参考对象是 Jev Chat Jarvis 的“先判断，再写字”做法，调研见 [Jev 判断模型调研](../third%20party%20techniques/jev-decision-model.md)。

## 现在

| 类 | 做什么 |
| --- | --- |
| `ChatAssistantService`（Java，713 行） | 无障碍服务。在 QQ/微信聊天页读取可见文字（最多 220 个节点、深度 32、6000 字），显示可拖动的浮动入口和分析卡片 |
| `ChatAnalyzer`（Java，`:core:rules`） | 本地关键词规则：紧急程度、可能意图、建议、回复参考 |
| `ModelClient`（Java） | 调用用户配置的 Chat Completions 服务做云分析 |
| `LiveCloudThrottle`（Java，`:core:rules`） | 实时云建议的节流：稳定 3 秒、间隔 30 秒、同一片段不重复 |

已做到：真实 QQ 9.3.60 上能读到正文；跳过输入框整个子树和密码节点；卡片展开后片段固定；只能复制，不能发送。云分析默认关闭，两个开关分别控制手动上传和自动分析。

缺的：没有区分“我”和“对方”的消息；只有一条回复参考；本地规则只看关键词；没有 OCR 兜底；微信没验证。

## 设计

### 流程

```mermaid
sequenceDiagram
    participant S as 无障碍服务
    participant A as 应用适配器（QQ / 微信）
    participant G as 新消息闸门
    participant J as Jev 判断
    participant R as 文本模型
    participant C as 浮层卡片
    S->>A: 当前窗口节点树
    A-->>S: ChatSnapshot（消息列表，区分我和对方）
    S->>G: 最后一条是对方的新消息？
    G-->>S: 是
    S->>C: 显示入口“有新消息”
    C->>J: 用户点开后：判断意图、紧张程度、该怎么回
    J-->>C: 意图 / 紧张度 / 建议动作
    C->>R: 按判断生成 2 到 3 条回复（可选）
    R-->>C: 候选回复
    C->>J: 给候选排序
    J-->>C: 排序结果
    C-->>C: 用户复制或填入输入框
```

### 应用适配器

每个聊天应用一个适配器，把节点树变成统一的快照：

```kotlin
data class ChatMessage(val fromMe: Boolean, val sender: String?, val text: String)
data class ChatSnapshot(val app: String, val title: String, val messages: List<ChatMessage>)

interface ChatAppAdapter {
    val packageName: String
    /** null 表示不在聊天页；空列表表示在聊天页但读不到正文 */
    fun extract(root: AccessibilityNodeInfo): ChatSnapshot?
}
```

QQ 适配器先沿用现在的通用遍历，再参考 Jev Chat 记录的 QQ 节点 ID（正文 `id/mjn`、群昵称 `id/mjq`、输入框 `id/input`，基于 QQ 9.3.50，需要在 9.3.60 上复核）。区分“我”和“对方”用消息气泡离左右头像列的距离。

### 新消息闸门

只有对方发来新消息时才更新入口提示；上下滚动看历史不触发。判断依据是最后一条“对方消息”的文本和位置是否变化。

### 判断题

沿用 Jev Chat 的题目思路，题目用英文写，聊天内容保留中文，最多带最近 10 条：

- `literal_question`（是非）：最新消息是字面意思，还是话里有话
- `true_intent`（单选）：确认你是否在意、发泄情绪、要求行动、要解释、闲聊、结束话题
- `danger_level`（10 档打分）：离吵架或伤关系有多近
- `best_action`（单选）：先查记录、道歉、给承诺、解释、表示听到了、少说、定安排
- `best_reply`（单选）：给候选回复排序

校园场景还要加一道：`contains_task`（是非），对方是否布置了任务或给了截止时间。是的话卡片上出现“加入日程”按钮，交给 [智能分诊](smart-triage.md)。

### 输出

- 第一阶段只复制到剪贴板，和现在一样。
- 第二阶段可选“填入输入框”：用 `ACTION_SET_TEXT` 写进输入框，绝不点发送按钮。默认关闭，因为它会改动别的应用的界面。

### 没有 Jev 时

退回现在的 `ChatAnalyzer` 本地规则和可选的文本模型分析，界面上标明结果来源。

## 安全边界

- 只读无障碍服务正常能拿到的内容；不 hook、不读数据库。
- 不读输入框和密码节点；不碰转账、红包、收款码相关的界面。
- 不自动发送。
- 上传给模型的只有卡片上展示给用户的那段文字，上传前可见。
- 在应用内和答辩材料里说明：在 QQ/微信上使用此类辅助功能可能不符合其用户协议。

## 测试

- 现有：fixture 浮层 72 条断言、API 35 关屏/唤醒 22 条、真实 QQ 一次手动验证。
- 新增：适配器用录下来的节点树做 JVM 单元测试（参考 Jev Chat 的 `WhatsAppRulesTest`）；新消息闸门单元测试；Jev 判断用假服务测。
- 真机：QQ、微信各验证“我/对方”区分和新消息提示。

## 待定

- 是否加入 OCR 兜底（ML Kit 中文离线模型，约增加 10 MB 以上的安装包）。QQ 现在节点能读到正文，先不加。
- 文本模型生成回复用哪家服务，由用户自己配置，不内置。
