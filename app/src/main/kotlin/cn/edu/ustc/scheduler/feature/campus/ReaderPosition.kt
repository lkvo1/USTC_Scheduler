package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import androidx.core.content.edit
import java.security.MessageDigest

/** The remote attachment identifies a reading position across temporary downloads. */
internal class ReaderPosition(context: Context, source: String) {
    private val prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private val version = CampusRepository.accountVersion
    private val key = MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }
    data class Mark(val page: Int = 0, val percent: Int = 100, val text: Boolean = false, val first: Int = 0, val offset: Int = 0)

    fun read(): Mark {
        val fields = prefs.getString(key, null)?.split(',') ?: return Mark()
        if (fields.size != 5) return Mark()
        return Mark(fields[0].toIntOrNull()?.coerceAtLeast(0) ?: 0, fields[1].toIntOrNull()?.coerceIn(75, 250) ?: 100,
            fields[2] == "1", fields[3].toIntOrNull()?.coerceAtLeast(0) ?: 0, fields[4].toIntOrNull()?.coerceAtLeast(0) ?: 0)
    }

    fun save(mark: Mark) {
        if (version == CampusRepository.accountVersion) prefs.edit {
            putString(key, "${mark.page},${mark.percent},${if (mark.text) 1 else 0},${mark.first},${mark.offset}")
        }
    }

    companion object {
        private const val STORE = "bb_reader_positions"
        fun clear(context: Context) { context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit { clear() } }
    }
}
