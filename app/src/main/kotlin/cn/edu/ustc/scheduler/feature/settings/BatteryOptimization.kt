package cn.edu.ustc.scheduler.feature.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri

/**
 * Android's own battery optimization (Doze and App Standby), the same on every phone. Exempting
 * the app lets the background job and alarms run closer to their time; makers' own autostart and
 * background switches are separate (see [BackgroundHint]).
 */
object BatteryOptimization {
    @JvmStatic
    fun isUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /**
     * The system's "allow to always run in the background" dialog; once exempt, the system list
     * instead, where the user can take it back. Google Play limits this request to some kinds of
     * apps, but the app is installed from its own update server, not from Play.
     */
    @JvmStatic
    @SuppressLint("BatteryLife")
    fun intent(context: Context): Intent =
        if (isUnrestricted(context)) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
}
