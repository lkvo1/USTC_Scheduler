package cn.edu.ustc.scheduler.feature.listen

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.edit
import cn.edu.ustc.scheduler.BuildConfig

/** An installed app that can be listened to. */
data class AppEntry(val packageName: String, val label: String)

/**
 * Which apps' notifications are read for tasks. QQ and WeChat are the defaults; the user can add
 * any installed app with a launcher icon (mail, DingTalk, Feishu, the school app…).
 */
object ListenApps {
    const val QQ = "com.tencent.mobileqq"
    const val WECHAT = "com.tencent.mm"
    private const val FIXTURE = "cn.edu.ustc.scheduler.fixture"
    private const val FILE = "listen_apps"
    private const val KEY = "packages"
    private const val KEY_STRICT = "debug_strict_fixture"
    val DEFAULTS = setOf(QQ, WECHAT)

    @JvmStatic
    fun packages(context: Context): Set<String> =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getStringSet(KEY, null)?.toSet() ?: DEFAULTS

    /**
     * The debug fixture is always accepted in debug builds so device tests keep working, unless a
     * test switches on "strict fixture" to exercise the selection like any third-party app.
     */
    @JvmStatic
    fun isListened(context: Context, packageName: String?): Boolean {
        if (packageName == null || packageName == context.packageName) return false
        if (BuildConfig.DEBUG && packageName == FIXTURE && !strictFixture(context)) return true
        return packageName in packages(context)
    }

    /** Debug-only test switch; always false in release. */
    fun strictFixture(context: Context): Boolean =
        BuildConfig.DEBUG && context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_STRICT, false)

    fun setStrictFixture(context: Context, strict: Boolean) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) { putBoolean(KEY_STRICT, strict) }
    }

    fun setListened(context: Context, packageName: String, listened: Boolean) {
        val updated = packages(context).toMutableSet().apply { if (listened) add(packageName) else remove(packageName) }
        // Synchronous: the listener may start in a fresh process right after this.
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) { putStringSet(KEY, updated) }
    }

    /** Short label used as the task source ("QQ · 群名"); QQ and WeChat keep their historical labels. */
    @JvmStatic
    fun label(context: Context, packageName: String): String = when (packageName) {
        QQ -> "QQ"
        WECHAT -> "微信"
        FIXTURE -> if (strictFixture(context)) packageLabel(context, packageName) else "调试通知（模拟消息）"
        else -> packageLabel(context, packageName)
    }

    private fun packageLabel(context: Context, packageName: String): String = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: packageName

    /** "QQ、微信" or "QQ、微信 等 4 个", for the settings row. */
    @JvmStatic
    fun summary(context: Context): String {
        val labels = packages(context).map { label(context, it) }.sortedWith(compareBy({ it != "QQ" }, { it != "微信" }, { it }))
        return when {
            labels.isEmpty() -> "未选择"
            labels.size <= 3 -> labels.joinToString("、")
            else -> labels.take(2).joinToString("、") + " 等 ${labels.size} 个"
        }
    }

    /** Apps with a launcher entry, minus this app. Needs the <queries> launcher intent in the manifest. */
    fun installedApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val activities = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        } else {
            pm.queryIntentActivities(launcher, 0)
        }
        return activities.map { it.activityInfo.packageName }.distinct()
            .filter { it != context.packageName }
            .map { AppEntry(it, label(context, it)) }
            .sortedBy { it.label }
    }
}
