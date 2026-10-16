package cn.edu.ustc.scheduler

import android.content.Context
import cn.edu.ustc.scheduler.feature.wellbeing.DistressSignals
import cn.edu.ustc.scheduler.feature.wellbeing.MoodEntry
import cn.edu.ustc.scheduler.feature.wellbeing.PathPlan
import cn.edu.ustc.scheduler.feature.wellbeing.Quadrant
import cn.edu.ustc.scheduler.feature.wellbeing.Reason
import cn.edu.ustc.scheduler.feature.wellbeing.Worry
import cn.edu.ustc.scheduler.feature.wellbeing.WorryState
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingActivity
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingPage
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingStore
import java.util.UUID

/**
 * Phase `wellbeing`: writes one synthetic check-in, worry and path, reads them back
 * through the Keystore cipher and deletes them by id. The user's own entries and switches are
 * not touched; the cached day count is recomputed after the delete.
 */
object WellbeingChecks {
    private const val PATH_SLOT = 99

    @JvmStatic
    fun run(context: Context): String {
        val out = StringBuilder()
        val marker = "自动测试 " + UUID.randomUUID()
        val daysBefore = WellbeingSettings.recordedDays(context)
        val entry = MoodEntry(
            at = System.currentTimeMillis(),
            energy = Quadrant.LOW_PLEASANT.energy,
            pleasantness = Quadrant.LOW_PLEASANT.pleasantness,
            words = listOf("平静"),
            reasons = listOf(Reason.SLEEP),
            note = marker,
        )
        WellbeingStore(context).use { store ->
            try {
                store.saveMood(entry)
                val back = store.moods().firstOrNull { it.id == entry.id }
                check(back != null) { "合成签到没有写入" }
                check(back.note == marker) { "备注加密后读回不一致" }
                check(back.quadrant == Quadrant.LOW_PLEASANT && back.words == listOf("平静") && back.reasons == listOf(Reason.SLEEP)) { "签到字段读回不一致" }
                out.append("PASS: wellbeing store round trip\n")
            } finally {
                store.deleteMood(entry.id)
            }
            check(store.moods().none { it.id == entry.id }) { "合成签到没有删掉" }
            val worry = Worry(createdAt = System.currentTimeMillis(), text = marker)
            val pendingBefore = store.pendingWorryCount()
            try {
                store.saveWorry(worry)
                check(store.worries().firstOrNull { it.id == worry.id }?.text == marker) { "担心加密后读回不一致" }
                check(store.pendingWorryCount() == pendingBefore + 1) { "待处理担心计数不对" }
                store.setWorryState(worry.id, WorryState.DROPPED)
                check(store.worries().first { it.id == worry.id }.state == WorryState.DROPPED) { "担心状态没有更新" }
                out.append("PASS: wellbeing worry round trip\n")
            } finally {
                store.deleteWorry(worry.id)
            }
            check(store.pendingWorryCount() == pendingBefore) { "合成担心没有删掉" }
            // Slot 99 is outside the three the page shows, so the user's paths are never touched.
            val path = PathPlan(PATH_SLOT, title = marker, questions = listOf("一", "", "三"), resources = 2, liking = 9)
            val fakeTask = UUID.randomUUID().toString()
            try {
                store.savePath(path)
                store.addExperiment(PATH_SLOT, fakeTask)
                val back = store.paths().firstOrNull { it.slot == PATH_SLOT }
                check(back != null && back.title == marker && back.questions == path.questions && back.resources == 2 && back.liking == 9) { "去向规划读回不一致" }
                check(store.experiments()[PATH_SLOT] == listOf(fakeTask)) { "小实验关联读回不一致" }
                out.append("PASS: wellbeing path round trip\n")
            } finally {
                store.deletePath(PATH_SLOT)
                store.removeExperiment(fakeTask)
            }
            check(store.paths().none { it.slot == PATH_SLOT } && store.experiments()[PATH_SLOT] == null) { "合成去向规划没有删掉" }
        }
        check(WellbeingSettings.recordedDays(context) == daysBefore) { "删除后累计天数没有恢复" }
        check(DistressSignals.matches("不想活了") && !DistressSignals.matches("有点累")) { "危险信号匹配不对" }
        val page = WellbeingActivity.intent(context, WellbeingPage.HELP).resolveActivity(context.packageManager)
        check(page != null) { "找人聊聊页面没有注册" }
        out.append("PASS: wellbeing\n")
        return out.toString()
    }
}
