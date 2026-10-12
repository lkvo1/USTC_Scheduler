package cn.edu.ustc.scheduler.feature.settings

import android.content.Context
import android.os.Build
import android.provider.Settings
import cn.edu.ustc.scheduler.CalendarBridge
import cn.edu.ustc.scheduler.ChatAssistantService
import cn.edu.ustc.scheduler.MessageListener
import cn.edu.ustc.scheduler.ReminderReceiver
import cn.edu.ustc.scheduler.ReminderScheduler

/** What the system currently allows the app to do; read fresh on every render. */
data class SystemStatus(
    val notificationAccess: Boolean,
    val listenerConnected: Boolean,
    val calendar: Boolean,
    val notifications: Boolean,
    val exactAlarms: Boolean,
    val accessibilityEnabled: Boolean,
    val accessibilityConnected: Boolean,
) {
    companion object {
        fun read(context: Context): SystemStatus {
            val pkg = context.packageName + "/"
            val resolver = context.contentResolver
            val accessibility = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            return SystemStatus(
                notificationAccess = Settings.Secure.getString(resolver, "enabled_notification_listeners").orEmpty().contains(pkg),
                listenerConnected = MessageListener.connected,
                calendar = CalendarBridge.hasPermission(context),
                notifications = ReminderReceiver.canNotify(context),
                exactAlarms = Build.VERSION.SDK_INT < 31 || ReminderScheduler.hasExactAlarmAccess(context),
                accessibilityEnabled = accessibility.contains(pkg),
                accessibilityConnected = ChatAssistantService.connected,
            )
        }

        /** HarmonyOS/EMUI block background service binding unless the app is set to manual launch management. */
        val huaweiFamily: Boolean
            get() = Build.MANUFACTURER.equals("HUAWEI", ignoreCase = true) || Build.MANUFACTURER.equals("HONOR", ignoreCase = true)
    }
}

/** The permissions the app needs to work on its own; the home page lists the missing ones. */
enum class SetupStep(val title: String, val detail: String) {
    NOTIFICATION_ACCESS("读取群通知", "从 QQ、微信等应用的通知里自动找出任务"),
    NOTIFICATION_RECONNECT("重新连接通知读取", "已授权，但服务没有连上。到系统设置里关掉再打开"),
    CALENDAR("写入系统日历", "任务会出现在独立的“蜗壳日程”日历里"),
    NOTIFICATIONS("发送提醒", "截止前 15 分钟提醒，早晚推送计划"),
}

/** Missing steps in the order the user should fix them; empty when everything needed is on. */
fun SystemStatus.missingSetup(): List<SetupStep> = listOfNotNull(
    when {
        !notificationAccess -> SetupStep.NOTIFICATION_ACCESS
        !listenerConnected -> SetupStep.NOTIFICATION_RECONNECT
        else -> null
    },
    SetupStep.CALENDAR.takeIf { !calendar },
    SetupStep.NOTIFICATIONS.takeIf { !notifications },
)

/** System settings and permission requests; implemented by MainActivity, which owns the request codes. */
interface SystemActions {
    fun openNotificationAccess()
    /** Requests calendar access, or re-syncs the calendar when it is already granted. */
    fun fixCalendar()
    /** Requests the notification permission, or opens the app's notification settings. */
    fun fixNotifications()
    fun openExactAlarm()
    fun openAccessibility()
    fun openAppDetails()
    fun openAppNotifications(packageName: String)
}

/** Routes a setup step to the system action that fixes it. */
fun SystemActions.fix(step: SetupStep) = when (step) {
    SetupStep.NOTIFICATION_ACCESS, SetupStep.NOTIFICATION_RECONNECT -> openNotificationAccess()
    SetupStep.CALENDAR -> fixCalendar()
    SetupStep.NOTIFICATIONS -> fixNotifications()
}
