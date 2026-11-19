package cn.edu.ustc.scheduler.feature.settings

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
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
import cn.edu.ustc.scheduler.feature.recurring.RecurringListActivity
import cn.edu.ustc.scheduler.feature.recurring.RecurringTasks
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistActivity
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistStore
import cn.edu.ustc.scheduler.feature.listen.ListenApps
import cn.edu.ustc.scheduler.feature.campus.TeachingAssistantActivity
import cn.edu.ustc.scheduler.feature.listen.ListenAppsActivity
import cn.edu.ustc.scheduler.feature.mail.MailAccountActivity
import cn.edu.ustc.scheduler.feature.mail.MailRepository
import cn.edu.ustc.scheduler.feature.triage.OcrSettingsActivity
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.feature.triage.TriageSettingsActivity
import cn.edu.ustc.scheduler.feature.watch.PageSubscriptions
import cn.edu.ustc.scheduler.feature.watch.PageWatchActivity
import cn.edu.ustc.scheduler.feature.update.AppUpdater
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingActivity
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingCopy
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingPage
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings
import cn.edu.ustc.scheduler.ui.components.TabPage
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings rows that still open Java dialogs or touch MainActivity state. */
interface SettingsActions : SystemActions {
    /** Saves a boolean in SharedPreferences("settings"). */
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
    val system: SystemStatus,
    /** Null on stock Android and makers without their own background switches. */
    val phoneFamily: PhoneFamily?,
    val version: String,
    /** False in builds without an update URL (debug); the 检查更新 row is hidden then. */
    val updateEnabled: Boolean = false,
    /** A newer version found by this run's update check, if any. */
    val newVersion: String? = null,
    /** The mailbox row's value, e.g. "未设置" or "已开启". */
    val mail: String = "",
    val wellbeing: WellbeingState = WellbeingState(),
    /** The 重复任务 row's value: "2 个" or "未设置". */
    val repeating: String = "",
    val watches: Int = 0,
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
                system = SystemStatus.read(context),
                phoneFamily = SystemStatus.phoneFamily,
                version = BuildConfig.VERSION_NAME,
                updateEnabled = AppUpdater.enabled,
                newVersion = AppUpdater.availableVersion,
                mail = MailRepository.summary(context),
                wellbeing = WellbeingState.read(context),
                watches = PageSubscriptions.all(context).size,
                repeating = RecurringTasks.rules(context).size.let { if (it == 0) "未设置" else "$it 个" },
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
    fun create(activity: ComponentActivity, actions: SettingsActions, position: SettingsPosition): View = ComposeView(activity).apply {
        val state = SettingsState.read(activity)
        setContent {
            UstcTheme {
                SettingsScreen(state, actions, position = position,
                    open = { activity.startActivity(Intent(activity, it)) },
                    checkUpdate = { AppUpdater.checkNow(activity) },
                    openWellbeing = { activity.startActivity(WellbeingActivity.intent(activity, it)) },
                    setWellbeing = { key, value -> WellbeingSettings.set(activity, key, value) })
            }
        }
    }
}

@Composable
fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
    open: (Class<*>) -> Unit,
    position: SettingsPosition = remember { SettingsPosition(null) },
    checkUpdate: () -> Unit = {},
    openWellbeing: (WellbeingPage) -> Unit = {},
    setWellbeing: (String, Boolean) -> Unit = { _, _ -> },
) {
    val colors = UstcTheme.colors
    val system = state.system
    fun status(ok: Boolean) = if (ok) "已开启" to colors.primary else "去开启" to colors.warning
    var autoImport by remember { mutableStateOf(state.autoImport) }
    var gentleOverdue by remember { mutableStateOf(state.wellbeing.gentleOverdue) }
    var checkIn by remember { mutableStateOf(state.wellbeing.checkIn) }
    var eveningQuestion by remember { mutableStateOf(state.wellbeing.eveningQuestion) }
    var weekLoad by remember { mutableStateOf(state.wellbeing.weekLoad) }

    TabPage(title = "设置", horizontalPadding = 0.dp, scrollState = position.scroll) {
        Column {
            SettingsGroup(position, Glyph.Campus, "账号", "校园账号同步课表、教学周、第二课堂和 BB。科大邮箱可从新邮件中提取任务。") {
                SettingsLink(Glyph.Shield, "统一身份认证", if (state.loggedIn) "已登录" else "未登录") { open(CampusAccountActivity::class.java) }
                SettingsLink(Glyph.Campus, "助教管理", subtitle = "课程与工作安排") { open(TeachingAssistantActivity::class.java) }
                SettingsLink(Glyph.Mail, "科大邮箱", state.mail) { open(MailAccountActivity::class.java) }
            }
            val received = if (state.lastNotificationAt == 0L) "还没有收到可处理的通知。" else
                "最近接收 " + SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(state.lastNotificationAt)) + "，累计识别 ${state.importedCount} 项任务。"
            SettingsGroup(position, Glyph.Messages, "通知与网页", received) {
                SettingsSwitch(Glyph.Bell, "自动提取通知中的任务", autoImport) { autoImport = it; actions.setToggle("auto_import", it) }
                SettingsLink(Glyph.Bell, "监听的应用", state.listenApps) { open(ListenAppsActivity::class.java) }
                SettingsLink(Glyph.Messages, "收集的群", state.groups) { open(GroupAllowlistActivity::class.java) }
                SettingsLink(Glyph.Scan, "通知图片识别", subtitle = "OCR 服务商和视觉模型") { open(OcrSettingsActivity::class.java) }
                SettingsLink(Glyph.Tools, "任务识别方式", state.triage) { open(TriageSettingsActivity::class.java) }
                SettingsLink(Glyph.Web, "课程与活动主页", if (state.watches == 0) "添加监听" else "${state.watches} 个") { open(PageWatchActivity::class.java) }
            }
            SettingsGroup(position, Glyph.Calendar, "日程与提醒", "任务默认在截止前 15 分钟提醒。") {
                SettingsLink(Glyph.Calendar, "重复任务", state.repeating) { open(RecurringListActivity::class.java) }
            }
            SettingsGroup(position, Glyph.Heart, "心情与休息", WellbeingCopy.NOT_COUNSELING + WellbeingCopy.PRIVACY) {
                SettingsLink(Glyph.Messages, "需要找人聊聊", subtitle = "科大心理中心及心理援助热线") { openWellbeing(WellbeingPage.HELP) }
                SettingsLink(Glyph.Heart, "一分钟放松", subtitle = "跟着圆圈呼吸") { openWellbeing(WellbeingPage.BREATHING) }
                SettingsLink(Glyph.Compass, "5-4-3-2-1 着陆练习") { openWellbeing(WellbeingPage.GROUNDING) }
                SettingsSwitch(Glyph.Heart, "心情签到", checkIn, "从首页记录今天的心情") { checkIn = it; setWellbeing(WellbeingSettings.CHECK_IN, it) }
                SettingsSwitch(Glyph.Moon, "晚上签到时多问一个问题", eveningQuestion) { eveningQuestion = it; setWellbeing(WellbeingSettings.EVENING_QUESTION, it) }
                SettingsSwitch(Glyph.Calendar, "首页显示本周有多满", weekLoad, "与自己过去四周的课、考试和截止数比较") { weekLoad = it; setWellbeing(WellbeingSettings.WEEK_LOAD, it) }
                SettingsLink(Glyph.Book, "担心清单", subtitle = "先记下来，每周过一遍") { openWellbeing(WellbeingPage.WORRIES) }
                SettingsLink(Glyph.Compass, "去向规划", subtitle = "写下三种五年，这个月做一个小实验") { openWellbeing(WellbeingPage.PATHS) }
                SettingsSwitch(Glyph.Bell, "过了截止的任务换个说法", gentleOverdue, "显示实际截止时间，点开可修改") { gentleOverdue = it; setWellbeing(WellbeingSettings.GENTLE_OVERDUE, it) }
                SettingsLink(Glyph.Book, "心情记录", state.wellbeing.recordedDays.takeIf { it > 0 }?.let { "$it 天" }) { openWellbeing(WellbeingPage.HISTORY) }
            }
            SettingsGroup(position, Glyph.Shield, "权限与系统", "收不到群消息时，可检查 QQ 或微信的系统消息通知、内容预览和群免打扰设置。") {
                val listener = when {
                    !system.notificationAccess -> status(false)
                    system.listenerConnected -> status(true)
                    system.listenerReconnecting -> "连接中…" to colors.onSurfaceVariant
                    else -> "未连接" to colors.warning
                }
                StatusLink(Glyph.Messages, "读取通知", listener, actions::openNotificationAccess)
                StatusLink(Glyph.Calendar, "系统日历", status(system.calendar), actions::fixCalendar)
                StatusLink(Glyph.Bell, "通知提醒", status(system.notifications), actions::fixNotifications)
                if (Build.VERSION.SDK_INT >= 31) StatusLink(Glyph.Bell, "准时提醒", status(system.exactAlarms), actions::openExactAlarm)
                SettingsLink(Glyph.Messages, "QQ 通知设置") { actions.openAppNotifications("com.tencent.mobileqq") }
                SettingsLink(Glyph.Messages, "微信通知设置") { actions.openAppNotifications("com.tencent.mm") }
            }
            SettingsGroup(position, Glyph.Battery, "后台运行", BackgroundHint.footer(state.phoneFamily)) {
                val battery = status(system.batteryUnrestricted)
                SettingsLink(Glyph.Battery, "不受电池优化限制", battery.first, valueColor = battery.second,
                    subtitle = if (system.batteryUnrestricted) "可在系统电池优化列表中调整" else "减少后台同步和提醒的延迟",
                    onClick = actions::requestBatteryUnrestricted)
                SettingsLink(Glyph.Tools, "后台运行与电池", subtitle = "打开本应用的系统设置", onClick = actions::openAppDetails)
            }
            SettingsGroup(position, Glyph.Book, "关于", "任务保存在这台设备上。通知收集只读取系统实际送达的内容。") {
                SettingsLink(Glyph.Book, "版本", state.version)
                if (state.updateEnabled) SettingsLink(Glyph.Web, "检查更新", state.newVersion?.let { "新版本 $it" }, valueColor = colors.primary, onClick = checkUpdate)
                SettingsLink(Glyph.Scan, "体验提取示例", onClick = actions::demo)
                SettingsLink(Glyph.Tools, "清理演示与测试日程", destructive = true, onClick = actions::cleanupDemo)
            }
        }
    }
}

@Composable
private fun StatusLink(icon: Glyph, title: String, status: Pair<String, Color>, click: () -> Unit) {
    SettingsLink(icon, title, status.first, valueColor = status.second, onClick = click)
}

private object PreviewSettingsActions : SettingsActions {
    override fun openNotificationAccess() {}
    override fun fixCalendar() {}
    override fun fixNotifications() {}
    override fun openExactAlarm() {}
    override fun openAppDetails() {}
    override fun openAppNotifications(packageName: String) {}
    override fun requestBatteryUnrestricted() {}
    override fun setToggle(key: String, value: Boolean) {}
    override fun demo() {}
    override fun cleanupDemo() {}
}

private fun previewState() = SettingsState(
    loggedIn = true, autoImport = true, listenApps = "QQ、微信", groups = "已选 3 个", triage = "关键词规则",
    lastNotificationAt = 0, importedCount = 0,
    system = SystemStatus(true, true, true, false, false), phoneFamily = PhoneFamily.XIAOMI, version = "0.7.0",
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
