package cn.edu.ustc.scheduler.feature.mail

import cn.edu.ustc.scheduler.mail.BbSubmissionReceipt
import cn.edu.ustc.scheduler.feature.recurring.NotificationSchedules.Delivery
import cn.edu.ustc.scheduler.feature.triage.AiRetries
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import cn.edu.ustc.scheduler.BuildConfig
import cn.edu.ustc.scheduler.ReminderReceiver
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.feature.triage.SecretStore
import cn.edu.ustc.scheduler.feature.recurring.NotificationSchedules
import cn.edu.ustc.scheduler.mail.MailAccount
import cn.edu.ustc.scheduler.mail.MailAuthException
import cn.edu.ustc.scheduler.mail.MailClient
import cn.edu.ustc.scheduler.mail.MailCursor
import cn.edu.ustc.scheduler.mail.MailException
import cn.edu.ustc.scheduler.mail.MailMessage
import cn.edu.ustc.scheduler.mail.MailText
import cn.edu.ustc.scheduler.mail.TlsConnector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

data class MailState(
    val address: String = "",
    /** An address and a password are saved. */
    val configured: Boolean = false,
    val syncing: Boolean = false,
    val syncedAt: Long = 0,
    val error: String? = null,
    /** The server refused the saved password. Automatic syncs stop until a new one is saved or the user syncs by hand. */
    val authFailed: Boolean = false,
    val log: List<MailLogEntry> = emptyList(),
)

/**
 * Owns the USTC mailbox account and its sync. [NotificationSchedules] applies the selected judge
 * using the message timestamp and shares recurring rules, deduplication and calendar writes with the listener.
 *
 * Settings live in SharedPreferences("mail"); the password in [SecretStore]. Processed mail is
 * remembered by Message-ID, so changing the judge or a reinstall of the cursor never judges the
 * same mail twice (an AI judge costs money per request).
 */
object MailRepository {
    private const val FILE = "mail"
    private const val STALE_MILLIS = 30 * 60 * 1000L
    private const val LOG_SIZE = 30
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "mail-sync").apply { isDaemon = true } }
    private val mutableState = MutableStateFlow(MailState())
    private val lock = Any()
    @Volatile private var loaded = false
    /** Bumped by save and clear; a sync started for an older account publishes nothing. */
    @Volatile private var generation = 0L
    /** Failed attempts also wait [STALE_MILLIS] before an automatic retry. */
    private var attemptedAt = 0L

    val state: StateFlow<MailState> = mutableState.asStateFlow()

    fun load(context: Context): MailState {
        if (!loaded) synchronized(lock) {
            if (!loaded) {
                mutableState.value = read(context.applicationContext)
                loaded = true
            }
        }
        return mutableState.value
    }

    /** Short value for the settings row. */
    fun summary(context: Context): String {
        val state = load(context)
        return when {
            !state.configured -> "未设置"
            state.authFailed -> "密码被拒"
            else -> "已开启"
        }
    }

    /**
     * Saves the account and starts a sync. Returns an error to show next to the form, or null.
     * A blank password keeps the saved one when the address stays the same.
     */
    fun save(context: Context, addressInput: String, passwordInput: String): String? {
        val app = context.applicationContext
        val address = MailAccount.normalizeAddress(addressInput) ?: return "请填写完整的科大邮箱地址，例如 用户名@mail.ustc.edu.cn"
        val password = MailImport.password(passwordInput)
        synchronized(lock) {
            load(app)
            val prefs = prefs(app)
            val secrets = SecretStore(app)
            val sameAddress = address == prefs.getString("address", null)
            if (password.isEmpty() && (!sameAddress || secrets.get(SecretStore.MAIL_PASSWORD).isEmpty())) return "请填写客户端专用密码"
            if (!sameAddress) forgetSyncedAddress(app)
            generation++
            prefs.edit(commit = true) {
                // Another mailbox starts over: its UIDs and Message-IDs have nothing to do with the old one.
                if (!sameAddress) clear()
                putString("address", address)
                putBoolean("auth_failed", false)
                remove("error")
            }
            if (password.isNotEmpty()) secrets.put(SecretStore.MAIL_PASSWORD, password)
            attemptedAt = 0
            mutableState.value = read(app)
        }
        cn.edu.ustc.scheduler.feature.sync.DriveSync.localChange(app)
        refresh(app, force = true)
        return null
    }

    internal fun applySyncedAddress(context: Context, address: String) = synchronized(lock) {
        load(context)
        if (mutableState.value.address == address) return@synchronized
        generation++
        SecretStore(context).put(SecretStore.MAIL_PASSWORD,"")
        prefs(context).edit(commit=true) { clear(); putString("address",address) }
        mutableState.value=read(context)
    }

    private fun forgetSyncedAddress(app: Context) {
        val previous = prefs(app).getString("address", null) ?: return
        val id = cn.edu.ustc.scheduler.sync.fingerprint("mail:$previous")
        app.getSharedPreferences("sync_attributes", Context.MODE_PRIVATE).edit().remove("source/$id").apply()
    }

    /** Forgets the account, password and sync state. Tasks already imported stay. */
    fun clear(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            forgetSyncedAddress(app)
            generation++
            prefs(app).edit(commit = true) { clear() }
            SecretStore(app).put(SecretStore.MAIL_PASSWORD, "")
            attemptedAt = 0
            mutableState.value = MailState()
            loaded = true
        }
        cn.edu.ustc.scheduler.feature.sync.DriveSync.localChange(app)
    }

    /**
     * Starts a sync unless one is running or, when not [force]d, the last attempt is recent or the
     * password was refused. USTC has blocked client logins from an address after repeated
     * failures, so a refused password is only retried when the user asks (the background job
     * never forces). Returns whether a sync started.
     */
    fun refresh(context: Context, force: Boolean): Boolean {
        val app = context.applicationContext
        synchronized(lock) {
            val current = load(app)
            if (!current.configured || current.syncing) return false
            val now = System.currentTimeMillis()
            if (!force && (current.authFailed || now - maxOf(current.syncedAt, attemptedAt) in 0 until STALE_MILLIS)) return false
            attemptedAt = now
            mutableState.update { it.copy(syncing = true, error = null) }
            val started = generation
            worker.execute { sync(app, started) }
            return true
        }
    }

    private fun sync(app: Context, started: Long) {
        val (account, cursor) = synchronized(lock) {
            if (started != generation) return
            val prefs = prefs(app)
            val address = prefs.getString("address", null).orEmpty()
            val password = SecretStore(app).get(SecretStore.MAIL_PASSWORD)
            if (address.isEmpty() || password.isEmpty()) {
                mutableState.update { it.copy(syncing = false, configured = false) }
                return
            }
            MailAccount(address, password) to MailCursor(prefs.getLong("uid_validity", 0), prefs.getLong("last_uid", 0))
        }
        try {
            val client = MailClient(
                connect = { host, port -> TlsConnector.connect(host, port, HttpsURLConnection.getDefaultHostnameVerifier()) },
                clientVersion = BuildConfig.VERSION_NAME,
            )
            val fetch = client.fetch(account, cursor, System.currentTimeMillis())
            val imported = import(app, started, account.address, fetch.messages)
            synchronized(lock) {
                if (started != generation) return
                prefs(app).edit(commit = true) {
                    putLong("uid_validity", fetch.cursor.uidValidity)
                    putLong("last_uid", fetch.cursor.lastUid)
                    putLong("synced_at", System.currentTimeMillis())
                    putBoolean("auth_failed", false)
                    remove("error")
                }
                mutableState.value = read(app)
            }
            if (imported > 0) runCatching { ReminderReceiver.notifyImported(app, "科大邮箱", imported) }
        } catch (_: MailAuthException) {
            fail(app, started, "邮箱拒绝了这个密码。请在网页版生成新的客户端专用密码后重新保存；在此之前不会自动重试。", authFailed = true)
        } catch (e: MailException) {
            fail(app, started, e.message ?: "读取邮箱失败")
        } catch (e: Exception) {
            fail(app, started, "读取邮箱失败（${e.javaClass.simpleName}）")
        }
    }

    /** Judges and imports each unseen message; returns how many tasks were added. */
    private fun import(app: Context, started: Long, address: String, messages: List<MailMessage>): Int {
        var added = 0
        TaskStore(app).use { store ->
            for (message in messages) {
                if (started != generation) break
                if (message.key in keys(prefs(app))) continue
                val text = MailText.forTriage(message)
                val source = MailImport.source(message)
                val result = if (BbSubmissionReceipt.matches(message.fromName, message.fromAddress, message.subject, message.body)) {
                    Delivery(0, BbSubmissionReceipt.EXPLANATION)
                } else AiRetries.mail(app, store, text, source, message.sentAt,
                    address, MailImport.note("", message), { started == generation })
                added += result.added
                // Recorded per message, so an interrupted sync does not send the same mail to an AI judge again.
                synchronized(lock) {
                    if (started != generation) return added
                    val prefs = prefs(app)
                    val log = listOf(MailImport.entry(message, result.added, result.explanation)) + readLog(prefs)
                    prefs.edit(commit = true) {
                        putString("keys", MailImport.remember(keys(prefs), listOf(message.key)).joinToString("\n"))
                        putString("log", encodeLog(log.take(LOG_SIZE)))
                    }
                    mutableState.update { it.copy(log = log.take(LOG_SIZE)) }
                }
            }
        }
        return added
    }

    private fun fail(app: Context, started: Long, message: String, authFailed: Boolean = false) {
        synchronized(lock) {
            if (started != generation) return
            prefs(app).edit(commit = true) {
                putString("error", message)
                if (authFailed) putBoolean("auth_failed", true)
            }
            mutableState.value = read(app)
        }
    }

    private fun read(app: Context): MailState {
        val prefs = prefs(app)
        val address = prefs.getString("address", null).orEmpty()
        return MailState(
            address = address,
            configured = address.isNotEmpty() && SecretStore(app).get(SecretStore.MAIL_PASSWORD).isNotEmpty(),
            syncedAt = prefs.getLong("synced_at", 0),
            error = prefs.getString("error", null),
            authFailed = prefs.getBoolean("auth_failed", false),
            log = readLog(prefs),
        )
    }

    private fun keys(prefs: SharedPreferences): List<String> =
        prefs.getString("keys", null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    private fun readLog(prefs: SharedPreferences): List<MailLogEntry> = runCatching {
        val array = JSONArray(prefs.getString("log", "[]"))
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            MailLogEntry(o.getLong("sent"), o.optString("from"), o.optString("subject"), o.optInt("count"), o.optString("why"))
        }
    }.getOrDefault(emptyList())

    private fun encodeLog(entries: List<MailLogEntry>): String = JSONArray().apply {
        entries.forEach { e ->
            put(JSONObject().put("sent", e.sentAt).put("from", e.sender).put("subject", e.subject).put("count", e.count).put("why", e.explanation))
        }
    }.toString()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
