package cn.edu.ustc.scheduler

import android.content.Context
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.campus.SnapshotCodec
import cn.edu.ustc.scheduler.feature.campus.CredentialVault
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/**
 * Phases `seed_screens` / `unseed_screens`: synthetic content for design screenshots on an
 * emulator or a test device. Tasks use the synthetic source "自动测试" and print their ids for
 * the `cleanup` phase. The campus timetable is written only when the device has no campus login
 * and no cached snapshot, so a real account's data is never replaced; `unseed_screens` removes it
 * only when it is the synthetic one. Restart the app after either phase to reload the snapshot.
 */
object ScreenSeedChecks {
    /** Marks the synthetic semester, so unseed never deletes a real snapshot. */
    private const val SEMESTER = "合成学期（截图用）"

    @JvmStatic
    fun seed(context: Context, store: TaskStore): String {
        val out = StringBuilder()
        val today = LocalDate.now(CAMPUS_ZONE)
        fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
        fun task(title: String, due: LocalDateTime?, original: String = "", notes: String = "", doneToday: Boolean = false) = Task().apply {
            this.title = title
            source = "自动测试"
            originalText = original
            this.notes = notes
            dueAt = due?.let(::millis) ?: 0L
            if (doneToday) {
                completed = true
                completedAt = System.currentTimeMillis()
            }
        }
        val tasks = listOf(
            task("大学物理实验预习报告", today.atTime(12, 0)),
            task("线性代数第五次作业", today.atTime(18, 0)),
            task("程序设计课程项目周报", today.atTime(23, 59), notes = "原文未给具体时刻，暂按当日23:59提醒，可修改"),
            task("数学分析习题课讲义", today.plusDays(1).atTime(8, 0)),
            task("开题报告初稿", today.plusDays(3).atTime(23, 59)),
            task("图书馆还书", today.plusDays(2).atTime(17, 0), doneToday = true),
            task("选课确认表", null, original = "下周之前请大家把选课确认表交给班长", notes = "原文里没有读到日期"),
        )
        for (t in tasks) {
            store.save(t)
            out.append("SEED ").append(t.id).append('\n')
        }

        val app = context.applicationContext
        val file = snapshotFile(app)
        if (CredentialVault(app).hasTgc() || file.isFile) {
            out.append("SKIP: 已有校园登录或快照，不写合成课表\n")
        } else {
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(7)
            fun course(id: String, day: LocalDate, title: String, from: Pair<Int, Int>, to: Pair<Int, Int>, room: String, kind: EventKind = EventKind.COURSE) =
                CampusEvent("seed:$id:$day", kind, title, day.atTime(from.first, from.second), day.atTime(to.first, to.second), room)
            val events = listOf(today, today.plusDays(1)).flatMap { day ->
                listOf(
                    course("la", day, "线性代数(B1)", 7 to 50, 9 to 25, "三教 3A101"),
                    course("phy", day, "大学物理(A)", 9 to 45, 11 to 20, "五教 5104"),
                    course("prog", day, "程序设计 II", 14 to 0, 15 to 35, "三教 3C201"),
                    course("talk", day, "讲座：量子信息入门", 19 to 0, 20 to 30, "东区礼堂", EventKind.SECOND_CLASS),
                )
            }
            val snapshot = CampusSnapshot(System.currentTimeMillis(), SemesterInfo(-1L, SEMESTER, monday, 18), events, emptyList())
            file.parentFile?.mkdirs()
            file.writeText(SnapshotCodec.encode(snapshot))
            out.append("SEED_SNAPSHOT ").append(events.size).append('\n')
        }
        out.append("PASS: seed_screens\n")
        return out.toString()
    }

    @JvmStatic
    fun unseed(context: Context): String {
        val file = snapshotFile(context.applicationContext)
        val synthetic = file.isFile && SnapshotCodec.decode(file.readText())?.semester?.name == SEMESTER
        if (synthetic) file.delete()
        return (if (synthetic) "REMOVED: 合成课表\n" else "SKIP: 没有合成课表\n") + "PASS: unseed_screens\n"
    }

    private fun snapshotFile(app: Context) = File(app.filesDir, "campus/snapshot.json")
}
