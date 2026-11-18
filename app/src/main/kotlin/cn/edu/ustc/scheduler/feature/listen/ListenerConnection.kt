package cn.edu.ustc.scheduler.feature.listen

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.annotation.WorkerThread
import androidx.core.app.NotificationManagerCompat
import cn.edu.ustc.scheduler.MessageListener
import cn.edu.ustc.scheduler.TaskStore

/**
 * Keeps the notification listener bound. After the process is killed (task swiped away, battery
 * savers on MIUI/HyperOS and EMUI) many phones leave the listener unbound although access is still
 * granted, and the home page then asked the user to toggle access in system settings. Here the app
 * asks the system to rebind; if that has not connected after [RETRY_MS] it disables and re-enables
 * the listener component, which makes the system bind it again as the toggle would. Only when
 * nothing has connected after [GIVE_UP_MS] does the home page show the reconnect step.
 *
 * Besides MainActivity, the periodic background job and the overnight maintenance alarm call
 * [ensureAndWait], so the listener comes back without the app being opened.
 */
object ListenerConnection {
    private const val RETRY_MS = 4_000L
    private const val GIVE_UP_MS = 8_000L
    private const val MIN_INTERVAL_MS = 30_000L
    private const val POLL_MS = 200L
    /** Long enough for an attempt to get past the component toggle; for callers with a short time budget. */
    const val TOGGLE_WAIT_MS = RETRY_MS + 1_000L
    /** Long enough to see the attempt connect or give up. */
    const val FULL_WAIT_MS = GIVE_UP_MS + 1_000L
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var attemptStartedAt = Long.MIN_VALUE / 2
    @Volatile private var failed = false

    /** True while an attempt started by [ensure] is still waiting for the system to bind. */
    @JvmStatic
    val reconnecting: Boolean
        get() = !MessageListener.connected && !failed && SystemClock.elapsedRealtime() - attemptStartedAt < GIVE_UP_MS

    /** Called when MainActivity starts or resumes; a no-op while connected, without access, or within [MIN_INTERVAL_MS] of the last try. */
    @JvmStatic
    @Synchronized
    fun ensure(context: Context) {
        val app = context.applicationContext
        if (MessageListener.connected) {
            failed = false
            return
        }
        if (!accessGranted(app)) return
        val now = SystemClock.elapsedRealtime()
        if (now - attemptStartedAt < MIN_INTERVAL_MS) return
        attemptStartedAt = now
        failed = false
        val component = ComponentName(app, MessageListener::class.java)
        requestRebind(component)
        main.postDelayed({
            if (!MessageListener.connected && accessGranted(app)) toggle(app, component)
        }, RETRY_MS)
        main.postDelayed({
            if (!MessageListener.connected) {
                failed = true
                // The same in-app broadcast MessageListener sends on connecting; the pages re-read the status.
                app.sendBroadcast(Intent(TaskStore.ACTION_CHANGED).setPackage(app.packageName))
            }
        }, GIVE_UP_MS)
    }

    /**
     * [ensure] for background callers, which may run in a process started only for them: blocks the
     * calling thread up to [maxWaitMs] while the attempt is under way, so the process is not left
     * before the toggle at [RETRY_MS] has run (once toggled, the system binds the listener and
     * starts the process again if needed). Returns whether the listener is connected. Never call
     * it on the main thread: the attempt's later steps are posted there.
     */
    @JvmStatic
    @WorkerThread
    fun ensureAndWait(context: Context, maxWaitMs: Long): Boolean {
        ensure(context)
        val deadline = SystemClock.elapsedRealtime() + maxWaitMs
        while (reconnecting && SystemClock.elapsedRealtime() < deadline) {
            try {
                Thread.sleep(POLL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        return MessageListener.connected
    }

    /** Asks the system to bind the listener again; harmless when it is already bound. */
    @JvmStatic
    fun requestRebind(component: ComponentName) {
        runCatching { NotificationListenerService.requestRebind(component) }
    }

    /** Back to the manifest's (enabled) state, so no lasting override is left behind. */
    private fun toggle(app: Context, component: ComponentName) {
        val pm = app.packageManager
        runCatching {
            pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
        }
    }

    @JvmStatic
    fun accessGranted(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
}
