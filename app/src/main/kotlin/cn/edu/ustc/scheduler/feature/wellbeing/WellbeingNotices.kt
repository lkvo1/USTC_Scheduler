package cn.edu.ustc.scheduler.feature.wellbeing

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import java.time.Instant
import java.time.LocalDate

/** What the wellbeing switches add to ReminderReceiver's notifications and MainActivity's plan dialog. */
object WellbeingNotices {
    private const val REQUEST_RELAX = 7301

    /** The evening review offers "记一下今天" when either switch is on. */
    @JvmStatic
    fun offersCheckIn(context: Context): Boolean =
        WellbeingSettings.enabled(context, WellbeingSettings.CHECK_IN) || WellbeingSettings.enabled(context, WellbeingSettings.EVENING_QUESTION)

    /** Lines appended to the evening review notification; empty when both switches are off. */
    @JvmStatic
    fun eveningLines(context: Context, now: Long): String {
        val today = Instant.ofEpochMilli(now).atZone(CAMPUS_ZONE).toLocalDate()
        return eveningLines(
            checkIn = WellbeingSettings.enabled(context, WellbeingSettings.CHECK_IN),
            checkedInToday = WellbeingSettings.lastCheckInDay(context) == today.toEpochDay(),
            question = WellbeingSettings.enabled(context, WellbeingSettings.EVENING_QUESTION),
            today = today,
        )
    }

    fun eveningLines(checkIn: Boolean, checkedInToday: Boolean, question: Boolean, today: LocalDate): String {
        val lines = ArrayList<String>()
        if (checkIn && !checkedInToday) lines += WellbeingCopy.EVENING_CHECK_IN
        if (question) lines += WellbeingCopy.eveningQuestion(EveningQuestions.forDay(today))
        return if (lines.isEmpty()) "" else "\n\n" + lines.joinToString("\n")
    }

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
