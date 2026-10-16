package cn.edu.ustc.scheduler.feature.settings

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.BuildConfig
import cn.edu.ustc.scheduler.feature.campus.CampusAccountActivity
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistActivity
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistStore
import cn.edu.ustc.scheduler.feature.listen.ListenApps
import cn.edu.ustc.scheduler.feature.campus.TeachingAssistantActivity
import cn.edu.ustc.scheduler.feature.listen.ListenAppsActivity
import cn.edu.ustc.scheduler.feature.mail.MailAccountActivity
import cn.edu.ustc.scheduler.feature.mail.MailRepository
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.feature.triage.TriageSettingsActivity
import cn.edu.ustc.scheduler.feature.update.AppUpdater
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingActivity
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingCopy
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingPage
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.InfoRow
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import cn.edu.ustc.scheduler.ui.components.TabPage
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings rows that still open Java dialogs or touch MainActivity state. */
interface SettingsActions : SystemActions {
    fun chooseHour(evening: Boolean)
    fun configureModel()
    /** Saves a boolean in SharedPreferences("settings"); cloud_enabled also cancels a running request. */
    fun setToggle(key: String, value: Boolean)
    fun demo()
    fun cleanupDemo()
}

/** Everything the settings page shows, read from preferences and the system on each render. */
data class SettingsState(
    val loggedIn: Boolean,
    val autoImport: Boolean,
    val listenApps: String,
    val groups: String,
    val triage: String,
    val lastNotificationAt: Long,
    val importedCount: Int,
    val morningHour: Int,
    val eveningHour: Int,
    val chatEnabled: Boolean,
    val modelConfigured: Boolean,
    val modelName: String,
    val cloudEnabled: Boolean,
    val cloudLive: Boolean,
    val system: SystemStatus,
    val huawei: Boolean,
    val version: String,
    /** False in builds without an update URL (debug); the 检查更新 row is hidden then. */
    val updateEnabled: Boolean = false,
    /** A newer version found by this run's update check, if any. */
    val newVersion: String? = null,
    /** The mailbox row's value, e.g. "未设置" or "已开启". */
    val mail: String = "",
    val wellbeing: WellbeingState = WellbeingState(),
) {
    companion object {
        fun read(context: Context): SettingsState {
            val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            return SettingsState(
                loggedIn = CampusRepository.load(context).loggedIn,
                autoImport = p.getBoolean("auto_import", true),
                listenApps = ListenApps.summary(context),
                groups = GroupAllowlistStore.summary(context),
                triage = TriageService.summary(context),
                lastNotificationAt = p.getLong("last_notification_at", 0),
                importedCount = p.getInt("imported_count", 0),
                morningHour = p.getInt("morning_hour", 8),
                eveningHour = p.getInt("evening_hour", 21),
                chatEnabled = p.getBoolean("chat_enabled", false),
                modelConfigured = p.getString("model_endpoint", "").orEmpty().isNotEmpty(),
                modelName = p.getString("model_name", "").orEmpty(),
                cloudEnabled = p.getBoolean("cloud_enabled", false),
                cloudLive = p.getBoolean("cloud_live_enabled", false),
                system = SystemStatus.read(context),
                huawei = SystemStatus.huaweiFamily,
                version = BuildConfig.VERSION_NAME,
                updateEnabled = AppUpdater.enabled,
                newVersion = AppUpdater.availableVersion,
                mail = MailRepository.summary(context),
                wellbeing = WellbeingState.read(context),
            )
        }
    }
}

/** The 心情与休息 group's switches, from SharedPreferences("wellbeing"). */
data class WellbeingState(
    val gentleOverdue: Boolean = true,
    val checkIn: Boolean = false,
    val eveningQuestion: Boolean = false,
    val weekLoad: Boolean = false,
    val recordedDays: Int = 0,
) {
    companion object {
        fun read(context: Context) = WellbeingState(
            gentleOverdue = WellbeingSettings.gentleOverdue(context),
            checkIn = WellbeingSettings.enabled(context, WellbeingSettings.CHECK_IN),
            eveningQuestion = WellbeingSettings.enabled(context, WellbeingSettings.EVENING_QUESTION),
            weekLoad = WellbeingSettings.enabled(context, WellbeingSettings.WEEK_LOAD),
            recordedDays = WellbeingSettings.recordedDays(context),
        )
    }
}

/** Entry point for MainActivity's 设置 tab. */
object SettingsEmbed {
    @JvmStatic
    fun create(activity: ComponentActivity, actions: SettingsActions): View = ComposeView(activity).apply {
        val state = SettingsState.read(activity)
        setContent {
            UstcTheme {
                SettingsScreen(
                    state, actions,
                    open = { target -> activity.startActivity(Intent(activity, target)) },
                    checkUpdate = { AppUpdater.checkNow(activity) },
                    openWellbeing = { page -> activity.startActivity(WellbeingActivity.intent(activity, page)) },
                    setWellbeing = { key, value -> WellbeingSettings.set(activity, key, value) },
                )
            }
        }
    }
}

private const val QQ = "com.tencent.mobileqq"
private const val WECHAT = "com.tencent.mm"

@Composable
fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
    open: (Class<*>) -> Unit,
    checkUpdate: () -> Unit = {},
    openWellbeing: (WellbeingPage) -> Unit = {},
    setWellbeing: (String, Boolean) -> Unit = { _, _ -> },
) {
    val colors = UstcTheme.colors
    val on = "已开启" to colors.accent
    val off = "去开启" to colors.warning
    fun status(ok: Boolean) = if (ok) on else off
    // Switches flip at once; the value is saved through MainActivity without a full re-render.
    var autoImport by remember { mutableStateOf(state.autoImport) }
    var chatEnabled by remember { mutableStateOf(state.chatEnabled) }
    var cloudEnabled by remember { mutableStateOf(state.cloudEnabled) }
    var cloudLive by remember { mutableStateOf(state.cloudLive) }
    var gentleOverdue by remember { mutableStateOf(state.wellbeing.gentleOverdue) }
    var checkIn by remember { mutableStateOf(state.wellbeing.checkIn) }
    var eveningQuestion by remember { mutableStateOf(state.wellbeing.eveningQuestion) }
    var weekLoad by remember { mutableStateOf(state.wellbeing.weekLoad) }

    TabPage(title = "设置", horizontalPadding = 0.dp) {
        GroupedSection(
            header = "账号",
            footer = "登录后自动同步课表、教学周、第二课堂和 BB 作业；填好科大邮箱后，会从新邮件里识别任务。",
            rows = listOf(
                { NavigationRow("统一身份认证", onClick = { open(CampusAccountActivity::class.java) }, value = if (state.loggedIn) "已登录" else "未登录") },
                { NavigationRow("助教管理", onClick = { open(TeachingAssistantActivity::class.java) }, value = "课程与工作安排") },
                { NavigationRow("科大邮箱", onClick = { open(MailAccountActivity::class.java) }, value = state.mail) },
            ),
        )
        GroupedSection(
            header = "通知收集",
            footer = if (state.lastNotificationAt == 0L) "还没有收到可处理的通知。" else
                "最近接收 " + SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(state.lastNotificationAt)) + "，累计识别 ${state.importedCount} 项任务。",
            rows = listOf(
                {
                    ToggleRow(
                        "自动提取通知中的任务", checked = autoImport,
                        onCheckedChange = { autoImport = it; actions.setToggle("auto_import", it) },
                        subtitle = "只保存识别到的任务",
                    )
                },
                { NavigationRow("监听的应用", onClick = { open(ListenAppsActivity::class.java) }, value = state.listenApps) },
                { NavigationRow("收集的群", onClick = { open(GroupAllowlistActivity::class.java) }, value = state.groups) },
                { NavigationRow("任务识别方式", onClick = { open(TriageSettingsActivity::class.java) }, value = state.triage) },
            ),
        )
        GroupedSection(
            header = "提醒",
            footer = "截止前 15 分钟提醒；早上推送今日计划，晚上推送复盘和明日安排。",
            rows = listOf(
                { NavigationRow("早间计划", onClick = { actions.chooseHour(false) }, value = hour(state.morningHour)) },
                { NavigationRow("晚间复盘", onClick = { actions.chooseHour(true) }, value = hour(state.eveningHour)) },
            ),
        )
        GroupedSection(
            header = "心情与休息",
            footer = WellbeingCopy.NOT_COUNSELING + WellbeingCopy.PRIVACY,
            rows = listOf(
                { NavigationRow("需要找人聊聊", onClick = { openWellbeing(WellbeingPage.HELP) }, subtitle = "科大心理中心、12356 心理援助热线") },
                { NavigationRow("一分钟放松", onClick = { openWellbeing(WellbeingPage.BREATHING) }, subtitle = "跟着圆圈呼吸") },
                { NavigationRow("5-4-3-2-1 着陆练习", onClick = { openWellbeing(WellbeingPage.GROUNDING) }, subtitle = "慌的时候把注意力放回身边") },
                {
                    ToggleRow(
                        "心情签到", checked = checkIn,
                        onCheckedChange = { checkIn = it; setWellbeing(WellbeingSettings.CHECK_IN, it) },
                        subtitle = "首页和晚间复盘问一句今天感觉怎么样，两下点完",
                    )
                },
                {
                    ToggleRow(
                        "晚间复盘多问一个问题", checked = eveningQuestion,
                        onCheckedChange = { eveningQuestion = it; setWellbeing(WellbeingSettings.EVENING_QUESTION, it) },
                        subtitle = "例如“今天做成了哪件事，哪怕很小？”",
                    )
                },
                {
                    ToggleRow(
                        "首页显示本周有多满", checked = weekLoad,
                        onCheckedChange = { weekLoad = it; setWellbeing(WellbeingSettings.WEEK_LOAD, it) },
                        subtitle = "按课、考试和截止数一数，只和你自己过去四周比",
                    )
                },
                { NavigationRow("担心清单", onClick = { openWellbeing(WellbeingPage.WORRIES) }, subtitle = "先记下来，每周过一遍") },
                { NavigationRow("去向规划", onClick = { openWellbeing(WellbeingPage.PATHS) }, subtitle = "写下三种五年，这个月做一个小实验") },
                {
                    ToggleRow(
                        "过了截止的任务换个说法", checked = gentleOverdue,
                        onCheckedChange = { gentleOverdue = it; setWellbeing(WellbeingSettings.GENTLE_OVERDUE, it) },
                        subtitle = "写“昨天 23:59 截止”，不写“已逾期”；点开可以直接改时间",
                    )
                },
                {
                    NavigationRow(
                        "心情记录", onClick = { openWellbeing(WellbeingPage.HISTORY) },
                        value = if (state.wellbeing.recordedDays > 0) "${state.wellbeing.recordedDays} 天" else null,
                    )
                },
            ),
        )
        GroupedSection(
            header = "聊天辅助",
            footer = "浮层只读取 QQ、微信当前可见的文字，不读输入框，不代发消息。默认在本机分析；开启云模型后才会上传，可能产生服务费用。",
            rows = listOf(
                {
                    ToggleRow(
                        "显示聊天辅助入口", checked = chatEnabled,
                        onCheckedChange = { chatEnabled = it; actions.setToggle("chat_enabled", it) },
                        subtitle = if (state.system.accessibilityEnabled) null else "还需要在下方开启无障碍服务",
                    )
                },
                {
                    NavigationRow(
                        "云模型服务", onClick = { actions.configureModel() },
                        value = if (state.modelConfigured) state.modelName.ifBlank { "已配置" } else "未配置",
                    )
                },
                {
                    ToggleRow(
                        "启用云模型分析", checked = cloudEnabled, enabled = state.modelConfigured,
                        onCheckedChange = { cloudEnabled = it; actions.setToggle("cloud_enabled", it) },
                        subtitle = "允许把要分析的文字发到配置的 HTTPS 服务",
                    )
                },
                {
                    ToggleRow(
                        "聊天界面实时云建议", checked = cloudLive, enabled = state.modelConfigured,
                        onCheckedChange = { cloudLive = it; actions.setToggle("cloud_live_enabled", it) },
                        subtitle = "可见消息变化时自动分析，每 30 秒最多一次",
                    )
                },
            ),
        )
        val sys = state.system
        val listen = when {
            !sys.notificationAccess -> off
            !sys.listenerConnected && sys.listenerReconnecting -> "连接中…" to colors.secondaryLabel
            !sys.listenerConnected -> "未连接" to colors.warning
            else -> on
        }
        val accessibility = when {
            !sys.accessibilityEnabled -> off
            !sys.accessibilityConnected -> "未连接" to colors.warning
            else -> on
        }
        GroupedSection(
            header = "权限与系统",
            footer = buildString {
                append("收不到群消息时，检查 QQ“设置 → 消息通知”里的“系统消息通知”和“通知显示消息预览”，以及群免打扰；微信也要允许通知显示内容。")
                if (state.huawei) append("本机还要在“设置 → 应用和服务 → 应用启动管理”里把蜗壳日程改为手动管理，并允许自启动、关联启动和后台活动。")
                append("系统省电策略可能推迟提醒，可以在“后台运行与电池”里放宽。")
            },
            rows = buildList<@Composable () -> Unit> {
                add { StatusRow("读取通知", listen, onClick = { actions.openNotificationAccess() }) }
                add { StatusRow("系统日历", status(sys.calendar), onClick = { actions.fixCalendar() }) }
                add { StatusRow("通知提醒", status(sys.notifications), onClick = { actions.fixNotifications() }) }
                // Exact alarms became a special permission in Android 12.
                if (Build.VERSION.SDK_INT >= 31) add { StatusRow("准时提醒", status(sys.exactAlarms), onClick = { actions.openExactAlarm() }) }
                add { StatusRow("无障碍服务", accessibility, onClick = { actions.openAccessibility() }) }
                add { NavigationRow("后台运行与电池", onClick = { actions.openAppDetails() }) }
                add { NavigationRow("QQ 通知设置", onClick = { actions.openAppNotifications(QQ) }) }
                add { NavigationRow("微信通知设置", onClick = { actions.openAppNotifications(WECHAT) }) }
            },
        )
        GroupedSection(
            header = "关于",
            footer = "任务只保存在这台设备上。通知权限读不到完整聊天记录，没显示出来的消息也不会补齐。",
            rows = buildList<@Composable () -> Unit> {
                add { InfoRow("版本", state.version) }
                if (state.updateEnabled) {
                    add {
                        NavigationRow(
                            "检查更新", onClick = checkUpdate,
                            value = state.newVersion?.let { "新版本 $it" }, valueColor = colors.accent,
                        )
                    }
                }
                add { ActionRow("体验提取示例", onClick = { actions.demo() }) }
                add { ActionRow("清理演示与测试日程", onClick = { actions.cleanupDemo() }, destructive = true) }
            },
        )
    }
}

@Composable
private fun StatusRow(title: String, status: Pair<String, Color>, onClick: () -> Unit) {
    NavigationRow(title, onClick = onClick, value = status.first, valueColor = status.second)
}

private fun hour(h: Int) = String.format(Locale.CHINA, "%02d:00", h)

private object PreviewSettingsActions : SettingsActions {
    override fun openNotificationAccess() {}
    override fun fixCalendar() {}
    override fun fixNotifications() {}
    override fun openExactAlarm() {}
    override fun openAccessibility() {}
    override fun openAppDetails() {}
    override fun openAppNotifications(packageName: String) {}
    override fun chooseHour(evening: Boolean) {}
    override fun configureModel() {}
    override fun setToggle(key: String, value: Boolean) {}
    override fun demo() {}
    override fun cleanupDemo() {}
}

private fun previewState() = SettingsState(
    loggedIn = true, autoImport = true, listenApps = "QQ、微信", groups = "已选 3 个", triage = "关键词规则",
    lastNotificationAt = 0, importedCount = 0, morningHour = 8, eveningHour = 21, chatEnabled = false,
    modelConfigured = false, modelName = "", cloudEnabled = false, cloudLive = false,
    system = SystemStatus(true, true, true, false, false, false, false), huawei = false, version = "0.7.0",
    updateEnabled = true, newVersion = "0.7.1", mail = "已开启",
)

@Preview(name = "Settings · light", showBackground = true, heightDp = 1600)
@Composable
private fun SettingsPreview() {
    UstcTheme(darkTheme = false) { SettingsScreen(previewState(), PreviewSettingsActions, open = {}) }
}

@Preview(name = "Settings · dark", showBackground = true, backgroundColor = 0xFF000000, heightDp = 1600)
@Composable
private fun SettingsDarkPreview() {
    UstcTheme(darkTheme = true) { SettingsScreen(previewState(), PreviewSettingsActions, open = {}) }
}
