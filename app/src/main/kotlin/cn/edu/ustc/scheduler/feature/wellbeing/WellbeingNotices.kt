package cn.edu.ustc.scheduler.feature.wellbeing

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import java.time.LocalDate

/** The home check-in prompt and the breathing shortcut on exam reminders. */
object WellbeingNotices {
    private const val REQUEST_RELAX = 7301

    /** The home page's check-in card, or null when check-ins are off or today already has one. */
    @JvmStatic
    fun homePrompt(context: Context, today: LocalDate): CheckInPrompt? {
        if (!WellbeingSettings.enabled(context, WellbeingSettings.CHECK_IN)) return null
        if (WellbeingSettings.lastCheckInDay(context) == today.toEpochDay()) return null
        return CheckInPrompt(WellbeingSettings.recordedDays(context))
    }

    /** "放松一分钟" on exam reminders: opens the breathing page. */
    @JvmStatic
    fun relaxAction(context: Context): Notification.Action {
        val intent = WellbeingActivity.intent(context, WellbeingPage.BREATHING).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(context, REQUEST_RELAX, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_popup_reminder), "放松一分钟", pending).build()
    }
}
