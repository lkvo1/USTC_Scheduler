package cn.edu.ustc.scheduler.feature.wellbeing

/**
 * Sentences this module shows, kept in one place so a unit test can hold them to the copy rules
 * in docs/modules/wellbeing.md: no exclamation marks, no "应该", no verdicts on the user's mood.
 */
object WellbeingCopy {
    const val NOT_COUNSELING = "蜗壳不是心理咨询，也不会替你联系任何人。"
    const val PRIVACY = "心情记录只存在这台手机上，文字加密保存，不上传，也不会交给 AI。"
    const val HELP_LINK = "需要找人聊聊 ›"
    const val HELP_INTRO = "心里堵的时候，说给一个人听，往往比一个人扛着好受些。下面这些人可以听你说。"
    const val HELP_CRISIS = "谢谢你愿意写下来。这件事值得和一个人当面说，下面这些人现在就能听你说。"
    const val HELP_FOOTER = "号码是" + HelpResources.CHECKED + "从学校和政府网站查到的，打不通时换一个试试。"

    const val CHECK_IN_TITLE = "今天感觉怎么样"
    const val CHECK_IN_HINT = "选一个最接近的色块就可以。词、原因和一句话都能跳过。"
    const val WORDS_LABEL = "哪个词更贴近？"
    const val REASONS_LABEL = "和什么有关？"
    const val NOTE_LABEL = "想写一句也可以"
    const val CHOOSE_FIRST = "选一个色块，或者写一句话。"
    const val SAVE_FAILED = "没有保存成功，请再试一次。"
    const val SAVED = "记下了"
    const val OFFER_RELAX = "要不要花一分钟放松一下？"
    const val SUGGEST_HELP = "最近几次都不太好。和人聊聊可能会有帮助。"
    const val HOME_PROMPT = "今天感觉怎么样？"
    const val HOME_FIRST = "点一下，两步就能记完"

    const val BREATHING_READY = "准备好了就点开始，跟着圆圈呼吸。"
    const val BREATHING_DONE = "一分钟到了。可以再来一轮，也可以回去做事。"
    const val GROUNDING_INTRO = "慌的时候，把注意力放回身边的东西上。每一步都可以慢慢来。"
    const val GROUNDING_DONE = "做完了。可以再做一遍，或者回去做事。"

    const val HISTORY_EMPTY = "还没有记录。打开心情签到后，首页和晚间复盘会问你一句。"
    const val EXPORT_NOTE = "导出的是明文，交给哪个应用，就等于给它看。"
    const val DELETE_ALL_CONFIRM = "所有心情记录和回答都会从这台手机上删掉，删除后不能恢复。"

    const val EVENING_CHECK_IN = "今天感觉怎么样？打开蜗壳，点两下就能记下。"

    fun recorded(days: Int): String = "已经记了 $days 天。漏记的日子不会清零。"
    fun homeRecorded(days: Int): String = "已经记了 $days 天"
    fun eveningQuestion(question: String): String = "今天的问题：$question"

    /** Every fixed sentence above plus the other user-facing lists, for the copy test. */
    val all: List<String>
        get() = listOf(
            NOT_COUNSELING, PRIVACY, HELP_LINK, HELP_INTRO, HELP_CRISIS, HELP_FOOTER,
            CHECK_IN_TITLE, CHECK_IN_HINT, WORDS_LABEL, REASONS_LABEL, NOTE_LABEL, CHOOSE_FIRST, SAVE_FAILED, SAVED,
            OFFER_RELAX, SUGGEST_HELP, HOME_PROMPT, HOME_FIRST,
            BREATHING_READY, BREATHING_DONE, GROUNDING_INTRO, GROUNDING_DONE,
            HISTORY_EMPTY, EXPORT_NOTE, DELETE_ALL_CONFIRM, EVENING_CHECK_IN,
            recorded(3), homeRecorded(3), eveningQuestion(EveningQuestions.all.first()),
        ) + EveningQuestions.all + Grounding.steps +
            Quadrant.entries.flatMap { listOf(it.label) + it.words } +
            (HelpResources.campus + HelpResources.national + HelpResources.emergency).flatMap { listOf(it.title, it.detail) }
}
