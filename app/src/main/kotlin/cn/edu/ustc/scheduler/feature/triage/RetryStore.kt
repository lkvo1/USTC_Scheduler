package cn.edu.ustc.scheduler.feature.triage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Only the due time, delivery digest and job status are stored in plaintext. */
internal class RetryStore private constructor(context: Context) : SQLiteOpenHelper(context, "recognition_retry.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE jobs (id TEXT PRIMARY KEY, input BLOB NOT NULL, due INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, ready INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX jobs_due ON jobs(ready,due)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun put(id: String, input: JSONObject): Boolean {
        val row = ContentValues().apply {
            put("id", id); put("input", encoded(id, input)); put("due", System.currentTimeMillis() + DELAY)
        }
        val inserted = writableDatabase.insertWithOnConflict("jobs", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1L
        if (!inserted) check(exists(id)) { "无法保存待重试的原文" }
        if (inserted) changed.update { it + 1 }
        return inserted
    }
    fun exists(id: String) = readableDatabase.rawQuery("SELECT 1 FROM jobs WHERE id=?", arrayOf(id)).use { it.moveToFirst() }
    fun ready(id: String) = readableDatabase.rawQuery("SELECT 1 FROM jobs WHERE id=? AND ready=1", arrayOf(id)).use { it.moveToFirst() }
    fun pending() = readableDatabase.rawQuery("SELECT count(*) FROM jobs WHERE ready=0", null).use { it.moveToFirst(); it.getInt(0) }
    fun ids(ready: Boolean, now: Long = Long.MAX_VALUE): List<String> = readableDatabase.rawQuery(
        "SELECT id FROM jobs WHERE ready=? AND due<=? ORDER BY due,id LIMIT 32", arrayOf(if (ready) "1" else "0", now.toString())
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    // Read in chunks so a compressed notification photo can exceed Android's cursor window.
    @Synchronized fun read(id: String): JSONObject? {
        val db = readableDatabase
        val size = db.rawQuery("SELECT length(input) FROM jobs WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getInt(0) else return null }
        val bytes = ByteArrayOutputStream(size)
        while (bytes.size() < size) {
            db.rawQuery("SELECT substr(input,?,262144) FROM jobs WHERE id=?", arrayOf((bytes.size() + 1).toString(), id)).use {
                if (!it.moveToFirst()) return null
                val chunk = it.getBlob(0)
                check(chunk.isNotEmpty())
                bytes.write(chunk)
            }
        }
        return JSONObject(String(SecretStore.unseal(id, bytes.toByteArray()), Charsets.UTF_8))
    }
    @Synchronized fun replace(id: String, input: JSONObject, ready: Boolean = false) {
        writableDatabase.update("jobs", ContentValues().apply { put("input", encoded(id, input)); put("ready", if (ready) 1 else 0) }, "id=?", arrayOf(id))
        changed.update { it + 1 }
    }
    fun later(id: String) {
        val attempts = readableDatabase.rawQuery("SELECT attempts FROM jobs WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getInt(0) else return }
        writableDatabase.execSQL("UPDATE jobs SET attempts=?, due=? WHERE id=? AND ready=0",
            arrayOf<Any>(attempts.coerceAtMost(6) + 1, System.currentTimeMillis() + minOf(DELAY * (1L shl attempts.coerceIn(0, 5)), 6 * 3_600_000L), id))
    }
    @Synchronized fun remove(id: String) {
        writableDatabase.delete("jobs", "id=?", arrayOf(id))
        changed.update { it + 1 }
    }
    @Synchronized fun clearPending() {
        writableDatabase.delete("jobs", "ready=0", null)
        changed.update { it + 1 }
    }
    private fun encoded(id: String, data: JSONObject) = SecretStore.seal(id, data.toString().toByteArray(Charsets.UTF_8))
    companion object {
        const val DELAY = 15 * 60_000L
        private var instance: RetryStore? = null
        val changed = MutableStateFlow(0L)
        @Synchronized fun get(context: Context): RetryStore = instance ?: RetryStore(context.applicationContext).also { instance = it }
    }
}
