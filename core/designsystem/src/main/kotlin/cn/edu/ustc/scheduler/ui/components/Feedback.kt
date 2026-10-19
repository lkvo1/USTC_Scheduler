package cn.edu.ustc.scheduler.ui.components

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Short confirmations ("已保存", "没能删除，请重试") shown as a Material snackbar by whichever
 * [FeedbackHost] is on screen, in place of toasts. Safe to call from any thread and from Java.
 */
object Feedback {
    data class Message(val id: Long, val text: String)

    private val ids = AtomicLong()
    private val current = MutableStateFlow<Message?>(null)
    val messages: StateFlow<Message?> get() = current

    @JvmStatic
    fun show(text: String) {
        current.value = Message(ids.incrementAndGet(), text)
    }

    /** Clears [id] once a host has shown it; a host torn down mid-show leaves it for the next one. */
    internal fun shown(id: Long) {
        current.compareAndSet(current.value?.takeIf { it.id == id }, null)
    }
}

/** Shows [Feedback] messages one at a time in the inverse-surface snackbar. */
@Composable
fun FeedbackHost(modifier: Modifier = Modifier) {
    val state = remember { SnackbarHostState() }
    val message by Feedback.messages.collectAsState()
    LaunchedEffect(message?.id) {
        val shown = message ?: return@LaunchedEffect
        state.showSnackbar(shown.text)
        Feedback.shown(shown.id)
    }
    SnackbarHost(state, modifier) { data ->
        Snackbar { Text(data.visuals.message, style = UstcTheme.typography.bodyMedium) }
    }
}
