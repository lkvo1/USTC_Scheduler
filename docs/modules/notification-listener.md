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
- 后台单线程把正文交给 `TriageService.judge`（按“任务与图片识别”中的设置判断），再调 `TaskStore.importParsedNotification` 入库，记录计数，有新任务时发一条“已导入”通知。
- 不扫描服务连上之前的通知，不写正文到日志。

真实 QQ 9.3.60 上验证过一条群通知到任务的完整链路。微信没有验证。

## 监听的应用（0.5.0）

设置页“通知与日历 → 监听的应用”列出装了启动图标的应用（Manifest 里用 `<queries>` 声明启动器 intent，不需要 `QUERY_ALL_PACKAGES`），可以搜索、逐个打开。打开的应用发出的通知走同一条管线：群白名单、任务识别方式、入库。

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

通过白名单的每段正文交给 `TriageService.judge`，按“任务与图片识别”中的模式（关键词规则、AI 接口或 Jev）判断是不是任务、提取标题和截止时间，再由 `TaskStore.importParsedNotification` 入库。去重、删除后抑制、写日历和提醒和以前一样。AI 接口处理失败时在本机加密保存，联网后按原接收时间重试。详见 [智能分诊](smart-triage.md)。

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
- 不打开应用也重连（0.13.0）：后台任务（见下一节）每次运行都检查一次；早晚计划闹钟发完通知后也检查。两处都在工作线程里调 `ListenerConnection.ensureAndWait`，它和主界面走同一套步骤，只是阻塞等待，免得进程在 4 秒后的组件切换之前就结束：后台任务最多等 9 秒（看到连上或放弃），闹钟只等到切换做完（5 秒），之后由系统去绑定。`ensure` 加了 `synchronized`，主界面和后台同时调用时不会切换两次。

## 后台任务（0.13.0）

`feature/background`：`BackgroundSync`（排任务、一次运行）、`BackgroundSyncService`（`JobService`，在自己的线程里跑）、`BackgroundPolicy`（纯规则）。用平台自带的 JobScheduler，没有加 WorkManager 依赖。

- 任务：id 4101，周期 2 小时、弹性 1 小时（每个周期的最后一小时里由系统挑时间），要有任意网络，`setPersisted(true)` 开机后保留。带网络条件的任务需要 `ACCESS_NETWORK_STATE` 权限，没有时 `schedule` 抛 `SecurityException`（模拟器上第一次就是这样没排上）。
- 什么时候排：主界面创建、`BootReceiver`（开机、升级、改时间或时区、精确闹钟权限变化）。系统里已经有参数相同的任务就不动它，因为重排会让周期从头算，经常打开应用的人就永远等不到它运行；参数变了（以后改周期）才重排。排失败时把系统给的原因写进 `background_sync` 的 `schedule_error`。不取消任何东西。
- 每次运行：先让校园和邮箱同步在各自的单线程里开始，再检查通知监听，最后等两个同步结束（最多 8 分钟，JobScheduler 给一次运行 10 分钟）。
  - 校园（含 BB、考试、第二课堂，开了助教同步时也包括助教）：`CampusRepository.refresh(force = false, maxAgeMillis = 6 小时)`。页面上仍是超过 12 小时才同步；后台用 6 小时，免得应用一直不打开时新的 BB 作业半天后才出现，按 2 小时的周期大约每三次运行同步一次。
  - 邮箱：`MailRepository.refresh(force = false)`，规则不变（距上次同步或尝试超过 30 分钟），每次运行基本都会读一次。
  - 都不强制：邮箱密码被拒（`auth_failed`）后不再尝试；统一身份认证的自动登录被拒或要验证码后（`auto_login_blocked`）也不再尝试。`loginLock` 和两个单线程照旧，后台运行和页面触发的同步不会并行登录。
  - 结果写进 SharedPreferences `background_sync`：`started_at`、`finished_at` 和三项结果（通知监听：没有权限 / 本来就已连接 / 已重新连接 / 请求重连后仍未连接；校园和邮箱：未设置 / 不久前同步过 / 密码被拒 / 已同步 / 需要重新登录 / 同步失败 / 没有在时限内完成）。只有状态词，没有账号数据，现在只给 debug 阶段看，界面上不显示。
- 局限：厂商系统（小米/HyperOS、华为/鸿蒙等）清理后台或不允许自启动时，JobScheduler 的任务也可能不运行，这时只能靠用户放开自启动和电池限制，见下一节；待机分组（App Standby Buckets）会让很少打开的应用一天只运行几次。

## 设置页“后台运行”分组（0.13.0）

设置页在“权限与系统”下面加了“后台运行”分组：

- “不受电池优化限制”：Android 自带的电池优化（Doze、待机分组），各品牌都有。没豁免时值是“去开启”，点了弹出系统的确认框（`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，模拟器上是“要允许应用一直在后台运行吗？”和“拒绝 / 允许”）；已豁免时值是“已开启”，点了打开系统的电池优化列表，用户可以在那里改回。状态由 `PowerManager.isIgnoringBatteryOptimizations` 读（`SystemStatus.batteryUnrestricted`），首页的“还差 N 步”不算它。清单里加了 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`。Google Play 只允许少数类型的应用申请它，lint 的 `BatteryLife` 会因此警告；应用从自己的更新服务器安装、不上 Play，所以在清单和 `BatteryOptimization.intent` 上忽略了这条检查。它管不了厂商自己的自启动和后台开关。
- “后台运行与电池”：原来在“权限与系统”里，挪到这里，打开本应用的系统设置页。
- 说明文字：先说为什么（不打开应用时，同步 BB 和邮箱、重连通知读取都要靠后台运行），再按 `Build.MANUFACTURER` 和 `Build.BRAND` 只给本机品牌一句做法，最后一句“清理后台前，可以先在多任务界面把蜗壳日程锁住”。原生 Android 和没列出的品牌只有第一句。纯逻辑在 `BackgroundHint`（`BackgroundHintTest`）。各品牌的菜单路径随系统版本变化，所以都写成“在系统设置里搜索……”，这也是华为、OPPO、vivo 自己的帮助页的写法。原来只给华为的那句（`SystemStatus.huaweiFamily`）去掉了。

| 品牌 | 识别 | 提示要点 | 依据（2026-10-20 网上查的） |
| --- | --- | --- | --- |
| 华为 | 厂商 HUAWEI | 搜索“应用启动管理”，关掉“自动管理”，打开允许自启动、允许关联启动、允许后台活动 | 华为官网（适用 HarmonyOS 2.0–4.3）；HarmonyOS 5 及以上官网另有文章，链接打不开，没核实 |
| 荣耀 | 厂商或品牌 HONOR（老荣耀报的厂商是 HUAWEI） | 搜索“启动管理”，同样三项 | 荣耀官网 |
| 小米、红米、POCO | 厂商 Xiaomi，或品牌 Redmi、POCO | 搜索“自启动”允许；“省电与电池”的应用智能省电里设为“无限制” | 省电那条是小米澎湃 OS 开发者平台的 Powerkeeper 说明；自启动的位置来自第三方资料 |
| OPPO、一加、realme | 厂商 OPPO、OnePlus、realme | 搜索“应用耗电管理”，允许后台运行和自启动（没引用开关原名） | 华为官网写给“华为运动健康”的 OPPO 手机说明（英文），中文开关名没核实 |
| vivo、iQOO | 厂商 vivo 或品牌 iQOO | 搜索“后台耗电管理”或“后台高耗电”，允许后台运行；再搜“自启动” | 前一条来自华为官网的 vivo 说明，自启动来自第三方 |
| 三星 | 厂商 samsung | 搜索“后台使用限制”，加入“永不休眠的应用” | 三星开发者文档确认有这个列表，路径来自第三方 |

设置页的滚动位置记在 `MainActivity` 字段里：停在设置页时页面重建（从系统确认框或设置页回来、任务变化）会回到原来的位置，从别的页签切过来仍从顶部开始。以前从系统设置回来总是跳到顶部，放在最下面的这一组看不到点完的结果。

```kotlin
object BackgroundSync {
    const val JOB_ID = 4101
    @JvmStatic fun schedule(context: Context)              // 已有同样的任务就不动
    fun run(context: Context, stopped: () -> Boolean)      // 阻塞，JobService 的线程里调用
}
object BackgroundPolicy {                                  // JVM 单元测试覆盖
    val SPEC: JobSpec                                      // 2 小时 / 1 小时 / 要网络 / 开机保留
    const val CAMPUS_MAX_AGE_MILLIS                        // 6 小时
    fun needsSchedule(pending: JobSpec?): Boolean
    fun campusOutcome(ran, before, after, finished): SyncOutcome
    fun mailOutcome(ran, before, after, finished): SyncOutcome
    fun listenerOutcome(granted, connectedBefore, connectedAfter): ListenerOutcome
}
object ListenerConnection {
    @JvmStatic fun ensure(context: Context)                                    // 主界面，立即返回
    @JvmStatic @WorkerThread fun ensureAndWait(context: Context, maxWaitMs: Long): Boolean
    const val TOGGLE_WAIT_MS = 5_000L                      // 早晚计划闹钟
    const val FULL_WAIT_MS = 9_000L                        // 后台任务
}
```
- 华为和荣耀（HarmonyOS、EMUI）：要在“应用启动管理”里把应用改成手动管理，并允许自启动、关联启动、后台活动。否则应用进程被回收后，系统拒绝重新绑定监听服务，通知就收不到了。设置页“后台运行”分组的说明在这类设备上写了这一步，其他品牌见上面的表。

## 测试

- `GroupAllowlistPolicyTest`（JVM）：两种模式、空标题、跨应用同名。
- `BackgroundHintTest`（JVM）：各品牌的厂商和品牌字符串、原生 Android 不给品牌提示、每条提示都是“在系统设置里搜索……”且没有感叹号。
- `BackgroundPolicyTest`（JVM）：保留参数相同的任务、时间参数在 JobScheduler 的限制内、校园 / 邮箱 / 监听的各种结果。
- 后台任务：`scripts/test-background-device.py`（2026-10-20 在 `ustc_phone`、`ustc_tablet` 两台模拟器上通过，见 [真机检查手册](../testing/device-checks.md#后台任务)）。AOSP 的通知服务在监听的绑定断开后约 10 秒会自己重绑一次，国产系统不会；脚本在 instrumentation 结束后立刻强制运行任务，并用通知服务的日志确认这次重绑是任务的组件切换引起的。
- 真机：外部脚本 `test-notification-device.py`、`test-notification-batch-device.py` 在默认模式下照常通过（2026-10-09，MatePad Pro）。
- 真机：2026-10-09 在 MatePad Pro 上切到“只收集勾选的群”，fixture 以两个标题各发一条任务通知，只有勾选的群产生任务；切回全部模式后未勾选的群恢复导入。最近列表里只存包名、群名和时间。步骤见 [真机检查手册](../testing/device-checks.md#群白名单检查手动)。
- 真实 QQ/微信各验证一次。

## 待定

- 是否要在白名单之外再加关键词过滤（比如只收含“作业”“考试”的消息）。分诊做好后可能不需要。
