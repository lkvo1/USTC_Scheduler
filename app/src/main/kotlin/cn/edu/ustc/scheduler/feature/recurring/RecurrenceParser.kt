package cn.edu.ustc.scheduler.feature.recurring

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** The semester as the timetable sync knows it: its first Monday and how many teaching weeks it has. */
data class Term(val firstMonday: LocalDate, val weeks: Int) {
    fun weekStart(week: Int): LocalDate = firstMonday.plusWeeks((week - 1).toLong())
    fun weekEnd(week: Int): LocalDate = weekStart(week).plusDays(6)
    /** The Sunday of the last teaching week. */
    val last: LocalDate get() = weekEnd(weeks)
}

/**
 * What one sentence says about a repeating task. Parts it does not say are null: [time] (the form
 * then asks, or uses 23:59 like other deadlines without a time) and [end] (no end given and no
 * semester to assume one from).
 */
data class RecurrenceDraft(
    val title: String,
    val days: Set<DayOfWeek>,
    val time: LocalTime?,
    val everyWeeks: Int,
    val anchor: LocalDate?,
    val cycleName: String,
    val start: LocalDate,
    val end: LocalDate?,
    /** Where [end] came from when it is not a plain date: "本学期结束", "第 16 周结束". */
    val endNote: String?,
)

/**
 * Reads a repeating task from one Chinese sentence, such as "这学期每周一上午9点45提交电磁学C作业"
 * or "单周周三下午2点组会，到第16周". Local rules only; nothing is sent anywhere.
 *
 * Weekdays: 每周一 / 每周一、三 / 每周一三五 / 每天 / 每个工作日 / 每周末; 每两周、隔周、单周、双周
 * before the weekday. Time: 9:45, 上午9点45, 下午三点半, 晚上8点. Range: 这学期 (the semester end,
 * also assumed when nothing is said), 到第16周, 第3到16周, 从第3周起, 到12月31日, 接下来8周, 下周起.
 */
object RecurrenceParser {
    private const val DAY = "[一二三四五六日天1-7]"
    private const val WEEK_WORD = "(?:周|星期|礼拜)"
    private const val NUMBER = "(\\d{1,2}|[零〇一二两三四五六七八九十]{1,3})"
    private const val TO = "(?:到|至|直到|截至|截止到)"

    /** A listed weekday; a digit only when it does not start a time or a count ("每周3次", "每周一 13:00"). */
    private const val LISTED_DAY = "(?:[一二三四五六日天]|[1-7](?![次点:：\\d]))"
    private val DAY_LIST = "((?:\\s*(?:[、,，/]|和|及|与)?\\s*$WEEK_WORD?\\s*$LISTED_DAY)+)"
    private val CYCLE = Regex("(每两周|每隔一周|隔周|单周|双周)的?\\s*$WEEK_WORD?$DAY_LIST")
    private val WEEKLY = Regex("每个?$WEEK_WORD$DAY_LIST")
    private val DAILY = Regex("每天|每日|天天")
    private val WORKDAYS = Regex("每个?工作日")
    private val WEEKENDS = Regex("每个?周末")

    private val TIME = Regex(
        "(凌晨|早上|早晨|清晨|上午|中午|午后|下午|傍晚|晚上|夜里|夜间)?\\s*$NUMBER\\s*(?:[:：]\\s*([0-5]\\d)|点|时)" +
            "\\s*(?:(半)|(一刻)|(三刻)|$NUMBER\\s*分?)?",
    )

    private val TERM = Regex("(?:这|本|这个|整个)学期")
    private val WEEK_SPAN = Regex("第\\s*$NUMBER\\s*$WEEK_WORD?\\s*(?:到|至|-|~|～|—)\\s*第?\\s*$NUMBER\\s*$WEEK_WORD")
    private val UNTIL_WEEK = Regex("$TO\\s*第\\s*$NUMBER\\s*$WEEK_WORD")
    private val FROM_WEEK = Regex("从?第\\s*$NUMBER\\s*$WEEK_WORD\\s*(?:开始|起)")
    private val UNTIL_DATE = Regex("$TO\\s*(?:(\\d{4})\\s*年\\s*)?(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?")
    private val FROM_DATE = Regex("从?(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?\\s*(?:开始|起)")
    private val FOR_WEEKS = Regex("(?:接下来|之后|往后|未来|连续|持续)\\s*$NUMBER\\s*个?$WEEK_WORD")
    private val NEXT_WEEK = Regex("从?下个?$WEEK_WORD(?:开始|起)")

    private val LEADING = Regex("^(?:[\\s，,。.、；;：:]|我们|我|大家|都要|都得|需要|要|得|的|前|之前|以前|截止)+")
    private val TRAILING = Regex("(?:[\\s，,。.、；;：:!！~～]|截止|之前|以前|前)+$")

    /** Whether [text] names a repeat at all ("每周…", "每天…", "单周…"), for the extraction preview's suggestion. */
    fun looksRecurring(text: String): Boolean =
        CYCLE.containsMatchIn(text) || WEEKLY.containsMatchIn(text) || DAILY.containsMatchIn(text) ||
            WORKDAYS.containsMatchIn(text) || WEEKENDS.containsMatchIn(text)

    /** Null when [text] does not say how the task repeats. */
    fun parse(text: String, today: LocalDate, term: Term?): RecurrenceDraft? {
        val removed = ArrayList<IntRange>()
        fun take(match: MatchResult?): MatchResult? = match?.also { removed += it.range }

        var everyWeeks = 1
        var cycleName = "每两周"
        var parity: String? = null
        val days: Set<DayOfWeek> = run {
            take(CYCLE.find(text))?.let { m ->
                everyWeeks = 2
                when (m.groupValues[1]) {
                    "单周", "双周" -> {
                        parity = m.groupValues[1]
                        cycleName = m.groupValues[1]
                    }
                }
                return@run dayList(m.groupValues[2])
            }
            take(WEEKLY.find(text))?.let { return@run dayList(it.groupValues[1]) }
            take(WORKDAYS.find(text))?.let { return@run RecurringRule.DAY_ORDER.take(5).toSet() }
            take(WEEKENDS.find(text))?.let { return@run setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
            take(DAILY.find(text))?.let { return@run RecurringRule.DAY_ORDER.toSet() }
            return null
        }

        val time = take(TIME.find(text))?.let(::time)

        var start = today
        var end: LocalDate? = null
        var endNote: String? = null
        take(WEEK_SPAN.find(text))?.let { m ->
            if (term != null) {
                start = maxOf(today, term.weekStart(number(m.groupValues[1])))
                end = term.weekEnd(number(m.groupValues[2]))
                endNote = "第 ${number(m.groupValues[2])} 周结束"
            }
        }
        take(FROM_WEEK.find(text))?.let { m -> if (term != null) start = maxOf(today, term.weekStart(number(m.groupValues[1]))) }
        take(NEXT_WEEK.find(text))?.let { start = RecurringRule.monday(today).plusWeeks(1) }
        take(FROM_DATE.find(text))?.let { m -> date(today, null, m.groupValues[1], m.groupValues[2])?.let { start = maxOf(today, it) } }
        take(UNTIL_WEEK.find(text))?.let { m ->
            if (term != null) {
                end = term.weekEnd(number(m.groupValues[1]))
                endNote = "第 ${number(m.groupValues[1])} 周结束"
            }
        }
        take(UNTIL_DATE.find(text))?.let { m ->
            end = date(today, m.groupValues[1].ifEmpty { null }, m.groupValues[2], m.groupValues[3])
            endNote = null
        }
        take(FOR_WEEKS.find(text))?.let { m ->
            end = start.plusWeeks(number(m.groupValues[1]).toLong()).minusDays(1)
            endNote = null
        }
        val saidTerm = take(TERM.find(text)) != null
        if (end == null && term != null && (saidTerm || !term.last.isBefore(today))) {
            end = term.last
            endNote = "本学期结束"
        }

        // Every other week counts from the week of the first occurrence, or the teaching weeks' parity.
        val anchor = when {
            everyWeeks == 1 -> null
            parity == "单周" && term != null -> term.firstMonday
            parity == "双周" && term != null -> term.firstMonday.plusWeeks(1)
            else -> firstDay(start, days)?.let(RecurringRule::monday) ?: RecurringRule.monday(start)
        }
        return RecurrenceDraft(title(text, removed), days, time, everyWeeks, anchor, cycleName, start, end, endNote)
    }

    private fun dayList(text: String): Set<DayOfWeek> =
        Regex(DAY).findAll(text.replace(Regex("周|星期|礼拜"), "")).map { day(it.value) }.toSet()

    private fun day(c: String): DayOfWeek = when (c) {
        "一", "1" -> DayOfWeek.MONDAY
        "二", "2" -> DayOfWeek.TUESDAY
        "三", "3" -> DayOfWeek.WEDNESDAY
        "四", "4" -> DayOfWeek.THURSDAY
        "五", "5" -> DayOfWeek.FRIDAY
        "六", "6" -> DayOfWeek.SATURDAY
        else -> DayOfWeek.SUNDAY
    }

    private fun firstDay(from: LocalDate, days: Set<DayOfWeek>): LocalDate? =
        (0L..6L).map { from.plusDays(it) }.firstOrNull { it.dayOfWeek in days }

    private fun time(m: MatchResult): LocalTime? {
        val g = m.groupValues
        var hour = number(g[2])
        val minute = when {
            g[3].isNotEmpty() -> g[3].toInt()
            g[4].isNotEmpty() -> 30
            g[5].isNotEmpty() -> 15
            g[6].isNotEmpty() -> 45
            g[7].isNotEmpty() -> number(g[7])
            else -> 0
        }
        when (g[1]) {
            "下午", "午后", "傍晚", "晚上", "夜里", "夜间" -> if (hour < 12) hour += 12
            "中午" -> if (hour in 1..5) hour += 12
            "凌晨" -> if (hour == 12) hour = 0
        }
        return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
    }

    /** A month and day without a year means the next such day from [today]. */
    private fun date(today: LocalDate, year: String?, month: String, day: String): LocalDate? = runCatching {
        if (year != null) return@runCatching LocalDate.of(year.toInt(), month.toInt(), day.toInt())
        val thisYear = LocalDate.of(today.year, month.toInt(), day.toInt())
        if (thisYear.isBefore(today)) thisYear.plusYears(1) else thisYear
    }.getOrNull()

    /** 0–99 in digits or Chinese numerals ("九", "十一", "四十五", "两"). */
    internal fun number(text: String): Int {
        text.toIntOrNull()?.let { return it }
        val digits = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        val ten = text.indexOf('十')
        if (ten < 0) return text.fold(0) { acc, c -> acc * 10 + (digits[c] ?: 0) }
        val tens = if (ten == 0) 1 else digits[text[ten - 1]] ?: 1
        val ones = text.substring(ten + 1).firstOrNull()?.let { digits[it] } ?: 0
        return tens * 10 + ones
    }

    /** The sentence without the parts that described when it repeats, and without filler around it. */
    private fun title(text: String, removed: List<IntRange>): String {
        val kept = StringBuilder()
        text.forEachIndexed { index, c -> kept.append(if (removed.any { index in it }) ' ' else c) }
        return kept.toString()
            .split(Regex("[，,。；;]"))
            .map { it.replace(LEADING, "").replace(TRAILING, "").replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("，")
    }
}
