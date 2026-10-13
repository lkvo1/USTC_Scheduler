# 通知监听

## 负责什么

从 QQ、微信发出的系统通知里拿到群消息正文，交给后面的提取和分诊。只处理用户允许的应用和群。

不负责：读取聊天记录、读取图片语音、判断消息重要程度（交给 [智能分诊](smart-triage.md)）。

## 现在

`MessageListener`（Java，`NotificationListenerService`）：

- 0.5.0 起只接受“监听的应用”里选中的应用（`ListenApps`，存在 `listen_apps`，默认 QQ、微信）；debug 构建另外接受 fixture。来源标签 QQ、微信保持原样，其他应用用系统里的应用名，比如“钉钉 · 某群”。
- 支持单条、长正文（`EXTRA_BIG_TEXT`）、Inbox 多行（`EXTRA_TEXT_LINES`）、MessagingStyle 多条消息（Android 11+）。每条消息带自己的时间，“明天”按那条消息的时间算。
- 来源取会话标题（`EXTRA_CONVERSATION_TITLE`，没有就用 `EXTRA_TITLE`），去掉“[3条新消息]”这类前后缀，拼成 `QQ · 课程群名`。
- 过滤“N 条新消息”、`[图片]`、`[语音]` 等没有正文的通知；忽略常驻通知。
- 后台单线程调用 `TaskStore.importNotification`，记录计数，有新任务时发一条“已导入”通知。
- 不扫描服务连上之前的通知，不写正文到日志。

真实 QQ 9.3.60 上验证过一条群通知到任务的完整链路。微信没有验证。

## 监听的应用（0.5.0）

设置页“通知与日历 → 监听的应用”列出装了启动图标的应用（Manifest 里用 `<queries>` 声明启动器 intent，不需要 `QUERY_ALL_PACKAGES`），可以搜索、逐个打开。打开的应用发出的通知走同一条管线：群白名单、任务识别方式、入库。QQ、微信的聊天浮层不受影响。

- 新加的应用如果开着“只收集勾选的群”，还要到“选择要收集的群”里勾选它的会话；群白名单页按应用名分组。
- `TaskStore.importParsedNotification` 不再限定来源必须是 QQ、微信。
- debug 阶段 `listen_config`（`-e strict true|false`、`-e fixture on|off`）让 fixture 像普通第三方应用一样受选择控制，用于真机测试 `scripts/test-listen-device.py`。

## 群白名单

本次新增，代码在 `cn.edu.ustc.scheduler.feature.groups`（Kotlin）。

### 行为

- 两种模式：“收集全部群”（默认，和以前一样）和“只收集勾选的群”。
- 监听到的每个会话（应用 + 标题）都记进“最近出现的群”列表，最多保留 100 个，按最近时间排序。只存应用包名、标题和时间，不存正文。
- 设置页“选择要收集的群”列出这些会话，按 QQ、微信分组，每行一个开关。
- “只收集勾选的群”模式下，没勾选的会话、没有标题的通知都不导入。
- 可以清空列表。勾选状态保留，以后再出现时仍然生效。

默认模式选“收集全部群”，是为了升级后行为不变，fixture 的自动测试也不受影响。

### 接口

```kotlin
// 纯逻辑，JVM 单元测试覆盖
enum class CollectMode { ALL, SELECTED }
data class GroupKey(val packageName: String, val title: String)
object GroupAllowlistPolicy {
    fun accepts(mode: CollectMode, allowed: Set<GroupKey>, key: GroupKey): Boolean
}

// 存储，SharedPreferences("group_allowlist")
class GroupAllowlistStore(context: Context) {
    var mode: CollectMode
    fun allowed(): Set<GroupKey>
    fun setAllowed(key: GroupKey, allowed: Boolean)
    fun recent(): List<SeenGroup>
    fun recordSeen(key: GroupKey, at: Long)
    fun clearRecent()
    companion object {
        @JvmStatic fun shouldImport(context: Context, packageName: String, title: String): Boolean
        @JvmStatic fun recordSeen(context: Context, packageName: String, title: String, at: Long)
    }
}
```

`MessageListener` 在拼好标题后先调 `recordSeen`，再调 `shouldImport`，返回 false 就不导入。

通过白名单的每段正文交给 `TriageService.judge`，按设置里的“任务识别方式”（关键词规则、AI 接口或 Jev）判断是不是任务、提取标题和截止时间，再由 `TaskStore.importParsedNotification` 入库。去重、删除后抑制、写日历和提醒和以前一样。详见 [智能分诊](smart-triage.md)。

### 已知问题

- 群名是用户可以改的，改名后要重新勾选。
- QQ 私聊通知的标题是联系人昵称，也会出现在列表里。列表只存在本机，可以清空。
- 同名群（比如两个“班级群”）分不开。通知里没有群号，暂时没法解决。

## 下一步：统一输出 RawItem

改成把通知转换成 `RawItem` 交给管线，而不是直接调 `TaskStore`：

```kotlin
data class RawItem(
    val sourceId: String,     // 包名 + 标题 + 消息时间 + 正文哈希
    val channel: String,      // qq_group / wechat_group
    val label: String,        // 群名
    val text: String,
    val receivedAt: Instant,
)
```

管线负责规则提取、Jev 分诊和入库，通知监听只管“拿到干净的文字”。这一步和 [数据与存储](data-storage.md) 的 Room 迁移一起做。

## 权限和限制

- 用户要在系统设置里授予“通知使用权”。
- QQ 需要打开系统通知总开关和“普通消息”频道，客户端里还要打开“系统消息通知”和“通知显示消息预览”。微信需要允许通知显示内容。
- 群免打扰、正文隐藏、消息折叠、正在前台聊天时，通知里可能没有正文。免打扰的群不发通知，怎么补上见 [免打扰群聊调研](../third%20party%20techniques/muted-group-messages.md)：推荐让 QQ/微信照常发通知，由蜗壳提取后移除，即“托管免打扰”。
- 跑过主应用的 instrumentation 后监听可能停止回调。0.7.2 起打开主界面时会自动重连，见下一条。
- 自动重连（0.7.2，`feature/listen/ListenerConnection`）：进程被系统或厂商省电策略杀掉后，很多手机不再自动绑定监听服务，虽然通知使用权还在。现在主界面创建和每次回到前台时，已授权但没连上就先调 `NotificationListenerService.requestRebind`；4 秒后还没连上，就把监听组件停用再恢复，系统会重新绑定，相当于在设置里关掉再打开；8 秒后仍没连上，首页才显示“重新连接通知读取”。30 秒内最多尝试一次。重连期间首页不显示这一步，设置页显示“连接中…”。服务被系统断开时（`onListenerDisconnected`）也会立即请求重新绑定。真机未验证。
- 华为和荣耀（HarmonyOS、EMUI）：要在“应用启动管理”里把应用改成手动管理，并允许自启动、关联启动、后台活动。否则应用进程被回收后，系统拒绝重新绑定监听服务，通知就收不到了。设置页的提示文字在这类设备上会多出这一步。

## 测试

- `GroupAllowlistPolicyTest`（JVM）：两种模式、空标题、跨应用同名。
- 真机：外部脚本 `test-notification-device.py`、`test-notification-batch-device.py` 在默认模式下照常通过（2026-10-09，MatePad Pro）。
- 真机：2026-10-09 在 MatePad Pro 上切到“只收集勾选的群”，fixture 以两个标题各发一条任务通知，只有勾选的群产生任务；切回全部模式后未勾选的群恢复导入。最近列表里只存包名、群名和时间。步骤见 [真机检查手册](../testing/device-checks.md#群白名单检查手动)。
- 真实 QQ/微信各验证一次。

## 待定

- 是否要在白名单之外再加关键词过滤（比如只收含“作业”“考试”的消息）。分诊做好后可能不需要。
