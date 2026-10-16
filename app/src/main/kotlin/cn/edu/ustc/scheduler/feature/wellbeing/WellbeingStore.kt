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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the first release of this database.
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
        private const val VERSION = 1
        internal const val SEPARATOR = "\u001F"

        internal fun split(value: String): List<String> = if (value.isEmpty()) emptyList() else value.split(SEPARATOR)

        private fun createMoods(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS mood_entries (id TEXT PRIMARY KEY NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL, " +
                    "energy INTEGER NOT NULL, pleasantness INTEGER NOT NULL, words TEXT NOT NULL, reasons TEXT NOT NULL, note TEXT)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS mood_entries_at ON mood_entries(at)")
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
