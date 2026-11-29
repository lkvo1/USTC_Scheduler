package cn.edu.ustc.scheduler

import android.content.Context
import java.util.UUID

/** Real SQLite, alarm and calendar integration exercised in an isolated synthetic database. */
internal object HomeworkImportChecks {
    @JvmStatic fun run(app: Context): String {
        val database = "homework-check-" + UUID.randomUUID() + ".db"
        val now = System.currentTimeMillis()
        val due = now + 6 * 3600000
        fun bb(title: String, time: Long = due) = Task().also {
            it.title = title
            it.source = "BB · 线性代数"
            it.dueAt = time
            it.notes = "来自 BB"
        }
        val source = "QQ · 线性代数课程群"
        fun notice(title: String = "记得提交作业", time: Long = 0L, group: String = source) = Task().also {
            it.source = group
            it.title = title
            it.originalText = title
            it.dueAt = time
            it.createdAt = now
        }
        fun TaskStore.receive(t: Task, text: String = t.originalText) = importParsedNotification(listOf(t), text, t.source)
        fun TaskStore.clear() = all().forEach { delete(it.id, false) }
        try {
            TaskStore(app, database).use { store ->
                val a = bb("作业 5")
                fun sync() = store.upsertExternal(listOf(a), listOf("bb:5"), true, false)
                val raw = "记得提交作业。纸质版交到助教办公室。"
                for (bbFirst in listOf(true, false)) {
                    if (bbFirst) sync()
                    val imported = store.receive(notice(), raw)
                    if (!bbFirst) sync()
                    val kept = store.all().single()
                    check(kept.importKey == "bb:5" && kept.dueAt == due && kept.notes.contains(raw))
                    check(imported.size == (if (bbFirst) 0 else 1))
                    check(store.receive(notice(), raw).isEmpty())
                    val second = "记得提交作业。请另附代码。"
                    check(store.receive(notice(), second).isEmpty())
                    store.save(store.get(kept.id).also { it.notes += "\n\n我已经打印好了" })
                    sync()
                    val after = store.getExternal("bb:5")
                    check(after.id == kept.id && after.notes.contains(raw) && after.notes.contains(second) && after.notes.contains("我已经打印好了"))
                    check(after.notes.indexOf(raw) == after.notes.lastIndexOf(raw))
                    if (CalendarBridge.hasPermission(app)) check(after.calendarEventId > 0 && after.calendarEventId == kept.calendarEventId)
                    store.clear()
                }
                val older = store.receive(notice(time = due)).single()
                val targets = listOf(bb("作业 5"), bb("作业 6"))
                store.upsertExternal(targets, listOf("bb:5", "bb:6"), true, false)
                val review = store.homeworkReviews().single()
                check(review.candidates.size == 2 && store.all().size == 3)
                check(store.resolveHomework(review, review.candidates.single { it.title == "作业 6" }, false, false))
                check(store.get(older.id) == null && store.getExternal("bb:6").notes.contains(source))
                if (older.calendarEventId > 0) {
                    val uri = android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, older.calendarEventId)
                    app.contentResolver.query(uri, arrayOf("deleted"), null, null, null)!!.use {
                        check(!it.moveToFirst() || it.getInt(0) != 0)
                    }
                }
                val conflict = notice("第五次作业延期", due + 86400000L)
                store.receive(conflict)
                val moved = store.homeworkReviews().single()
                check(store.resolveHomework(moved, moved.candidates.single(), true, false))
                sync()
                check(store.getExternal("bb:5").dueAt == conflict.dueAt)
                a.dueAt += 2 * 86400000L
                sync()
                check(store.getExternal("bb:5").dueAt == a.dueAt)
                val independent = notice("第五次作业延期", due + 3 * 86400000L)
                store.receive(independent)
                check(store.resolveHomework(store.homeworkReviews().single(), null, false, false))
            }
            TaskStore(app, database).use { store ->
                store.reconcileHomework()
                check(store.homeworkReviews().isEmpty() && store.all().size == 3)
                store.clear()
                // Simulate a pair persisted before contextual matching existed.
                val old = store.receive(notice(group = "微信 · 班级大群")).single()
                store.upsertExternal(listOf(bb("线性代数作业")), listOf("bb:old"), true, false)
                store.writableDatabase.execSQL("UPDATE tasks SET source=? WHERE id=?", arrayOf(source, old.id))
                check(store.all().size == 2)
                store.reconcileHomework()
                check(store.all().single().notes.contains(old.originalText))
                store.clear()
                store.receive(notice("第五次线性代数作业", due), "第五次线性代数作业，附上推导过程。")
                store.receive(notice("第五次线性代数作业", due), "第五次线性代数作业，另交纸质版。")
                check(store.all().size == 1)
                store.upsertExternal(listOf(bb("作业5")), listOf("bb:5"), true, false)
                val combined = store.all().single()
                check(combined.notes.contains("另交纸质版") && combined.notes.contains("附上推导过程"))
                store.clear()
                // Date-required imports are staged privately until a BB task can use the evidence.
                for (bbFirst in listOf(true, false)) {
                    val entry = bb("线性代数作业")
                    fun sync() = store.upsertExternal(listOf(entry), listOf("bb:strict"), true, false)
                    if (bbFirst) sync()
                    val distinct = if (bbFirst) "请提交作业。纸质版交到办公室。" else "请提交作业。电子版发给助教。"
                    store.finishDelivery("strict/" + bbFirst, listOf(notice("请提交作业")), distinct, source, true)
                    if (!bbFirst) {
                        check(store.all().isEmpty())
                        sync()
                    }
                    check(store.all().single().notes.contains(distinct))
                    store.clear()
                }
            }
        } finally {
            TaskStore(app, database).use { it.clear(); check(it.pendingCalendarDeletionCount() == 0) }
            check(app.deleteDatabase(database))
        }
        return "PASS: BB 与群通知双向归并、补充要求、同批多候选、截止冲突、历史清理和决定持久化\n"
    }
}
