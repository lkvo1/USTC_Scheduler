package cn.edu.ustc.scheduler.feature.task

import java.text.Normalizer
import java.util.Locale

/**
 * Whether a newly extracted task is one the user already has: the same deadline (to the minute,
 * or both without one) and the same thing to do. Titles are compared without spaces, punctuation
 * and case; one may also contain the other ("交电磁学C作业" and "提交电磁学C作业") when the shorter
 * one is long enough to say something on its own. TaskStore drops such imports.
 */
object TaskMatch {
    /** A contained title shorter than this ("作业", "报告") says too little to call two tasks the same. */
    private const val MIN_CONTAINED = 4
    private const val MINUTE = 60_000L
    private val NOISE = Regex("[\\s\\p{P}\\p{S}]+")
    /** TaskStore's title for an extracted task without one; two of them are not the same task. */
    private const val PLACEHOLDER = "待确认任务"

    /** The title as compared: lower case, without whitespace, punctuation or symbols. */
    @JvmStatic
    fun key(title: String?): String = Normalizer.normalize(title.orEmpty(), Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(NOISE, "")

    /** The deadline's minute, so a few seconds' difference does not make two tasks different. */
    @JvmStatic
    fun minute(dueAt: Long): Long = if (dueAt <= 0) 0 else dueAt / MINUTE

    @JvmStatic
    fun same(title: String?, dueAt: Long, otherTitle: String?, otherDueAt: Long): Boolean {
        if (minute(dueAt) != minute(otherDueAt)) return false
        val a = key(title)
        val b = key(otherTitle)
        if (a.isEmpty() || b.isEmpty() || a == key(PLACEHOLDER) || b == key(PLACEHOLDER)) return false
        if (a == b) return true
        val (shorter, longer) = if (a.length <= b.length) a to b else b to a
        return shorter.length >= MIN_CONTAINED && longer.contains(shorter)
    }
}
