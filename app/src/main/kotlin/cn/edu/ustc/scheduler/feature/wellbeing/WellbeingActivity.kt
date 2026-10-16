package cn.edu.ustc.scheduler.feature.wellbeing

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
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
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.Executors

/** The pages of the 心情与休息 group; each opens as its own [WellbeingActivity]. */
enum class WellbeingPage { HELP, CHECK_IN, BREATHING, GROUNDING, HISTORY, FIRST_STEP, WORRIES, PATHS }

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
    private var stepForm by mutableStateOf(FirstStepForm())
    private var worryUi by mutableStateOf(WorryUi())
    private var pathUi by mutableStateOf(PathUi())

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
        when (page) {
            WellbeingPage.HISTORY -> loadHistory()
            WellbeingPage.FIRST_STEP -> loadFirstStep()
            WellbeingPage.WORRIES -> loadWorries()
            WellbeingPage.PATHS -> loadPaths()
            else -> Unit
        }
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
            WellbeingPage.FIRST_STEP -> FirstStepScreen(
                stepForm,
                onChange = { stepForm = it.copy(error = null) },
                onPickTime = ::pickStartTime, onAskAi = ::askStepAi, onSave = ::saveStep, onBack = ::finish, onHelp = help,
            )
            WellbeingPage.WORRIES -> WorriesScreen(worryUi, worryActions)
            WellbeingPage.PATHS -> PathsScreen(pathUi, pathActions)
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

    // ---- 先做一小步 ----

    private fun loadFirstStep() {
        val id = intent.getStringExtra(EXTRA_TASK_ID)
        val app = applicationContext
        worker.execute {
            val task = id?.let { taskId -> runCatching { TaskStore(app).use { it.get(taskId) } }.getOrNull() }
            val events = runCatching { CampusRepository.load(app).snapshot?.events.orEmpty() }.getOrDefault(emptyList())
            val slots = FirstStep.slots(LocalDateTime.now(CAMPUS_ZONE), events)
            val ai = runCatching { WellbeingAi.available(app) }.getOrDefault(false)
            runOnUiThread {
                if (task == null) {
                    finish()
                } else {
                    stepForm = stepForm.copy(loaded = true, taskTitle = task.title.orEmpty(), taskText = task.originalText.orEmpty(), slots = slots, aiAvailable = ai)
                }
            }
        }
    }

    private fun pickStartTime() {
        val now = LocalDateTime.now(CAMPUS_ZONE)
        DatePickerDialog(this, { _, year, month, day ->
            TimePickerDialog(this, { _, hour, minute ->
                val start = LocalDateTime.of(year, month + 1, day, hour, minute)
                stepForm = stepForm.copy(start = start, startLabel = FirstStep.label(start, LocalDate.now(CAMPUS_ZONE)), error = null)
            }, 20, 0, true).show()
        }, now.year, now.monthValue - 1, now.dayOfMonth).show()
    }

    private fun askStepAi() {
        val f = stepForm
        stepForm = f.copy(aiBusy = true, aiError = null)
        val app = applicationContext
        worker.execute {
            val outcome = runCatching { WellbeingAi.breakDown(app, f.taskTitle, f.taskText) }
            runOnUiThread {
                stepForm = outcome.fold(
                    onSuccess = { steps -> stepForm.copy(aiBusy = false, aiSteps = steps, aiError = if (steps.isEmpty()) WellbeingCopy.AI_FAILED else null) },
                    onFailure = { e -> stepForm.copy(aiBusy = false, aiError = WellbeingCopy.AI_FAILED + (e.message?.let { "（$it）" } ?: "")) },
                )
            }
        }
    }

    private fun saveStep() {
        val f = stepForm
        val start = f.start
        if (f.action.isBlank() || start == null) {
            stepForm = f.copy(error = WellbeingCopy.FIRST_STEP_MISSING)
            return
        }
        if (!start.isAfter(LocalDateTime.now(CAMPUS_ZONE))) {
            stepForm = f.copy(error = WellbeingCopy.FIRST_STEP_PAST)
            return
        }
        stepForm = f.copy(saving = true, error = null)
        val app = applicationContext
        worker.execute {
            val outcome = runCatching {
                TaskStore(app).use { it.save(FirstStep.task(f.taskTitle, f.action, start, f.place, System.currentTimeMillis())) }
            }
            runOnUiThread {
                stepForm = if (outcome.isSuccess) {
                    stepForm.copy(saving = false, saved = WellbeingCopy.firstStepSaved(f.startLabel.orEmpty(), f.action.trim()))
                } else {
                    stepForm.copy(saving = false, error = WellbeingCopy.SAVE_FAILED)
                }
            }
        }
    }

    // ---- 担心清单 ----

    private fun loadWorries() {
        val app = applicationContext
        worker.execute {
            val list = runCatching { WellbeingStore(app).use { it.worries() } }.getOrDefault(emptyList())
            val ai = runCatching { WellbeingAi.available(app) }.getOrDefault(false)
            val review = WellbeingSettings.reviewTime(app)
            val reminder = WellbeingSettings.enabled(app, WellbeingSettings.WORRY_REMINDER)
            runOnUiThread { worryUi = worryUi.copy(worries = list, aiAvailable = ai, review = review, reminder = reminder) }
        }
    }

    /** Runs [block] on the worker, then reloads the list. */
    private fun worryWrite(block: (WellbeingStore) -> Unit) {
        val app = applicationContext
        worker.execute {
            val list = runCatching {
                WellbeingStore(app).use { store ->
                    block(store)
                    store.worries()
                }
            }.getOrNull()
            runOnUiThread {
                if (list != null) worryUi = worryUi.copy(worries = list) else toast(WellbeingCopy.SAVE_FAILED)
            }
        }
    }

    private val worryActions = object : WorryActions {
        override fun draft(text: String) {
            worryUi = worryUi.copy(draft = text)
        }

        override fun add() {
            val text = worryUi.draft.trim()
            if (text.isEmpty()) return
            worryUi = worryUi.copy(draft = "", crisis = worryUi.crisis || DistressSignals.matches(text))
            worryWrite { it.saveWorry(Worry(createdAt = System.currentTimeMillis(), text = text)) }
        }

        override fun act(id: String) {
            worryUi = worryUi.copy(
                acting = if (worryUi.acting == id) null else id,
                actionText = "",
                choices = WorryModel.actionChoices(LocalDateTime.now(CAMPUS_ZONE), worryUi.review),
            )
        }

        override fun actionText(text: String) {
            worryUi = worryUi.copy(actionText = text)
        }

        override fun saveAction(dueAt: Long) {
            val id = worryUi.acting ?: return
            val action = worryUi.actionText.trim()
            if (action.isEmpty()) {
                toast(WellbeingCopy.WORRY_ACTION_HINT)
                return
            }
            worryUi = worryUi.copy(acting = null, actionText = "")
            val app = applicationContext
            worryWrite { store ->
                val task = WorryModel.task(action, dueAt, System.currentTimeMillis())
                TaskStore(app).use { it.save(task) }
                store.setWorryState(id, WorryState.ACTED, task.id)
            }
            toast("已加进日程")
        }

        override fun park(id: String) = worryWrite { it.setWorryState(id, WorryState.PARKED) }

        override fun drop(id: String) = worryWrite { it.setWorryState(id, WorryState.DROPPED) }

        override fun delete(id: String) = worryWrite { it.deleteWorry(id) }

        override fun askAi(id: String) {
            val worry = worryUi.worries?.firstOrNull { it.id == id } ?: return
            if (DistressSignals.matches(worry.text)) {
                worryUi = worryUi.copy(crisis = true, aiError = WellbeingCopy.AI_REFUSED)
                return
            }
            worryUi = worryUi.copy(aiBusy = id, aiError = null)
            val app = applicationContext
            worker.execute {
                val outcome = runCatching { WellbeingAi.sortOut(app, worry.text) }
                runOnUiThread {
                    worryUi = outcome.fold(
                        onSuccess = { answer -> worryUi.copy(aiBusy = null, aiAnswers = worryUi.aiAnswers + (id to answer)) },
                        onFailure = { worryUi.copy(aiBusy = null, aiError = WellbeingCopy.AI_FAILED) },
                    )
                }
            }
        }

        override fun reminder(on: Boolean) {
            WellbeingSettings.set(this@WellbeingActivity, WellbeingSettings.WORRY_REMINDER, on)
            WellbeingAlarms.schedule(this@WellbeingActivity)
            worryUi = worryUi.copy(reminder = on)
        }

        override fun pickReview() {
            val options = WorryModel.reviewTimes
            AlertDialog.Builder(this@WellbeingActivity)
                .setTitle("担心时间")
                .setSingleChoiceItems(options.map { it.label }.toTypedArray(), options.indexOf(worryUi.review)) { dialog, n ->
                    WellbeingSettings.setReviewTime(this@WellbeingActivity, options[n])
                    WellbeingAlarms.schedule(this@WellbeingActivity)
                    worryUi = worryUi.copy(review = options[n])
                    dialog.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        override fun crisisCall() = contact(HelpResources.national.first())

        override fun crisisHelp() = startActivity(helpIntent(this@WellbeingActivity, crisis = true))

        override fun back() = finish()

        override fun help() = open(WellbeingPage.HELP)
    }

    // ---- 去向规划 ----

    private fun loadPaths() {
        val app = applicationContext
        worker.execute {
            val outcome = runCatching {
                val (plans, links) = WellbeingStore(app).use { PathModel.allSlots(it.paths()) to it.experiments() }
                // A task the user deleted simply drops out of the list.
                val experiments = TaskStore(app).use { tasks ->
                    links.mapValues { (_, ids) -> ids.mapNotNull { id -> tasks.get(id)?.let { Experiment(it.id, it.title.orEmpty(), it.dueAt, it.completed) } } }
                }
                val activities = PathModel.upcomingActivities(CampusRepository.load(app).snapshot?.events.orEmpty(), LocalDateTime.now(CAMPUS_ZONE))
                Triple(plans, experiments, activities)
            }
            runOnUiThread {
                outcome.onSuccess { (plans, experiments, activities) ->
                    pathUi = pathUi.copy(loaded = true, plans = plans, experiments = experiments, activities = activities)
                }.onFailure {
                    pathUi = pathUi.copy(loaded = true)
                    toast(WellbeingCopy.SAVE_FAILED)
                }
            }
        }
    }

    /** Saves [task] as a small experiment of [slot] (none when null), then reloads the page. */
    private fun saveExperimentTask(task: cn.edu.ustc.scheduler.Task, slot: Int?) {
        val app = applicationContext
        worker.execute {
            val ok = runCatching {
                TaskStore(app).use { it.save(task) }
                if (slot != null) WellbeingStore(app).use { it.addExperiment(slot, task.id) }
            }.isSuccess
            runOnUiThread { toast(if (ok) "已加进日程：" + task.title else WellbeingCopy.SAVE_FAILED) }
            if (ok) loadPaths()
        }
    }

    /** Date, then time; [onPicked] gets epoch millis. */
    private fun pickDateTime(defaultHour: Int, onPicked: (Long) -> Unit) {
        val now = LocalDateTime.now(CAMPUS_ZONE)
        DatePickerDialog(this, { _, year, month, day ->
            TimePickerDialog(this, { _, hour, minute ->
                onPicked(LocalDateTime.of(year, month + 1, day, hour, minute).atZone(CAMPUS_ZONE).toInstant().toEpochMilli())
            }, defaultHour, 0, true).show()
        }, now.year, now.monthValue - 1, now.dayOfMonth).show()
    }

    private val pathActions = object : PathActions {
        override fun change(plan: PathPlan) {
            val updated = plan.copy(updatedAt = System.currentTimeMillis())
            pathUi = pathUi.copy(plans = pathUi.plans.map { if (it.slot == plan.slot) updated else it })
            val app = applicationContext
            worker.execute { runCatching { WellbeingStore(app).use { it.savePath(updated) } } }
        }

        override fun startAdding(slot: Int) {
            pathUi = pathUi.copy(
                adding = if (pathUi.adding == slot) null else slot,
                actionText = "",
                choices = PathModel.experimentChoices(LocalDateTime.now(CAMPUS_ZONE)),
            )
        }

        override fun actionText(text: String) {
            pathUi = pathUi.copy(actionText = text)
        }

        override fun saveExperiment(dueAt: Long) {
            val slot = pathUi.adding ?: return
            val action = pathUi.actionText.trim()
            if (action.isEmpty()) {
                toast(WellbeingCopy.PATH_EXPERIMENT_HINT)
                return
            }
            pathUi = pathUi.copy(adding = null, actionText = "")
            saveExperimentTask(PathModel.experimentTask(action, dueAt, System.currentTimeMillis()), slot)
        }

        override fun pickExperimentDate() {
            if (pathUi.actionText.isBlank()) {
                toast(WellbeingCopy.PATH_EXPERIMENT_HINT)
                return
            }
            pickDateTime(19) { saveExperiment(it) }
        }

        override fun addActivity(event: CampusEvent) {
            val names = pathUi.plans.map { p -> "第 ${p.slot} 条：" + p.title.ifBlank { PathModel.prompts[p.slot - 1] } } + "不归到哪一条"
            AlertDialog.Builder(this@WellbeingActivity)
                .setTitle("归到哪一条路？")
                .setItems(names.toTypedArray()) { _, n ->
                    saveExperimentTask(PathModel.activityTask(event, System.currentTimeMillis()), pathUi.plans.getOrNull(n)?.slot)
                }
                .setNegativeButton("取消", null)
                .show()
        }

        override fun addKeyDate(name: String) {
            pickDateTime(9) { dueAt -> saveExperimentTask(PathModel.keyDateTask(name, dueAt, System.currentTimeMillis()), null) }
        }

        override fun back() = finish()

        override fun help() = open(WellbeingPage.HELP)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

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
        private const val EXTRA_TASK_ID = "task_id"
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

        /** 先做一小步 for the task [taskId], from MainActivity's task detail. */
        @JvmStatic
        fun firstStepIntent(context: Context, taskId: String): Intent = intent(context, WellbeingPage.FIRST_STEP).putExtra(EXTRA_TASK_ID, taskId)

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
