package cn.edu.ustc.scheduler.feature.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import java.io.File

/**
 * Installs a downloaded update through a PackageInstaller session, so no FileProvider is needed.
 * The system still asks the user to confirm, and it refuses an APK signed with another key.
 */
internal object UpdateInstaller {
    private const val ACTION_STATUS = "cn.edu.ustc.scheduler.UPDATE_INSTALL_STATUS"

    /** Blocking: copies [apk] into a new session and commits it. Call off the main thread. */
    fun commit(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        // A session left by an earlier attempt (the user backed out of the confirmation) is dropped.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
                val status = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_STATUS)
                // Mutable so the installer can add its status extras; the intent names our own receiver.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, status, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

/** Receives the session status. Not exported: only our own PendingIntent reaches it. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            // The dialog host opens the confirmation from the activity, which background-start limits allow.
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                AppUpdater.confirmationNeeded(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java))
            // The system replaces and kills this process; BootReceiver handles MY_PACKAGE_REPLACED.
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> AppUpdater.installFinished(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
