package cn.edu.ustc.scheduler.feature.task

import cn.edu.ustc.scheduler.Task
import java.time.Instant
import java.time.ZoneId

data class HomeworkReview(val notice: Task, val candidates: List<Task>, val automatic: Boolean)

/** Compare a chat assignment with the whole BB batch before deciding whether there is one answer. */
object HomeworkMatch {
    private const val DAY = 86_400_000L
    private val campusZone = ZoneId.of("Asia/Shanghai")
    private val homework = Regex("作业|习题|题集|报告|论文|实验|assignment|homework|problemset")
    private val kind = Regex("测验|考试|问卷|投票|签到|报名|讲座|答疑|评教")
    private val changedDeadline = Regex("延期|推迟|延后|提前到|改到|改为|延至|顺延")
    private val specificKind = Regex("报告|论文|题集|习题")
    private const val NUMBER = "[0-9零〇一二两三四五六七八九十]+"
    private val ordinal = Regex("第($NUMBER)(次|份|章|周|轮|节|题)|(?:作业|习题集|homework|assignment|hw)($NUMBER)(?![0-9月日点时])")
    private val actions = Regex("请|记得|别忘了?|务必|大家|同学们|提交|上交|交一下|交|完成|本次|这次|本周|今天|今晚|之前|作业|习题集?|纸质版|电子版|的")
    private val groupEnding = Regex("(?:课程|教学|交流|通知|作业|班级|学习|讨论|答疑|大)?群(?:[0-9]+)?$")
    private val abbreviations = mapOf("线代" to "线性代数", "高数" to "高等数学", "大物" to "大学物理")

    @JvmStatic fun chatSource(source: String): Boolean =
        source.substringAfter(" · ", "").isNotBlank() && source.substringBefore(" · ") !in
            setOf("BB", "邮箱", "课程主页", "重复任务")

    @JvmStatic fun isNotice(task: Task): Boolean {
        val title = TaskMatch.key(task.title)
        return chatSource(task.source) && !kind.containsMatchIn(title) &&
            (homework.containsMatchIn(title) || (title.isNotEmpty() && task.originalText.contains(task.title) &&
                homework.containsMatchIn(task.originalText) && task.originalText.lines().size == 1))
    }

    private fun number(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        fun digit(s: String) = "零一二三四五六七八九".indexOf(s.replace("两", "二").replace("〇", "零")).takeIf { s.length == 1 && it >= 0 }
        if ('十' !in raw) return digit(raw)
        val tens = raw.substringBefore('十')
        val units = raw.substringAfter('十')
        return (if (tens.isEmpty()) 1 else digit(tens) ?: return null) * 10 +
            (if (units.isEmpty()) 0 else digit(units) ?: return null)
    }

    private fun identifiers(text: String) = ordinal.findAll(text).mapNotNull {
        val unit = it.groupValues[2].let { unit -> if (unit in listOf("", "份", "轮")) "次" else unit }
        number(it.groupValues[1].ifEmpty { it.groupValues[3] })?.let { n -> unit to n }
    }.toSet()

    private fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(campusZone).toLocalDate()

    fun sameDatedNotice(first: Task, next: Task): Boolean {
        if (first.source != next.source || first.dueAt <= 0 || !TaskMatch.same(first.title, first.dueAt, next.title, next.dueAt)) return false
        val title = TaskMatch.key(next.title)
        return title.replace(actions, "").length >= 2 &&
            identifiers(TaskMatch.key(first.originalText)) == identifiers(TaskMatch.key(next.originalText))
    }

    @JvmStatic fun receivedDay(task: Task): Long = date(task.createdAt).toEpochDay()

    private data class Candidate(val bb: Task, val identified: Boolean, val certain: Boolean, val sameClock: Boolean)

    fun conflicts(notice: Task, bb: Task): Boolean {
        if (notice.dueAt <= 0 || bb.dueAt <= 0) return false
        if (TaskMatch.minute(notice.dueAt) == TaskMatch.minute(bb.dueAt)) return false
        val dateOnly = notice.notes.contains("暂按") && notice.notes.contains("23:59")
        return !dateOnly || date(notice.dueAt) != date(bb.dueAt)
    }

    fun review(notice: Task, assignments: List<Task>, boundCourse: String?, dismissed: Set<String>): HomeworkReview? {
        if (!isNotice(notice)) return null
        val title = TaskMatch.key(notice.title)
        val group = TaskMatch.key(notice.source.substringAfter(" · ")).replace(groupEnding, "")
        val fromText = identifiers(TaskMatch.key(notice.originalText))
        val fromTitle = identifiers(title)
        val ids = fromTitle.ifEmpty { fromText }
        val sourceText = TaskMatch.key(notice.originalText)
        val courses = assignments.map { TaskMatch.key(it.source.substringAfter("BB · ", "")) }.toSet()
        val namedCourses = courses.filter { it.length >= 2 && (title.contains(it) || sourceText.contains(it)) }
        val changing = changedDeadline.containsMatchIn(notice.originalText + notice.title)
        val candidates = assignments.mapNotNull { bb ->
            val course = bb.source.substringAfter("BB · ", "")
            val name = TaskMatch.key(course)
            val bbTitle = TaskMatch.key(bb.title)
            if (bbTitle.isEmpty() || kind.containsMatchIn(bbTitle)) return@mapNotNull null
            if (boundCourse != null && boundCourse != course) return@mapNotNull null
            if (namedCourses.isNotEmpty() && name !in namedCourses) return@mapNotNull null
            val courseKnown = name.isNotEmpty() && (boundCourse == course || group == name || namedCourses.singleOrNull() == name)
            val abbreviation = abbreviations[group]
            val abbreviated = abbreviation != null && name.startsWith(abbreviation)
            val courseInGroup = name.length >= 2 && group.contains(name)
            val bbIds = identifiers(bbTitle)
            if (ids.any { (unit, n) -> bbIds.any { it.first == unit && it.second != n } }) return@mapNotNull null
            val noticeKind = specificKind.find(title)?.value
            val bbKind = specificKind.find(bbTitle)?.value
            if (noticeKind != null && bbKind != null && noticeKind != bbKind && setOf(noticeKind, bbKind) != setOf("题集", "习题"))
                return@mapNotNull null
            val sameNumber = ids.isNotEmpty() && bbIds.containsAll(ids)
            val specificName = bbTitle.replace(name, "").replace(ordinal, "").replace(actions, "")
            val sameName = specificName.length >= 2 && title.contains(specificName)
            if (!courseKnown && !abbreviated && !courseInGroup && !sameName) return@mapNotNull null
            val reference = notice.dueAt.takeIf { it > 0 } ?: notice.createdAt
            val target = bb.dueAt.takeIf { it > 0 } ?: bb.createdAt
            val distance = target - reference
            if (distance !in -7 * DAY..14 * DAY) return@mapNotNull null
            val explicit = sameNumber || sameName
            if (bb.completed && !explicit && (!courseKnown || kotlin.math.abs(distance) > DAY)) return@mapNotNull null
            if (!explicit && (distance < -DAY || distance > 7 * DAY)) return@mapNotNull null
            val compatible = !conflicts(notice, bb)
            val subject = notice.title.takeWhile { it !in "，,。；;\n" }.substringBefore("交到").substringBefore("送到")
            val simple = TaskMatch.key(subject).replace(name, "").replace(actions, "").isEmpty()
            val dueSoon = bb.dueAt > 0 && distance in 0..DAY
            val exactTime = notice.dueAt > 0 && bb.dueAt > 0 && compatible
            // An exact identifier can disambiguate two open assignments in one course.
            val certain = courseKnown && compatible && !changing && !bb.completed && !notice.completed &&
                namedCourses.size <= 1 && (group !in courses || group == name) &&
                (fromTitle.isNotEmpty() || fromText.size <= 1) &&
                (explicit || (ids.isEmpty() && simple && (exactTime || dueSoon)))
            val sameClock = notice.dueAt > 0 && !notice.notes.contains("暂按") &&
                TaskMatch.minute(notice.dueAt) == TaskMatch.minute(bb.dueAt)
            Candidate(bb, explicit, certain, sameClock)
        }
        val identified = candidates.filter { it.identified }
        val clock = candidates.filter { it.sameClock }
        val eligible = when {
            identified.size == 1 && identified.single().certain -> identified
            identified.isEmpty() && clock.size == 1 && clock.single().certain -> clock
            else -> candidates
        }
        val remaining = eligible.filterNot { it.bb.importKey in dismissed }
        if (remaining.isEmpty()) return null
        return HomeworkReview(notice, remaining.map { it.bb }, eligible.size == 1 && remaining.single().certain)
    }
}
