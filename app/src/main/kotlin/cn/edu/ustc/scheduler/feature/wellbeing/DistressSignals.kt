package cn.edu.ustc.scheduler.feature.wellbeing

/**
 * Local check for phrases about suicide or self-harm in text the user writes in this module.
 * It errs on the side of matching: a false hit only shows the help card once more, while the
 * always-visible help entry covers what the list misses. Matched text is never sent to a model,
 * and nothing records which phrase matched.
 */
object DistressSignals {
    private val PHRASES = listOf(
        "不想活", "活不下去", "活着没意思", "活着没意义", "不想再活",
        "想死", "去死", "寻死", "求死", "自杀", "轻生",
        "结束生命", "结束自己", "结束一切", "了结自己", "了断自己",
        "伤害自己", "自残", "自伤", "割腕", "跳楼", "跳河", "吞药",
        "不想醒来", "消失算了", "离开这个世界", "没有我会更好", "撑不下去了",
        "suicide", "killmyself", "selfharm",
    )

    fun matches(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val normalized = normalize(text)
        return PHRASES.any { normalized.contains(it) }
    }

    /** Full-width to half-width, lower case, all whitespace removed ("想 死" still matches). */
    fun normalize(text: String): String = buildString {
        for (ch in text) {
            val c = when (ch) {
                '　' -> ' '
                in '！'..'～' -> ch - 0xFEE0
                else -> ch
            }
            if (!c.isWhitespace()) append(c.lowercaseChar())
        }
    }
}
