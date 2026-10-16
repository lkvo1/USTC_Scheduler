package cn.edu.ustc.scheduler.feature.settings

import android.content.Context
import androidx.core.content.edit

/**
 * Removes settings left behind by features that no longer exist, so an upgraded install does not keep
 * them. Nothing reads these keys any more; the point is mainly the plaintext API key.
 */
object LegacySettings {
    /** The chat assistant (removed after 0.8.0): its switches, overlay status and model service. */
    private val CHAT_ASSISTANT = listOf(
        "chat_enabled", "chat_status", "cloud_enabled", "cloud_live_enabled",
        "model_endpoint", "model_name", "model_key",
    )

    /** Cheap when already clean: only writes if one of the keys is still there. */
    @JvmStatic
    fun clear(context: Context) {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (CHAT_ASSISTANT.none(prefs::contains)) return
        prefs.edit { CHAT_ASSISTANT.forEach(::remove) }
    }
}
