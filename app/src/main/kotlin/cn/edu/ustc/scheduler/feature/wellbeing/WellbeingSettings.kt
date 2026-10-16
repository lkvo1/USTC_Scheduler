package cn.edu.ustc.scheduler.feature.wellbeing

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Switches for the 心情与休息 group, in SharedPreferences("wellbeing"). Only the gentle overdue
 * wording is on by default; everything that collects data is opt-in. Written with commit() so
 * device checks that flip a switch and kill the process see the new value.
 */
object WellbeingSettings {
    const val FILE = "wellbeing"
    const val GENTLE_OVERDUE = "gentle_overdue"
    const val CHECK_IN = "check_in"
    const val EVENING_QUESTION = "evening_question"
    const val WEEK_LOAD = "week_load"
    const val WORRY_REMINDER = "worry_reminder"
    private const val WORRY_DAY = "worry_day"
    private const val WORRY_HOUR = "worry_hour"

    // Cached so the home page and notifications can decide without opening the database.
    private const val LAST_CHECK_IN_DAY = "last_check_in_day"
    private const val RECORDED_DAYS = "recorded_days"
    private const val LAST_HELP_SUGGESTED_AT = "last_help_suggested_at"

    private val DEFAULTS = mapOf(GENTLE_OVERDUE to true)

    fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @JvmStatic
    fun enabled(context: Context, key: String): Boolean = prefs(context).getBoolean(key, DEFAULTS[key] ?: false)

    @JvmStatic
    fun set(context: Context, key: String, value: Boolean) = prefs(context).edit(commit = true) { putBoolean(key, value) }

    @JvmStatic
    fun gentleOverdue(context: Context): Boolean = enabled(context, GENTLE_OVERDUE)

    fun reviewTime(context: Context): ReviewTime {
        val p = prefs(context)
        return WorryModel.reviewTime(p.getInt(WORRY_DAY, WorryModel.defaultReview.day.value), p.getInt(WORRY_HOUR, WorryModel.defaultReview.hour))
    }

    fun setReviewTime(context: Context, time: ReviewTime) = prefs(context).edit(commit = true) {
        putInt(WORRY_DAY, time.day.value)
        putInt(WORRY_HOUR, time.hour)
    }

    /** epochDay of the last check-in, or Long.MIN_VALUE before the first. */
    fun lastCheckInDay(context: Context): Long = prefs(context).getLong(LAST_CHECK_IN_DAY, Long.MIN_VALUE)

    fun recordedDays(context: Context): Int = prefs(context).getInt(RECORDED_DAYS, 0)

    fun lastHelpSuggestedAt(context: Context): Long = prefs(context).getLong(LAST_HELP_SUGGESTED_AT, 0)

    fun markHelpSuggested(context: Context, at: Long) = prefs(context).edit(commit = true) { putLong(LAST_HELP_SUGGESTED_AT, at) }

    internal fun cacheCounts(context: Context, lastDay: Long?, days: Int) = prefs(context).edit(commit = true) {
        if (lastDay == null) remove(LAST_CHECK_IN_DAY) else putLong(LAST_CHECK_IN_DAY, lastDay)
        putInt(RECORDED_DAYS, days)
    }

    /** After 删除全部心情数据: the cached counts go, the switches stay. */
    internal fun forgetData(context: Context) = prefs(context).edit(commit = true) {
        remove(LAST_CHECK_IN_DAY)
        remove(RECORDED_DAYS)
        remove(LAST_HELP_SUGGESTED_AT)
    }
}
