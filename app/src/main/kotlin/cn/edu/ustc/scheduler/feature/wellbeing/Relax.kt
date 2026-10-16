package cn.edu.ustc.scheduler.feature.wellbeing

enum class BreathPhase(val label: String) { IN("吸气"), HOLD("停一下"), OUT("呼气") }

data class BreathStep(val phase: BreathPhase, val seconds: Int)

/** The two rhythms on the breathing page, about one minute each. */
enum class BreathingPattern(val label: String, val detail: String, val steps: List<BreathStep>) {
    BALANCED("平衡呼吸", "吸 4 秒，呼 4 秒", listOf(BreathStep(BreathPhase.IN, 4), BreathStep(BreathPhase.OUT, 4))),
    FOUR_SEVEN_EIGHT(
        "4-7-8", "吸 4 秒，停 7 秒，呼 8 秒",
        listOf(BreathStep(BreathPhase.IN, 4), BreathStep(BreathPhase.HOLD, 7), BreathStep(BreathPhase.OUT, 8)),
    ),
    ;

    val cycleSeconds: Int get() = steps.sumOf { it.seconds }

    /** Whole cycles closest to [seconds], at least one: 8 for balanced breathing, 3 for 4-7-8. */
    fun cycles(seconds: Int = 60): Int = maxOf(1, Math.round(seconds.toDouble() / cycleSeconds).toInt())
}

/** The 5-4-3-2-1 grounding exercise, one step per screen. */
object Grounding {
    val steps = listOf(
        "看看周围，说出 5 样你能看到的东西。",
        "注意 4 种你能摸到或感觉到的东西，比如脚踩着地面、衣服贴着皮肤。",
        "听一听，说出 3 种你听到的声音。",
        "找出 2 种你能闻到的气味。闻不到的话，想两种你喜欢的气味。",
        "说出 1 种你现在能尝到的味道，或者喝一口水。",
    )
}
