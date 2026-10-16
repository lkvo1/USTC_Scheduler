package cn.edu.ustc.scheduler.feature.wellbeing

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Check-ins and the other wellbeing records, in their own `wellbeing.db` so TaskStore's schema and
 * lock order stay untouched. Free text is sealed with [WellbeingCipher] before it is written.
 * Call from a worker thread.
 */
class WellbeingStore(context: Context) : SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION) {
    private val app = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        createMoods(db)
        createWorries(db)
        createPaths(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createWorries(db)
        if (oldVersion < 3) createPaths(db)
    }

    @Synchronized
    fun saveMood(entry: MoodEntry) {
        val values = ContentValues().apply {
            put("id", entry.id)
            put("at", entry.at)
            put("kind", entry.kind.name)
            put("energy", entry.energy)
            put("pleasantness", entry.pleasantness)
            put("words", entry.words.joinToString(SEPARATOR))
            put("reasons", entry.reasons.joinToString(SEPARATOR) { it.key })
            val note = MoodModel.cleanNote(entry.note)
            if (note == null) putNull("note") else put("note", WellbeingCipher.seal(note))
        }
        writableDatabase.insertWithOnConflict("mood_entries", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        refreshCounts()
    }

    /** Newest first. A note whose key is gone reads as null rather than failing the list. */
    @Synchronized
    fun moods(limit: Int = 1000): List<MoodEntry> {
        val result = ArrayList<MoodEntry>()
        readableDatabase.query("mood_entries", null, null, null, null, null, "at DESC", limit.toString()).use { c ->
            while (c.moveToNext()) result += readMood(c)
        }
        return result
    }

    @Synchronized
    fun deleteMood(id: String) {
        writableDatabase.delete("mood_entries", "id=?", arrayOf(id))
        refreshCounts()
    }

    @Synchronized
    fun saveWorry(worry: Worry) {
        val values = ContentValues().apply {
            put("id", worry.id)
            put("created_at", worry.createdAt)
            put("text", WellbeingCipher.seal(worry.text.trim().take(WorryModel.TEXT_LIMIT)))
            put("state", worry.state.name)
            if (worry.taskId == null) putNull("task_id") else put("task_id", worry.taskId)
            put("resolved_at", worry.resolvedAt)
        }
        writableDatabase.insertWithOnConflict("worries", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Oldest first. An entry whose key is gone reads as "（无法读取）" so it can still be cleared. */
    @Synchronized
    fun worries(): List<Worry> {
        val result = ArrayList<Worry>()
        readableDatabase.query("worries", null, null, null, null, null, "created_at ASC").use { c ->
            while (c.moveToNext()) {
                val taskIndex = c.getColumnIndexOrThrow("task_id")
                result += Worry(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                    text = WellbeingCipher.open(c.getString(c.getColumnIndexOrThrow("text"))) ?: "（无法读取）",
                    state = runCatching { WorryState.valueOf(c.getString(c.getColumnIndexOrThrow("state"))) }.getOrDefault(WorryState.OPEN),
                    taskId = if (c.isNull(taskIndex)) null else c.getString(taskIndex),
                    resolvedAt = c.getLong(c.getColumnIndexOrThrow("resolved_at")),
                )
            }
        }
        return result
    }

    /** Count of worries still on the list, without decrypting any of them. */
    @Synchronized
    fun pendingWorryCount(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM worries WHERE state IN ('OPEN','PARKED')", null,
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    @Synchronized
    fun setWorryState(id: String, state: WorryState, taskId: String? = null, at: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("state", state.name)
            if (taskId != null) put("task_id", taskId)
            put("resolved_at", if (state == WorryState.OPEN) 0L else at)
        }
        writableDatabase.update("worries", values, "id=?", arrayOf(id))
    }

    @Synchronized
    fun deleteWorry(id: String) {
        writableDatabase.delete("worries", "id=?", arrayOf(id))
    }

    @Synchronized
    fun savePath(plan: PathPlan) {
        val values = ContentValues().apply {
            put("slot", plan.slot)
            put("title", WellbeingCipher.seal(plan.title.trim().take(PathModel.TITLE_LIMIT)))
            put("questions", WellbeingCipher.seal(PathModel.joinQuestions(plan.questions.map { it.take(PathModel.QUESTION_LIMIT) })))
            put("resources", plan.resources.coerceIn(0, 10))
            put("liking", plan.liking.coerceIn(0, 10))
            put("confidence", plan.confidence.coerceIn(0, 10))
            put("fit", plan.fit.coerceIn(0, 10))
            put("updated_at", plan.updatedAt)
        }
        writableDatabase.insertWithOnConflict("path_plans", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun paths(): List<PathPlan> {
        val result = ArrayList<PathPlan>()
        readableDatabase.query("path_plans", null, null, null, null, null, "slot ASC").use { c ->
            while (c.moveToNext()) {
                fun int(name: String) = c.getInt(c.getColumnIndexOrThrow(name))
                result += PathPlan(
                    slot = int("slot"),
                    title = WellbeingCipher.open(c.getString(c.getColumnIndexOrThrow("title"))).orEmpty(),
                    questions = PathModel.splitQuestions(WellbeingCipher.open(c.getString(c.getColumnIndexOrThrow("questions"))).orEmpty()),
                    resources = int("resources"),
                    liking = int("liking"),
                    confidence = int("confidence"),
                    fit = int("fit"),
                    updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
                )
            }
        }
        return result
    }

    @Synchronized
    fun deletePath(slot: Int) {
        writableDatabase.delete("path_plans", "slot=?", arrayOf(slot.toString()))
    }

    /** Links a task created as a small experiment to its path; the text lives in the task. */
    @Synchronized
    fun addExperiment(slot: Int, taskId: String, at: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("task_id", taskId)
            put("slot", slot)
            put("created_at", at)
        }
        writableDatabase.insertWithOnConflict("path_experiments", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Task ids by slot, oldest first. */
    @Synchronized
    fun experiments(): Map<Int, List<String>> {
        val result = LinkedHashMap<Int, MutableList<String>>()
        readableDatabase.query("path_experiments", arrayOf("slot", "task_id"), null, null, null, null, "created_at ASC").use { c ->
            while (c.moveToNext()) result.getOrPut(c.getInt(0)) { ArrayList() } += c.getString(1)
        }
        return result
    }

    @Synchronized
    fun removeExperiment(taskId: String) {
        writableDatabase.delete("path_experiments", "task_id=?", arrayOf(taskId))
    }

    /** Only the timestamps are read, so no note is decrypted just to count days. */
    private fun refreshCounts() {
        val days = HashSet<Long>()
        var latest: Long? = null
        readableDatabase.query("mood_entries", arrayOf("at"), null, null, null, null, "at DESC").use { c ->
            while (c.moveToNext()) {
                val day = MoodModel.date(c.getLong(0)).toEpochDay()
                if (latest == null) latest = day
                days += day
            }
        }
        WellbeingSettings.cacheCounts(app, latest, days.size)
    }

    private fun readMood(c: Cursor): MoodEntry {
        fun text(name: String) = c.getString(c.getColumnIndexOrThrow(name)).orEmpty()
        val noteIndex = c.getColumnIndexOrThrow("note")
        return MoodEntry(
            id = text("id"),
            at = c.getLong(c.getColumnIndexOrThrow("at")),
            kind = runCatching { MoodKind.valueOf(text("kind")) }.getOrDefault(MoodKind.DAY),
            energy = c.getInt(c.getColumnIndexOrThrow("energy")),
            pleasantness = c.getInt(c.getColumnIndexOrThrow("pleasantness")),
            words = split(text("words")),
            reasons = split(text("reasons")).mapNotNull { Reason.of(it) },
            note = if (c.isNull(noteIndex)) null else WellbeingCipher.open(c.getString(noteIndex)),
        )
    }

    companion object {
        const val NAME = "wellbeing.db"
        // 1: mood_entries. 2: worries. 3: path_plans, path_experiments.
        private const val VERSION = 3
        internal const val SEPARATOR = "\u001F"

        internal fun split(value: String): List<String> = if (value.isEmpty()) emptyList() else value.split(SEPARATOR)

        private fun createMoods(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS mood_entries (id TEXT PRIMARY KEY NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL, " +
                    "energy INTEGER NOT NULL, pleasantness INTEGER NOT NULL, words TEXT NOT NULL, reasons TEXT NOT NULL, note TEXT)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS mood_entries_at ON mood_entries(at)")
        }

        private fun createWorries(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS worries (id TEXT PRIMARY KEY NOT NULL, created_at INTEGER NOT NULL, text TEXT NOT NULL, " +
                    "state TEXT NOT NULL, task_id TEXT, resolved_at INTEGER NOT NULL DEFAULT 0)",
            )
        }

        private fun createPaths(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS path_plans (slot INTEGER PRIMARY KEY NOT NULL, title TEXT NOT NULL, questions TEXT NOT NULL, " +
                    "resources INTEGER NOT NULL, liking INTEGER NOT NULL, confidence INTEGER NOT NULL, fit INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS path_experiments (task_id TEXT PRIMARY KEY NOT NULL, slot INTEGER NOT NULL, created_at INTEGER NOT NULL)",
            )
        }

        /** 删除全部心情数据: the database file, the key that sealed it and the cached counts. */
        @JvmStatic
        fun deleteEverything(context: Context) {
            val app = context.applicationContext
            app.deleteDatabase(NAME)
            WellbeingCipher.deleteKey()
            WellbeingSettings.forgetData(app)
        }
    }
}

/** AES-GCM with its own Android Keystore key, the same scheme as SecretStore. */
internal object WellbeingCipher {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "wellbeing_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun seal(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    /** Null when the key was deleted or the value is damaged. */
    fun open(stored: String): String? = runCatching {
        val (iv, sealed) = stored.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, existingKey() ?: error("no key"), GCMParameterSpec(128, iv))
        String(cipher.doFinal(sealed), Charsets.UTF_8)
    }.getOrNull()

    fun deleteKey() {
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS) }
    }

    private fun existingKey(): SecretKey? = KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(ALIAS, null) as? SecretKey

    private fun key(): SecretKey {
        existingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
