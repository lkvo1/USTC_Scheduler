package cn.edu.ustc.scheduler.feature.wellbeing

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.Executors

/** The pages of the 心情与休息 group; each opens as its own [WellbeingActivity]. */
enum class WellbeingPage { HELP, CHECK_IN, BREATHING, GROUNDING, HISTORY }

/**
 * Hosts one wellbeing page, chosen by the intent. Everything here works offline; the database is
 * only touched on [worker].
 */
class WellbeingActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var page: WellbeingPage
    private var form by mutableStateOf(CheckInForm())
    private var saving by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var result by mutableStateOf<CheckInResult?>(null)
    private var history by mutableStateOf<List<MoodEntry>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        page = intent.getStringExtra(EXTRA_PAGE)?.let { runCatching { WellbeingPage.valueOf(it) }.getOrNull() } ?: WellbeingPage.HELP
        if (page == WellbeingPage.CHECK_IN && WellbeingSettings.enabled(this, WellbeingSettings.EVENING_QUESTION)) {
            val now = LocalDateTime.now(CAMPUS_ZONE)
            if (intent.getBooleanExtra(EXTRA_EVENING, false) || now.hour >= EVENING_FROM) {
                form = form.copy(question = EveningQuestions.forDay(now.toLocalDate()))
            }
        }
        if (page == WellbeingPage.HISTORY) loadHistory()
        setContent { UstcTheme { Content() } }
    }

    override fun onDestroy() {
        // Let a save that is under way finish.
        worker.shutdown()
        super.onDestroy()
    }

    @Composable
    private fun Content() {
        val help = { open(WellbeingPage.HELP) }
        when (page) {
            WellbeingPage.HELP -> HelpScreen(crisis = intent.getBooleanExtra(EXTRA_CRISIS, false), onContact = ::contact, onBack = ::finish)
            WellbeingPage.CHECK_IN -> {
                val done = result
                if (done != null) {
                    CheckInDoneScreen(
                        done, onOpen = ::open,
                        onCrisisHelp = { startActivity(helpIntent(this, crisis = true)) },
                        onContact = ::contact, onDone = ::finish,
                    )
                } else {
                    CheckInScreen(
                        form, saving, error,
                        onChange = { form = it; error = null },
                        onSave = ::save, onBack = ::finish, onHelp = help,
                    )
                }
            }
            WellbeingPage.BREATHING -> BreathingScreen(onBack = ::finish, onHelp = help)
            WellbeingPage.GROUNDING -> GroundingScreen(onBack = ::finish, onHelp = help)
            WellbeingPage.HISTORY -> HistoryScreen(history, onDelete = ::deleteOne, onExport = ::export, onDeleteAll = ::confirmDeleteAll, onBack = ::finish)
        }
    }

    private fun open(target: WellbeingPage) = startActivity(WellbeingActivity.intent(this, target))

    private fun save() {
        val f = form
        val note = MoodModel.cleanNote(f.note)
        val quadrant = f.quadrant
        if (quadrant == null && note == null) {
            error = WellbeingCopy.CHOOSE_FIRST
            return
        }
        saving = true
        error = null
        val app = applicationContext
        worker.execute {
            val now = System.currentTimeMillis()
            val outcome = runCatching {
                WellbeingStore(app).use { store ->
                    store.saveMood(
                        MoodEntry(
                            at = now,
                            energy = quadrant?.energy ?: 0,
                            pleasantness = quadrant?.pleasantness ?: 0,
                            words = quadrant?.words?.filter { it in f.words }.orEmpty(),
                            reasons = Reason.entries.filter { it in f.reasons },
                            note = note,
                        ),
                    )
                    val all = store.moods()
                    val suggest = MoodModel.suggestHelp(all, WellbeingSettings.lastHelpSuggestedAt(app), now)
                    if (suggest) WellbeingSettings.markHelpSuggested(app, now)
                    CheckInResult(MoodModel.recordedDays(all), quadrant?.unpleasant == true, suggest, DistressSignals.matches(note))
                }
            }
            runOnUiThread {
                saving = false
                outcome.onSuccess { result = it }.onFailure { error = WellbeingCopy.SAVE_FAILED }
            }
        }
    }

    private fun loadHistory() {
        val app = applicationContext
        worker.execute {
            val entries = runCatching { WellbeingStore(app).use { it.moods() } }.getOrDefault(emptyList())
            runOnUiThread { history = entries }
        }
    }

    private fun deleteOne(entry: MoodEntry) {
        val app = applicationContext
        worker.execute {
            runCatching { WellbeingStore(app).use { it.deleteMood(entry.id) } }
            loadHistory()
        }
    }

    private fun confirmDeleteAll() {
        AlertDialog.Builder(this)
            .setTitle("删除全部心情数据？")
            .setMessage(WellbeingCopy.DELETE_ALL_CONFIRM)
            .setNegativeButton("保留", null)
            .setPositiveButton("删除") { _, _ ->
                val app = applicationContext
                worker.execute {
                    WellbeingStore.deleteEverything(app)
                    runOnUiThread {
                        history = emptyList()
                        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun export() {
        val app = applicationContext
        worker.execute {
            val text = runCatching { WellbeingStore(app).use { exportJson(it.moods()) } }.getOrNull() ?: return@execute
            runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(send, "导出心情记录"))
            }
        }
    }

    private fun contact(contact: HelpContact) {
        val target = when (contact.kind) {
            // ACTION_DIAL only opens the dialer with the number filled in; nothing is called without the user.
            ContactKind.PHONE -> Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + contact.value.replace("-", "")))
            ContactKind.EMAIL -> Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + contact.value))
            ContactKind.WEB -> Intent(Intent.ACTION_VIEW, Uri.parse(contact.target))
        }
        try {
            startActivity(target)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "这台手机打不开它，可以记下：" + contact.value, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val EXTRA_PAGE = "page"
        private const val EXTRA_EVENING = "evening"
        private const val EXTRA_CRISIS = "crisis"
        /** From this hour a check-in opened from the home page also asks the evening question. */
        private const val EVENING_FROM = 17

        @JvmStatic
        fun intent(context: Context, page: WellbeingPage): Intent =
            Intent(context, WellbeingActivity::class.java).putExtra(EXTRA_PAGE, page.name)

        /** [evening]: opened from the evening review, so the evening question is asked whatever the hour. */
        @JvmStatic
        fun checkInIntent(context: Context, evening: Boolean): Intent = intent(context, WellbeingPage.CHECK_IN).putExtra(EXTRA_EVENING, evening)

        @JvmStatic
        fun helpIntent(context: Context, crisis: Boolean): Intent = intent(context, WellbeingPage.HELP).putExtra(EXTRA_CRISIS, crisis)

        /** Plain JSON the user hands to an app of their choice; notes are decrypted. */
        fun exportJson(entries: List<MoodEntry>): String {
            val array = JSONArray()
            entries.forEach { e ->
                array.put(
                    JSONObject()
                        .put("at", Instant.ofEpochMilli(e.at).atZone(CAMPUS_ZONE).toOffsetDateTime().toString())
                        .put("kind", e.kind.name.lowercase())
                        .put("energy", e.energy)
                        .put("pleasantness", e.pleasantness)
                        .put("words", JSONArray(e.words))
                        .put("reasons", JSONArray(e.reasons.map { it.key }))
                        .put("note", e.note ?: JSONObject.NULL),
                )
            }
            return array.toString(2)
        }
    }
}
