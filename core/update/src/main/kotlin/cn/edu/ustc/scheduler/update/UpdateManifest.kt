package cn.edu.ustc.scheduler.update

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** A failed update check or download. Messages are shown to the user as they are. */
open class UpdateException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** What one published version changed. [major] or [security] makes updating to it mandatory. */
data class ReleaseNotes(
    val versionCode: Int,
    val versionName: String,
    /** Publication date as written by the publisher, e.g. "2026-10-13". */
    val date: String,
    val notes: List<String>,
    val major: Boolean = false,
    val security: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("versionCode", versionCode)
        .put("versionName", versionName)
        .put("date", date)
        .put("major", major)
        .put("security", security)
        .put("notes", JSONArray(notes))

    companion object {
        fun parse(o: JSONObject): ReleaseNotes {
            val notes = o.optJSONArray("notes") ?: JSONArray()
            return ReleaseNotes(
                versionCode = o.getInt("versionCode"),
                versionName = o.getString("versionName"),
                date = o.optString("date", ""),
                notes = (0 until notes.length()).map { notes.getString(it) }.filter { it.isNotBlank() },
                major = o.optBoolean("major", false),
                security = o.optBoolean("security", false),
            )
        }
    }
}

/** The downloadable APK. [path] is relative to the update base URL, e.g. "apk/ustc-scheduler-0.6.0-11.apk". */
data class ApkFile(val path: String, val size: Long, val sha256: String)

/**
 * The newest published version and the notes of recent releases, newest first. It is served
 * inside a signed envelope (see [SignedManifest]); only the latest APK is downloadable.
 */
data class UpdateManifest(
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val apk: ApkFile,
    val releases: List<ReleaseNotes>,
) {
    fun toJson(): String = JSONObject()
        .put("schema", SCHEMA)
        .put("packageName", packageName)
        .put("versionCode", versionCode)
        .put("versionName", versionName)
        .put("apk", JSONObject().put("path", apk.path).put("size", apk.size).put("sha256", apk.sha256))
        .put("releases", JSONArray(releases.map { it.toJson() }))
        .toString(2)

    companion object {
        const val SCHEMA = 1
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val APK_PATH = Regex("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*")

        fun parse(json: String): UpdateManifest {
            val manifest = try {
                val o = JSONObject(json)
                if (o.optInt("schema", 0) < 1) throw UpdateException("更新信息格式不对")
                val apk = o.getJSONObject("apk")
                val releases = o.optJSONArray("releases") ?: JSONArray()
                UpdateManifest(
                    packageName = o.getString("packageName"),
                    versionCode = o.getInt("versionCode"),
                    versionName = o.getString("versionName"),
                    apk = ApkFile(apk.getString("path"), apk.getLong("size"), apk.getString("sha256").lowercase()),
                    releases = (0 until releases.length()).map { ReleaseNotes.parse(releases.getJSONObject(it)) }
                        .sortedByDescending { it.versionCode },
                )
            } catch (e: JSONException) {
                throw UpdateException("更新信息格式不对", e)
            }
            manifest.validate()
            return manifest
        }

        private fun UpdateManifest.validate() {
            if (versionCode <= 0 || versionName.isBlank()) throw UpdateException("更新信息里的版本号无效")
            if (apk.size <= 0 || !SHA256.matches(apk.sha256)) throw UpdateException("更新信息里的安装包校验值无效")
            // The APK must sit under the base URL: plain relative segments, no scheme, no "..".
            if (!APK_PATH.matches(apk.path) || apk.path.split('/').any { it == ".." || it == "." }) {
                throw UpdateException("更新信息里的安装包地址无效")
            }
        }
    }
}
