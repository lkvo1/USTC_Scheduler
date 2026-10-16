package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The four Mood Meter quadrants: energy (high or low) by pleasantness. Each offers a handful of
 * words; [energy] and [pleasantness] are stored as +1 / -1 so a finer scale can come later.
 */
enum class Quadrant(val energy: Int, val pleasantness: Int, val label: String, val words: List<String>) {
    HIGH_UNPLEASANT(1, -1, "有精神，不太舒服", listOf("紧张", "着急", "烦躁", "慌", "生气")),
    HIGH_PLEASANT(1, 1, "有精神，挺舒服", listOf("期待", "开心", "有干劲", "兴奋", "自信")),
    LOW_UNPLEASANT(-1, -1, "没精神，不太舒服", listOf("累", "低落", "失望", "孤单", "无聊", "麻木")),
    LOW_PLEASANT(-1, 1, "没精神，挺舒服", listOf("平静", "放松", "踏实", "满足", "困了")),
    ;

    val unpleasant: Boolean get() = pleasantness < 0

    companion object {
        /** Null for an entry that only holds a reflection answer. */
        fun of(energy: Int, pleasantness: Int): Quadrant? =
            entries.firstOrNull { it.energy == Integer.signum(energy) && it.pleasantness == Integer.signum(pleasantness) }
    }
}

/** Optional "because of" tags; [key] is what the database stores. */
enum class Reason(val key: String, val label: String) {
    COURSE("course", "课程"),
    ASSIGNMENT("assignment", "作业"),
    EXAM("exam", "考试"),
    FUTURE("future", "去向"),
    PEOPLE("people", "人际"),
    FAMILY("family", "家里"),
    BODY("body", "身体"),
    SLEEP("sleep", "睡眠"),
    ;

    companion object {
        fun of(key: String): Reason? = entries.firstOrNull { it.key == key }
    }
}

enum class MoodKind { MOMENT, DAY }

/** One check-in. [note] is the one-line text or the evening question's answer; stored encrypted. */
data class MoodEntry(
    val id: String = UUID.randomUUID().toString(),
    val at: Long,
    val kind: MoodKind = MoodKind.DAY,
    val energy: Int = 0,
    val pleasantness: Int = 0,
    val words: List<String> = emptyList(),
    val reasons: List<Reason> = emptyList(),
    val note: String? = null,
) {
    val quadrant: Quadrant? get() = Quadrant.of(energy, pleasantness)
}

/** Counting and gentle nudges over check-ins. Pure JVM so the rules are unit tested. */
object MoodModel {
    const val NOTE_LIMIT = 200
    /** This many check-ins in a row in the low-energy, unpleasant quadrant suggest talking to someone. */
    const val LOW_STREAK = 5
    const val HELP_COOLDOWN_DAYS = 14L
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    fun date(at: Long, zone: ZoneId = CAMPUS_ZONE): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** Days with at least one entry. A missed day never resets anything; there is no streak. */
    fun recordedDays(entries: List<MoodEntry>, zone: ZoneId = CAMPUS_ZONE): Int = entries.map { date(it.at, zone) }.distinct().size

    fun hasEntryOn(entries: List<MoodEntry>, day: LocalDate, zone: ZoneId = CAMPUS_ZONE): Boolean = entries.any { date(it.at, zone) == day }

    /**
     * True when the last [LOW_STREAK] check-ins that picked a quadrant were all low-energy and
     * unpleasant, and the suggestion has not been shown in the last [HELP_COOLDOWN_DAYS] days.
     */
    fun suggestHelp(entries: List<MoodEntry>, lastSuggestedAt: Long, now: Long): Boolean {
        if (lastSuggestedAt > 0 && now - lastSuggestedAt < HELP_COOLDOWN_DAYS * DAY_MILLIS) return false
        val recent = entries.filter { it.quadrant != null }.sortedByDescending { it.at }.take(LOW_STREAK)
        return recent.size == LOW_STREAK && recent.all { it.quadrant == Quadrant.LOW_UNPLEASANT }
    }

    /** Trims and caps the free text; blank becomes null. */
    fun cleanNote(text: String?): String? = text?.trim()?.take(NOTE_LIMIT)?.takeIf { it.isNotEmpty() }
}

/** The evening review's extra question, one per day in rotation. */
object EveningQuestions {
    val all = listOf(
        "今天做成了哪件事，哪怕很小？",
        "今天有什么比预想的顺利？",
        "明天最想先解决哪一件？",
    )

    @JvmStatic
    fun forDay(day: LocalDate): String = all[Math.floorMod(day.toEpochDay(), all.size.toLong()).toInt()]
}
