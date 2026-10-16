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
    const val DELETE_ALL_CONFIRM = "所有心情记录、回答和担心清单都会从这台手机上删掉，删除后不能恢复。"

    const val EVENING_CHECK_IN = "今天感觉怎么样？打开蜗壳，点两下就能记下。"

    const val FIRST_STEP_TITLE = "先做一小步"
    const val FIRST_STEP_LINK = "先做一小步 ›"
    const val FIRST_STEP_ACTION = "打开它之后，第一个动作是什么？"
    const val FIRST_STEP_WHEN = "什么时候开始？"
    const val FIRST_STEP_WHERE = "在哪儿做？"
    const val FIRST_STEP_NOTE = "保存后是一项普通任务，开始前 15 分钟提醒你。做 25 分钟就好。"
    const val FIRST_STEP_MISSING = "写一个动作，再选一个开始时间。"
    const val FIRST_STEP_PAST = "选一个还没到的时间。"
    const val AI_FAILED = "这次没有拿到结果，可以自己写一个。"

    const val WORRY_TITLE = "担心清单"
    const val WORRY_INTRO = "担心冒出来的时候，花十秒记在这里，先不用反复想。每周找一个固定的时间，一次过一遍。"
    const val WORRY_PRIVACY = "担心只存在这台手机上，加密保存。变成任务时只复制你写的那个动作，担心本身不会进日程和日历。"
    const val WORRY_EMPTY = "清单是空的。"
    const val WORRY_ACTION_HINT = "能做的第一件事是什么？"
    const val WORRY_TIME_TITLE = "担心时间到了"
    const val AI_REFUSED = "这段话不会发给 AI。它值得说给一个人听。"

    const val PATH_TITLE = "去向规划"
    const val PATH_INTRO = "写下三种五年后的样子：现在打算走的路；这条路走不通时的另一条；不考虑钱和别人怎么看时想走的路。不用选出哪一条，这里也不比较它们，写下来是为了看到自己不只有一条路。"
    const val PATH_PRIVACY = "三条路只存在这台手机上，加密保存，改动会自动保存。变成任务的只有小实验和关键日期本身。"
    const val PATH_EXPERIMENT_HINT = "这个月就能做的一件小事"
    const val PATH_ACTIVITIES_EMPTY = "接下来 30 天没有第二课堂活动，或者还没有登录统一身份认证。"
    const val PATH_ACTIVITIES_NOTE = "加进来会变成一项任务，开始前 15 分钟提醒。"
    const val PATH_DATES_NOTE = "每年的日期不同，蜗壳不内置。点一个，填上今年的日期，之后和其他任务一样提醒。"

    fun recorded(days: Int): String = "已经记了 $days 天。漏记的日子不会清零。"
    fun homeRecorded(days: Int): String = "已经记了 $days 天"
    fun eveningQuestion(question: String): String = "今天的问题：$question"
    fun firstStepSaved(label: String, action: String): String = "定好了：$label，$action。"
    fun worryDropped(count: Int): String = "已经划掉了 $count 条。"
    fun worryTimeText(count: Int): String = "清单里有 $count 条，花 ${WorryModel.REVIEW_MINUTES} 分钟过一遍。"

    /** Every fixed sentence above plus the other user-facing lists, for the copy test. */
    val all: List<String>
        get() = listOf(
            NOT_COUNSELING, PRIVACY, HELP_LINK, HELP_INTRO, HELP_CRISIS, HELP_FOOTER,
            CHECK_IN_TITLE, CHECK_IN_HINT, WORDS_LABEL, REASONS_LABEL, NOTE_LABEL, CHOOSE_FIRST, SAVE_FAILED, SAVED,
            OFFER_RELAX, SUGGEST_HELP, HOME_PROMPT, HOME_FIRST,
            BREATHING_READY, BREATHING_DONE, GROUNDING_INTRO, GROUNDING_DONE,
            HISTORY_EMPTY, EXPORT_NOTE, DELETE_ALL_CONFIRM, EVENING_CHECK_IN,
            FIRST_STEP_TITLE, FIRST_STEP_LINK, FIRST_STEP_ACTION, FIRST_STEP_WHEN, FIRST_STEP_WHERE, FIRST_STEP_NOTE, FIRST_STEP_MISSING, FIRST_STEP_PAST, AI_FAILED,
            WORRY_TITLE, WORRY_INTRO, WORRY_PRIVACY, WORRY_EMPTY, WORRY_ACTION_HINT, WORRY_TIME_TITLE, AI_REFUSED, AiText.LABEL,
            PATH_TITLE, PATH_INTRO, PATH_PRIVACY, PATH_EXPERIMENT_HINT, PATH_ACTIVITIES_EMPTY, PATH_ACTIVITIES_NOTE, PATH_DATES_NOTE,
            recorded(3), homeRecorded(3), eveningQuestion(EveningQuestions.all.first()),
            firstStepSaved("今天 20:00", "列三个要点"), worryDropped(2), worryTimeText(3),
        ) + EveningQuestions.all + Grounding.steps + FirstStep.templates + FirstStep.places +
            PathModel.prompts + PathModel.gauges + PathModel.experimentIdeas + PathModel.keyDates +
            Quadrant.entries.flatMap { listOf(it.label) + it.words } +
            (HelpResources.campus + HelpResources.national + HelpResources.emergency).flatMap { listOf(it.title, it.detail) }
}
