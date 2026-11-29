package cn.edu.ustc.scheduler

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import cn.edu.ustc.scheduler.feature.task.HomeworkMatch
import cn.edu.ustc.scheduler.feature.task.HomeworkReview

/** Called by TaskStore under its shared write lock. The BB row owns the calendar and stable feed ID. */
internal object HomeworkImports {
    @JvmStatic fun create(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE import_aliases ADD COLUMN notice_detail TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE tasks ADD COLUMN accepted_bb_due INTEGER")
        db.execSQL("ALTER TABLE tasks ADD COLUMN bb_feed_notes TEXT")
        db.execSQL("ALTER TABLE tasks ADD COLUMN homework_waiting INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE homework_groups (source TEXT PRIMARY KEY NOT NULL, course TEXT NOT NULL)")
        db.execSQL("CREATE TABLE homework_separate (notice_id TEXT NOT NULL, bb_key TEXT NOT NULL, PRIMARY KEY(notice_id,bb_key))")
    }

    private fun tasks(db: SQLiteDatabase, where: String, args: Array<String>? = null): List<Task> =
        db.query("tasks", null, where, args, null, null, "due_at,created_at,id").use { rows ->
            buildList { while (rows.moveToNext()) add(TaskStore.read(rows)) }
        }

    @JvmStatic fun reviews(db: SQLiteDatabase, noticeId: String? = null): List<HomeworkReview> {
        val assignments = tasks(db, "import_key GLOB 'bb:*'")
        if (assignments.isEmpty()) return emptyList()
        val selection = "notification_import=1 AND instr(import_key,':')=0 AND source LIKE '% · %' " +
            "AND NOT EXISTS (SELECT 1 FROM import_aliases a WHERE a.task_id=tasks.id AND instr(a.import_key,':')>0)"
        val notices = if (noticeId == null) tasks(db, selection) else tasks(db, "$selection AND id=?", arrayOf(noticeId))
        if (notices.isEmpty()) return emptyList()
        val groups = db.rawQuery("SELECT source,course FROM homework_groups", null).use {
            buildMap { while (it.moveToNext()) put(it.getString(0), it.getString(1)) }
        }
        val separate = db.rawQuery("SELECT notice_id,bb_key FROM homework_separate", null).use {
            buildMap<String, MutableSet<String>> { while (it.moveToNext()) getOrPut(it.getString(0)) { mutableSetOf() }.add(it.getString(1)) }
        }
        return notices.mapNotNull { HomeworkMatch.review(it, assignments, groups[it.source], separate[it.id].orEmpty()) }
    }

    class Changes {
        val removed = mutableListOf<Task>()
        val updated = mutableSetOf<String>()
    }

    @JvmStatic fun reconcile(db: SQLiteDatabase, changes: Changes, noticeId: String?) {
        // A date-filtered message without any BB counterpart never becomes a standalone task.
        db.delete("tasks", "homework_waiting=1 AND created_at<?", arrayOf((System.currentTimeMillis() - 14 * 86_400_000L).toString()))
        val bbReviews = reviews(db, noticeId)
        if (noticeId != null && bbReviews.isEmpty()) {
            // Preserve same-group, same-minute deduplication while retaining the second message.
            val notice = tasks(db, "id=? AND due_at>0", arrayOf(noticeId)).singleOrNull() ?: return
            val minute = notice.dueAt / 60_000 * 60_000
            val matches = tasks(db, "source=? AND notification_import=1 AND instr(import_key,':')=0 " +
                "AND rowid < (SELECT rowid FROM tasks WHERE id=?) AND due_at BETWEEN ? AND ?",
                arrayOf(notice.source, notice.id, minute.toString(), (minute + 59_999).toString()))
                .filter { HomeworkMatch.sameDatedNotice(it, notice) }
            matches.singleOrNull()?.let { merge(db, notice, it, false, changes) }
        }
        for (review in bbReviews) {
            if (!review.automatic) {
                val released = db.update("tasks", ContentValues().apply { put("homework_waiting", 0) },
                    "id=? AND homework_waiting=1", arrayOf(review.notice.id))
                if (released > 0) changes.updated += review.notice.id
                continue
            }
            // Earlier messages in this batch may have supplied a deadline for this assignment.
            val fresh = if (changes.updated.isEmpty()) review else reviews(db, review.notice.id).singleOrNull()
            if (fresh?.automatic == true) merge(db, fresh.notice, fresh.candidates.single(), false, changes)
        }
    }

    @JvmStatic fun decide(db: SQLiteDatabase, shown: HomeworkReview, selected: Task?, noticeTime: Boolean,
                          rememberGroup: Boolean, changes: Changes): Boolean {
        val fresh = reviews(db, shown.notice.id).singleOrNull() ?: return false
        if (fresh.notice.dueAt != shown.notice.dueAt || fresh.notice.title != shown.notice.title ||
            fresh.notice.source != shown.notice.source || fresh.notice.originalText != shown.notice.originalText) return false
        if (selected == null) {
            for (bb in shown.candidates) db.execSQL("INSERT OR IGNORE INTO homework_separate VALUES (?,?)",
                arrayOf(shown.notice.id, bb.importKey))
            db.execSQL("UPDATE tasks SET homework_waiting=0 WHERE id=?", arrayOf(shown.notice.id))
            return true
        }
        val bb = fresh.candidates.find { it.id == selected.id && it.dueAt == selected.dueAt && it.title == selected.title } ?: return false
        merge(db, fresh.notice, bb, noticeTime, changes)
        if (rememberGroup) {
            db.execSQL("INSERT OR REPLACE INTO homework_groups VALUES (?,?)", arrayOf(fresh.notice.source, bb.source.substringAfter(" · ")))
            reconcile(db, changes, null)
        }
        return true
    }

    private fun detail(notice: Task) = listOf(notice.title, notice.originalText, notice.notes)
        .filter { it.isNotBlank() }.distinct().joinToString("\n", prefix = notice.source + "\n")

    private fun evidence(db: SQLiteDatabase, id: String): List<String> =
        db.rawQuery("SELECT notice_detail FROM import_aliases WHERE task_id=? AND notice_detail<>'' ORDER BY rowid", arrayOf(id)).use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }

    private fun appendEvidence(notes: String, details: List<String>): String =
        (listOf(notes) + details.distinct().filterNot(notes::contains)).filter(String::isNotBlank).joinToString("\n\n")

    // Schema 5 did not store the BB-generated part separately from the user's notes.
    private val oldFeedNote = Regex("^(?:来自 BB，截止时间是老师在 BB 上设置的|BB 上没有设置截止时间，这个时间是从作业说明里识别的，请核对原文|BB 上没有写截止时间，可以自己设置提醒时间，之后同步会保留)(?:；BB 显示(?:已|未)提交)?")

    @JvmStatic fun feedNotes(db: SQLiteDatabase, current: Task, incoming: String): String {
        val previous = db.rawQuery("SELECT bb_feed_notes FROM tasks WHERE id=?", arrayOf(current.id)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val details = evidence(db, current.id)
        var local = current.notes
        for (detail in details) local = local.replace(detail, "")
        val priorFeed = previous ?: oldFeedNote.find(local)?.value ?: incoming
        local = local.removePrefix(priorFeed).trim()
        if (incoming != previous) db.execSQL("UPDATE tasks SET bb_feed_notes=? WHERE id=?", arrayOf(incoming, current.id))
        return appendEvidence(listOf(incoming, local).filter(String::isNotBlank).distinct().joinToString("\n\n"), details)
    }

    private fun attach(db: SQLiteDatabase, notice: Task, taskId: String) {
        db.execSQL("INSERT OR REPLACE INTO import_aliases(import_key,task_id,source_title,source_due,source_label,notice_detail) VALUES (?,?,?,?,?,?)",
            arrayOf(notice.importKey, taskId, notice.title, notice.dueAt, notice.source, detail(notice)))
    }

    /** Schema 5 could already have attached a BB key to a same-minute notification in the opposite direction. */
    @JvmStatic fun promoteLegacy(db: SQLiteDatabase, notice: Task, key: String, incoming: Task) {
        db.transaction {
            db.delete("import_aliases", "import_key=?", arrayOf(key))
            attach(db, notice, notice.id)
            db.execSQL("UPDATE tasks SET import_key=?,source=?,original_text=? WHERE id=?",
                arrayOf(key, incoming.source, incoming.originalText, notice.id))
        }
    }

    private fun merge(db: SQLiteDatabase, notice: Task, bb: Task, noticeTime: Boolean, changes: Changes) {
        // A chat row may already carry earlier messages about the same dated assignment.
        for (detail in evidence(db, notice.id)) notice.notes = notice.notes.replace(detail, "").trim()
        db.execSQL("UPDATE import_aliases SET task_id=? WHERE task_id=?", arrayOf(bb.id, notice.id))
        attach(db, notice, bb.id)
        val values = ContentValues().apply {
            put("notes", appendEvidence(bb.notes, evidence(db, bb.id)))
            if (notice.dueAt > 0 && (bb.dueAt == 0L || noticeTime)) {
                if (bb.dueAt > 0 && bb.dueAt != notice.dueAt) {
                    db.execSQL("UPDATE tasks SET accepted_bb_due=COALESCE(accepted_bb_due,due_at) WHERE id=?", arrayOf(bb.id))
                }
                put("due_at", notice.dueAt)
            }
            if (notice.completed && !bb.completed) {
                put("completed", 1)
                put("completed_at", notice.completedAt)
            }
            put("priority", minOf(notice.priority, bb.priority))
        }
        db.update("tasks", values, "id=?", arrayOf(bb.id))
        if (notice.calendarEventId >= 0 && notice.calendarEventId != bb.calendarEventId)
            db.execSQL("INSERT OR IGNORE INTO pending_calendar_deletes VALUES (?)", arrayOf(notice.calendarEventId))
        db.delete("tasks", "id=?", arrayOf(notice.id))
        db.delete("homework_separate", "notice_id=?", arrayOf(notice.id))
        changes.removed += notice
        changes.updated += bb.id
    }

    @JvmStatic fun feedDeadline(db: SQLiteDatabase, current: Task, incomingDue: Long, effectiveDue: Long): Long =
        db.rawQuery("SELECT accepted_bb_due FROM tasks WHERE id=?", arrayOf(current.id)).use {
            if (!it.moveToFirst() || it.isNull(0)) return effectiveDue
            if (it.getLong(0) == incomingDue) return current.dueAt
            db.execSQL("UPDATE tasks SET accepted_bb_due=NULL WHERE id=?", arrayOf(current.id))
            effectiveDue
        }
}
