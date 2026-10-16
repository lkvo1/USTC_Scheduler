package cn.edu.ustc.scheduler.feature.wellbeing

import android.content.Context
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.triage.JsonHttp
import cn.edu.ustc.scheduler.triage.LlmJudge

/**
 * The two optional AI helpers, using the model configured under 任务识别方式 → AI 接口. Each call
 * sends only the one task or worry the user tapped, never check-ins. Blocking: call on a worker.
 */
object WellbeingAi {
    private val judge = LlmJudge(JsonHttp())

    fun available(context: Context): Boolean = TriageService.load(context).llm.ready

    fun breakDown(context: Context, title: String, text: String): List<AiStep> {
        val config = TriageService.load(context).llm
        return AiText.parseSteps(judge.ask(config, AiText.BREAKDOWN_SYSTEM, AiText.breakdownPrompt(title, text)))
    }

    /** Refuses text with a distress signal: that goes to people, not to a model. */
    fun sortOut(context: Context, worry: String): String {
        check(!DistressSignals.matches(worry)) { "这段文字不会发给 AI" }
        val config = TriageService.load(context).llm
        return AiText.cleanAnswer(judge.ask(config, AiText.SORT_OUT_SYSTEM, AiText.sortOutPrompt(worry)))
    }
}
