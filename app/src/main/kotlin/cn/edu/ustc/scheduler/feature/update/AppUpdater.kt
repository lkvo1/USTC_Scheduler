package cn.edu.ustc.scheduler.feature.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.core.net.toUri
import cn.edu.ustc.scheduler.BuildConfig
import cn.edu.ustc.scheduler.update.SignedManifest
import cn.edu.ustc.scheduler.update.UpdateClient
import cn.edu.ustc.scheduler.update.UpdateManifest
import cn.edu.ustc.scheduler.update.UpdateOffer
import cn.edu.ustc.scheduler.update.UpdatePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Where the update dialog is in the download-and-install flow. */
sealed interface UpdateStep {
    data object Prompt : UpdateStep
    data class Downloading(val read: Long, val total: Long) : UpdateStep
    /** Downloaded and verified; [needsPermission] while "安装未知应用" is off for this app. */
    data class Ready(val apk: File, val needsPermission: Boolean = false, val note: String? = null) : UpdateStep
    /** Waiting for the system installer; [confirm] is its confirmation screen, not yet opened. */
    data class Installing(val apk: File, val confirm: Intent? = null) : UpdateStep
    /** [apk] is set when only the install failed, so retrying skips the download. */
    data class Failed(val message: String, val apk: File? = null) : UpdateStep
}

data class UpdateUi(val offer: UpdateOffer, val step: UpdateStep, val visible: Boolean)

/**
 * In-app updates. MainActivity calls [attach] on creation: a fresh launch fetches the signed
 * manifest and pops up the dialog when there is a newer version the user has not skipped. A
 * mandatory update (security or major, see [UpdatePolicy]) cannot be dismissed, and is restored
 * from the last verified manifest when the phone is offline. Process-wide, so a download keeps
 * going while the activity is recreated. Disabled when the build has no update URL (debug).
 */
object AppUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val state = MutableStateFlow<UpdateUi?>(null)
    val ui: StateFlow<UpdateUi?> = state
    private var checking: Job? = null
    private var downloading: Job? = null
    // Set when "检查更新" is tapped, so a check already under way reports its result. Main thread only.
    private var reportResult = false

    val enabled: Boolean get() = BuildConfig.UPDATE_BASE_URL.isNotBlank() && BuildConfig.UPDATE_PUBLIC_KEY.isNotBlank()

    /** The newer version found by the last check in this process, for the settings row. */
    val availableVersion: String? get() = state.value?.offer?.versionName

    /** Binds the dialog to [activity]; [freshLaunch] (no saved state) also checks for updates. */
    @JvmStatic
    fun attach(activity: ComponentActivity, freshLaunch: Boolean) {
        if (!enabled) return
        UpdateDialogHost.bind(activity)
        if (!freshLaunch) return
        val app = activity.applicationContext
        // Offline must not bypass a mandatory update that an earlier check already verified.
        cachedManifest(app)?.let { manifest ->
            if (UpdatePolicy.offer(manifest, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)?.forced == true) apply(app, manifest, manual = false)
        }
        check(app, manual = false)
    }

    /** "检查更新" in settings: always reports a result and shows even a skipped version. */
    fun checkNow(context: Context) {
        if (!enabled) return
        toast(context, "正在检查更新…")
        check(context.applicationContext, manual = true)
    }

    private fun check(app: Context, manual: Boolean) {
        if (manual) reportResult = true
        if (checking?.isActive == true) return
        checking = scope.launch {
            val result = runCatching { client().fetch() }
            main.post {
                val report = reportResult
                reportResult = false
                result.onSuccess { fetched ->
                    UpdateStore.saveEnvelope(app, fetched.envelope)
                    apply(app, fetched.manifest, report)
                    if (report && state.value == null) toast(app, "已是最新版本 ${BuildConfig.VERSION_NAME}")
                }.onFailure { e ->
                    if (report) toast(app, "检查更新失败：" + (e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun apply(app: Context, manifest: UpdateManifest, manual: Boolean) {
        val offer = UpdatePolicy.offer(manifest, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
        val current = state.value
        val busy = current != null && current.step !is UpdateStep.Prompt && current.step !is UpdateStep.Failed
        if (offer == null) {
            if (!busy) {
                state.value = null
                cleanDownloads(app, keep = null)
            }
            return
        }
        val prompt = manual || UpdatePolicy.shouldPrompt(offer, UpdateStore.skipped(app))
        if (busy && current!!.offer.versionCode == offer.versionCode) {
            // A download or install of this version is under way; refresh the notes, keep the step.
            state.value = current.copy(offer = offer, visible = current.visible || prompt)
            return
        }
        if (busy) downloading?.cancel()
        state.value = UpdateUi(offer, UpdateStep.Prompt, visible = prompt)
        cleanDownloads(app, keep = apkFile(app, offer))
    }

    private fun cachedManifest(app: Context): UpdateManifest? {
        val envelope = UpdateStore.envelope(app) ?: return null
        return runCatching { SignedManifest.open(envelope, BuildConfig.UPDATE_PUBLIC_KEY, BuildConfig.APPLICATION_ID) }.getOrNull()
    }

    // --- dialog actions ---

    /** "以后再说": hides an optional update until the next launch; a download in progress stops. */
    fun later() {
        val ui = state.value ?: return
        if (ui.offer.forced) return
        if (ui.step is UpdateStep.Downloading) {
            downloading?.cancel()
            state.value = ui.copy(step = UpdateStep.Prompt, visible = false)
        } else {
            state.value = ui.copy(visible = false)
        }
    }

    /** "跳过此版本": no more prompts on launch until a newer version is published. */
    fun skip(context: Context) {
        val ui = state.value ?: return
        if (ui.offer.forced) return
        UpdateStore.skip(context, ui.offer.versionCode)
        later()
    }

    fun download(context: Context) {
        val ui = state.value ?: return
        if (ui.step is UpdateStep.Downloading) return
        val app = context.applicationContext
        val offer = ui.offer
        val target = apkFile(app, offer)
        state.value = ui.copy(step = UpdateStep.Downloading(0, offer.manifest.apk.size))
        val previous = downloading
        downloading = scope.launch {
            // A cancelled download may still sit in a blocking read; let it remove its .part file first.
            previous?.cancelAndJoin()
            try {
                var shown = -1L
                client().download(offer.manifest, target) { read, total ->
                    ensureActive()
                    // One state change per percent is plenty for the progress bar.
                    val percent = read * 100 / total
                    if (percent != shown) {
                        shown = percent
                        replaceStep<UpdateStep.Downloading>(offer, UpdateStep.Downloading(read, total))
                    }
                }
                ensureActive()
                val allowed = app.packageManager.canRequestPackageInstalls()
                replaceStep<UpdateStep.Downloading>(offer, UpdateStep.Ready(target, needsPermission = !allowed))
                // The user already chose to update, so go straight on to the installer when allowed.
                if (allowed) main.post { install(app) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                replaceStep<UpdateStep.Downloading>(offer, UpdateStep.Failed(e.message ?: "下载失败"))
            }
        }
    }

    /**
     * Hands the verified APK to the system installer. Without "安装未知应用" for this app, opens
     * that setting instead; the dialog then asks the user to come back and tap 安装 again.
     */
    fun install(context: Context) {
        val ui = state.value ?: return
        val apk = when (val step = ui.step) {
            is UpdateStep.Ready -> step.apk
            is UpdateStep.Installing -> step.apk
            is UpdateStep.Failed -> step.apk
            else -> null
        } ?: return download(context)
        if (!context.packageManager.canRequestPackageInstalls()) {
            state.value = ui.copy(step = UpdateStep.Ready(apk, needsPermission = true))
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            if (context !is Activity) settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(settings) }
            return
        }
        val app = context.applicationContext
        state.value = ui.copy(step = UpdateStep.Installing(apk))
        scope.launch {
            try {
                UpdateInstaller.commit(app, apk)
            } catch (e: Exception) {
                replaceStep<UpdateStep.Installing>(ui.offer, UpdateStep.Failed("无法启动安装：" + (e.message ?: e.javaClass.simpleName), apk))
            }
        }
    }

    /** "重试": downloads again, or only reinstalls when the APK is already here. */
    fun retry(context: Context) {
        val step = state.value?.step
        if (step is UpdateStep.Failed && step.apk != null) install(context) else download(context)
    }

    // --- from UpdateInstallReceiver and UpdateDialogHost ---

    internal fun confirmationNeeded(confirm: Intent?) {
        state.update { ui ->
            val step = ui?.step as? UpdateStep.Installing ?: return@update ui
            ui.copy(step = step.copy(confirm = confirm), visible = true)
        }
    }

    /** Called by the dialog host right before it opens the confirmation screen. */
    internal fun confirmationOpened() {
        state.update { ui ->
            val step = ui?.step as? UpdateStep.Installing ?: return@update ui
            ui.copy(step = step.copy(confirm = null))
        }
    }

    internal fun installFinished(status: Int, message: String?) {
        state.update { ui ->
            val apk = (ui?.step as? UpdateStep.Installing)?.apk ?: return@update ui
            val step = when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateStep.Ready(apk, note = "已取消安装")
                PackageInstaller.STATUS_FAILURE_CONFLICT ->
                    UpdateStep.Failed("和已安装的版本签名不一致，无法覆盖安装。请先卸载当前版本，再手动安装新版本。", apk)
                PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateStep.Failed("存储空间不足，清理后再试", apk)
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateStep.Failed("安装包和这台设备不兼容", apk)
                PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateStep.Failed("安装被系统阻止" + detail(message), apk)
                else -> UpdateStep.Failed("安装失败" + detail(message), apk)
            }
            ui.copy(step = step, visible = true)
        }
    }

    private fun detail(message: String?) = if (message.isNullOrBlank()) "" else "（${message.take(120)}）"

    /** Moves [offer]'s dialog on to [step] unless the user already left step [S], e.g. cancelled. */
    private inline fun <reified S : UpdateStep> replaceStep(offer: UpdateOffer, step: UpdateStep) {
        state.update { ui -> if (ui != null && ui.offer.versionCode == offer.versionCode && ui.step is S) ui.copy(step = step) else ui }
    }

    private fun client() = UpdateClient(
        BuildConfig.UPDATE_BASE_URL,
        BuildConfig.UPDATE_PUBLIC_KEY,
        BuildConfig.APPLICATION_ID,
        userAgent = "USTCScheduler/${BuildConfig.VERSION_NAME}",
    )

    private fun updatesDir(context: Context) = File(context.cacheDir, "updates")

    private fun apkFile(context: Context, offer: UpdateOffer) = File(updatesDir(context), "ustc-scheduler-${offer.versionCode}.apk")

    /** Removes APKs of other versions and leftover partial downloads. */
    private fun cleanDownloads(context: Context, keep: File?) {
        if (downloading?.isActive == true) return
        updatesDir(context).listFiles()?.forEach { if (it != keep) it.delete() }
    }

    private fun toast(context: Context, text: String) = Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()
}

/** SharedPreferences("update"): the last verified envelope and the version the user skipped. */
internal object UpdateStore {
    private fun prefs(context: Context) = context.getSharedPreferences("update", Context.MODE_PRIVATE)

    fun envelope(context: Context): String? = prefs(context).getString("envelope", null)

    fun saveEnvelope(context: Context, envelope: String) = prefs(context).edit { putString("envelope", envelope) }

    fun skipped(context: Context): Int = prefs(context).getInt("skipped_version_code", 0)

    fun skip(context: Context, versionCode: Int) = prefs(context).edit { putInt("skipped_version_code", versionCode) }
}
