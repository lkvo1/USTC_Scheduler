package cn.edu.ustc.scheduler.feature.task

import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.R
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.feature.recurring.RecurringRule
import cn.edu.ustc.scheduler.feature.recurring.Term
import cn.edu.ustc.scheduler.feature.shell.ShellEmbed
import cn.edu.ustc.scheduler.feature.wellbeing.RescheduleChoice
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.util.function.Consumer
import java.util.function.IntConsumer

/** What the task form saves; MainActivity copies it onto the task and stores it on its worker thread. */
class TaskEdit(@JvmField val title: String, @JvmField val notes: String, @JvmField val dueAt: Long, @JvmField val priority: Int)

/**
 * The text analysis result: the tasks to preview, which of them the schedule already
 * has ([existing], the same task at the same time; saving skips those), or why there are none.
 */
class ExtractOutcome private constructor(val tasks: List<Task>, val existing: List<Boolean>, val problem: String?, val note: String?) {
    companion object {
        @JvmStatic fun found(tasks: List<Task>, existing: List<Boolean>, note: String?) = ExtractOutcome(tasks, existing, null, note)
        @JvmStatic fun none(problem: String) = ExtractOutcome(emptyList(), emptyList(), problem, null)
    }
}

/** Judges pasted text off the main thread and calls [done] back on it. */
fun interface Extractor {
    fun extract(text: String, done: Consumer<ExtractOutcome>)
}

/** Saves the previewed [tasks] together with the [text] they came from. */
fun interface ExtractSave {
    fun save(text: String, tasks: List<@JvmSuppressWildcards Task>)
}

/** The task detail sheet's actions; each runs after the sheet has closed. */
interface DetailActions {
    fun edit()
    fun delete()
    /** "先做一小步", only offered for tasks not done yet. */
    fun firstStep()
}

/** What to do with a task past its deadline (docs/modules/wellbeing.md). */
interface OverdueActions {
    fun reschedule(choice: RescheduleChoice)
    /** "改到别的时间…": the task form. */
    fun pickTime()
    fun submitted()
    fun drop()
    fun details()
}

/**
 * The dialogs and sheets MainActivity opens over its pages: the task form, repeating tasks, details,
 * delete confirmation, the past-deadline choices, text extraction, the daily plan and the plan times.
 * One shows at a time; opening another replaces it, as the old dialogs closed before the next.
 *
 * They are composed in [host], a view MainActivity creates once and keeps outside the page it
 * rebuilds on every task change, so a half-filled form keeps its text and cursor through a rebuild.
 * The device UI checks find them by their texts, the "task_title" / "extract_text" / "repeat_text"
 * field tags and the due fields' descriptions ("截止日期：…", "截止时间：…"); keep those.
 */
class TaskDialogs {
    internal sealed class Shown(val id: Long)
    internal class Edit(id: Long, val task: Task, val onSave: Consumer<TaskEdit>) : Shown(id)
    internal class Detail(id: Long, val task: Task, val actions: DetailActions) : Shown(id)
    internal class Delete(id: Long, val offerComplete: Boolean, val repeating: Boolean, val onDelete: Runnable, val onComplete: Runnable) : Shown(id)
    internal class Confirm(id: Long, val title: String, val message: String, val action: String, val onConfirm: Runnable) : Shown(id)
    internal class Overdue(id: Long, val task: Task, val actions: OverdueActions) : Shown(id)
    internal class Record(
        id: Long, val initial: String, val source: String, val term: Term?, val extractor: Extractor,
        val onImport: ExtractSave, val onSave: Consumer<TaskEdit>, val onRepeat: Consumer<RecurringRule>,
    ) : Shown(id)
    internal class Plan(id: Long, val title: String, val summary: String, val checkIn: Runnable?) : Shown(id)
    internal class Hour(id: Long, val evening: Boolean, val current: Int, val onChoose: IntConsumer) : Shown(id)

    internal var shown by mutableStateOf<Shown?>(null)
        private set
    private var ids = 0L

    fun edit(task: Task, onSave: Consumer<TaskEdit>) = open(Edit(++ids, task, onSave))

    fun record(
        initial: String, source: String, term: Term?, extractor: Extractor, onImport: ExtractSave,
        onSave: Consumer<TaskEdit>, onRepeat: Consumer<RecurringRule>,
    ) = open(Record(++ids, initial, source, term, extractor, onImport, onSave, onRepeat))

    fun saveRecordState(state: Bundle) {
        val record = shown as? Record ?: return
        state.putLong("record_id", record.id)
        state.putString("record_initial", record.initial)
        state.putString("record_source", record.source)
    }

    fun restoreRecord(state: Bundle, reopen: java.util.function.BiConsumer<String, String>) {
        val source = state.getString("record_source") ?: return
        // The Compose saveable fields are keyed by the request ID.
        ids = state.getLong("record_id") - 1
        reopen.accept(state.getString("record_initial").orEmpty(), source)
    }

    fun detail(task: Task, actions: DetailActions) = open(Detail(++ids, task, actions))

    /**
     * "删除这项日程？"; with [offerComplete] (a BB assignment) it also offers 标为完成. For one occurrence
     * of a [repeating] task it says that only this one goes.
     */
    fun confirmDelete(offerComplete: Boolean, repeating: Boolean, onDelete: Runnable, onComplete: Runnable) =
        open(Delete(++ids, offerComplete, repeating, onDelete, onComplete))

    /** A destructive confirmation, such as clearing the demo tasks. */
    fun confirm(title: String, message: String, action: String, onConfirm: Runnable) =
        open(Confirm(++ids, title, message, action, onConfirm))

    fun overdue(task: Task, actions: OverdueActions) = open(Overdue(++ids, task, actions))

    /** The morning plan or evening review; [checkIn] adds "记一下今天". */
    fun plan(title: String, summary: String, checkIn: Runnable?) = open(Plan(++ids, title, summary, checkIn))

    /** The hour of the morning plan or evening review notice. */
    fun chooseHour(evening: Boolean, current: Int, onChoose: IntConsumer) = open(Hour(++ids, evening, current, onChoose))

    private fun open(dialog: Shown) {
        shown = dialog
    }

    /** Closes [dialog] unless another one has already replaced it. */
    internal fun close(dialog: Shown) {
        if (shown === dialog) shown = null
    }

    companion object {
        /** A zero-size view whose composition owns the dialog windows; add it once, beside the page. */
        @JvmStatic
        fun host(activity: ComponentActivity, dialogs: TaskDialogs): View = ComposeView(activity).apply {
            id = R.id.task_dialog_host
            setContent { UstcTheme { TaskDialogHost(dialogs) } }
        }
    }
}

@Composable
private fun TaskDialogHost(dialogs: TaskDialogs) {
    val shown = dialogs.shown ?: return
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= ShellEmbed.RAIL_WIDTH_DP.dp
    CompositionLocalProvider(LocalWideWindow provides wide) {
        // A new request starts from a fresh form, even when it replaces one of the same kind.
        key(shown.id) {
            ShownDialog(shown, close = { dialogs.close(shown) })
        }
    }
}

@Composable
private fun ShownDialog(shown: TaskDialogs.Shown, close: () -> Unit) {
    when (shown) {
        is TaskDialogs.Edit -> FormWindow(onDismissRequest = close) {
            EditTaskForm(
                shown.task, rememberSaveable { mutableStateOf(shown.task.title.orEmpty()) },
                onSave = { close(); shown.onSave.accept(it) }, onDismiss = close,
            )
        }
        is TaskDialogs.Detail -> DetailSheet(shown.task, shown.actions, onDismiss = close)
        is TaskDialogs.Delete -> DeleteDialog(shown, onDismiss = close)
        is TaskDialogs.Confirm -> ConfirmDialog(
            title = shown.title, message = shown.message, action = shown.action,
            onConfirm = { close(); shown.onConfirm.run() }, onDismiss = close,
        )
        is TaskDialogs.Overdue -> OverdueSheet(shown.task, shown.actions, onDismiss = close)
        is TaskDialogs.Record -> RecordTaskDialog(shown, onDismiss = close)
        is TaskDialogs.Plan -> PlanSheet(shown.title, shown.summary, shown.checkIn, onDismiss = close)
        is TaskDialogs.Hour -> HourSheet(shown.evening, shown.current, onChoose = { close(); shown.onChoose.accept(it) }, onDismiss = close)
    }
}

@Composable
private fun DeleteDialog(shown: TaskDialogs.Delete, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = "删除这项日程？",
        // BB is the authority for its tasks: a deleted one returns on the next sync, so offer completing it instead.
        message = when {
            shown.offerComplete -> "这是 BB 上的作业，删除后下次同步还会加回来。不想再提醒可以标为完成。"
            shown.repeating -> "只删这一次，以后照常生成。要整个停掉，到“设置 → 重复任务”里停止。"
            else -> "同时移除蜗壳创建的日历事件和提醒。"
        },
        action = "删除",
        dismiss = "保留",
        onConfirm = { onDismiss(); shown.onDelete.run() },
        onDismiss = onDismiss,
        extra = if (shown.offerComplete) ("标为完成" to { onDismiss(); shown.onComplete.run() }) else null,
    )
}
