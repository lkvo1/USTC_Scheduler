package cn.edu.ustc.scheduler.feature.wellbeing

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.edu.ustc.scheduler.ReminderReceiver
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import java.time.LocalDateTime
import java.util.concurrent.Executors

/**
 * The weekly 担心时间 reminder, the module's only notification of its own. Inexact on purpose:
 * a few minutes late does not matter, and it needs no exact-alarm permission.
 */
object WellbeingAlarms {
    const val ACTION_WORRY_TIME = "cn.edu.ustc.scheduler.WORRY_TIME"
    const val CHANNEL = "wellbeing"
    private const val REQUEST = 7302
    private const val NOTIFICATION_ID = 7303

    /** Sets or clears the next reminder from the current switches. Safe to call often. */
    @JvmStatic
    fun schedule(context: Context) {
        val app = context.applicationContext
        val manager = app.getSystemService(AlarmManager::class.java) ?: return
        val pending = pendingIntent(app)
        manager.cancel(pending)
        if (!WellbeingSettings.enabled(app, WellbeingSettings.WORRY_REMINDER)) return
        val next = WorryModel.nextReview(LocalDateTime.now(CAMPUS_ZONE), WellbeingSettings.reviewTime(app))
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atZone(CAMPUS_ZONE).toInstant().toEpochMilli(), pending)
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST,
        Intent(context, WellbeingReceiver::class.java).setAction(ACTION_WORRY_TIME),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Posts "担心时间到了" when the list is not empty; an empty list sends nothing. */
    internal fun notifyIfPending(context: Context) {
        if (!WellbeingSettings.enabled(context, WellbeingSettings.WORRY_REMINDER) || !ReminderReceiver.canNotify(context)) return
        val count = WellbeingStore(context).use { it.pendingWorryCount() }
        if (count == 0) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "心情与休息", NotificationManager.IMPORTANCE_LOW).apply {
                description = "每周一次的担心时间提醒"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        val open = PendingIntent.getActivity(
            context, REQUEST,
            WellbeingActivity.intent(context, WellbeingPage.WORRIES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val publicVersion = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("蜗壳日程").setContentText("打开应用查看")
            .build()
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(WellbeingCopy.WORRY_TIME_TITLE)
            .setContentText(WellbeingCopy.worryTimeText(count))
            .setContentIntent(open).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicVersion)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}

/** Fires at 担心时间, posts the reminder if needed and books next week's. */
class WellbeingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != WellbeingAlarms.ACTION_WORRY_TIME) return
        val app = context.applicationContext
        val result = goAsync()
        WORK.execute {
            try {
                runCatching { WellbeingAlarms.notifyIfPending(app) }
                runCatching { WellbeingAlarms.schedule(app) }
            } finally {
                result.finish()
            }
        }
    }

    private companion object {
        val WORK = Executors.newSingleThreadExecutor()
    }
}
