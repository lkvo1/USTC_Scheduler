package cn.edu.ustc.scheduler.feature.task

import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import cn.edu.ustc.scheduler.ui.components.ShellTopBar
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.launch

/**
 * Whether MainActivity's window is at least Material's medium width (the navigation rail's
 * breakpoint): forms then float as a dialog instead of filling the screen, and the hour grid widens.
 * Provided by the dialog host from the activity window, since a dialog's own window is measured late.
 */
internal val LocalWideWindow = staticCompositionLocalOf { false }

/**
 * A form that needs the user's full attention: Material's full-screen dialog on phones (a moss
 * top bar with close, the title and the [confirm] action, the form on the ground below), and a
 * centered 28dp dialog from 600dp, with "取消" and [confirm] under the form. Without [confirm] the
 * form carries its own buttons. [onBack] puts a back arrow in place of close, and the Back key
 * then goes back a step instead of closing.
 */
@Composable
internal fun FormDialog(
    title: String,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)? = null,
    confirm: String? = null,
    onConfirm: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onBack ?: onDismiss,
        // Edge to edge, so the full-screen form paints its moss under the status bar itself. A tap
        // beside the tablet card does nothing: a stray touch should not throw away what was typed.
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        val wide = LocalWideWindow.current
        DialogBars(lightNavigation = !wide && !UstcTheme.colors.isDark)
        if (wide) FormCard(title, onDismiss, confirm, onConfirm, content) else FullScreenForm(title, onDismiss, onBack, confirm, onConfirm, content)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FullScreenForm(
    title: String,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)?,
    confirm: String?,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    Column(Modifier.fillMaxSize().background(colors.background).semantics { testTagsAsResourceId = true }) {
        ShellTopBar(title = title, onBack = onBack ?: onDismiss, close = onBack == null) {
            if (confirm != null) {
                TextButton(onClick = onConfirm, colors = ButtonDefaults.textButtonColors(contentColor = colors.onShell)) {
                    Text(confirm, style = UstcTheme.typography.labelLarge)
                }
            }
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = UstcDimens.pageGutter, end = UstcDimens.pageGutter, top = 16.dp, bottom = 24.dp),
            content = content,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FormCard(
    title: String,
    onDismiss: () -> Unit,
    confirm: String?,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = UstcTheme.colors
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceHigh,
            contentColor = colors.onSurface,
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
        ) {
            Column(Modifier.semantics { testTagsAsResourceId = true }) {
                Text(
                    title,
                    style = UstcTheme.typography.headlineSmall,
                    color = colors.onSurface,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 16.dp).semantics { heading() },
                )
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                    content = content,
                )
                if (confirm != null) {
                    Row(Modifier.align(Alignment.End).padding(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)) {
                        TextButton(onClick = onDismiss) { Text("取消", style = UstcTheme.typography.labelLarge) }
                        TextButton(onClick = onConfirm) { Text(confirm, style = UstcTheme.typography.labelLarge) }
                    }
                } else {
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

/**
 * A Material bottom sheet on the raised surface, for things that need no interruption: details,
 * choices, the plan. [content] gets `close`, which slides the sheet away and then runs its action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.(close: (then: () -> Unit) -> Unit) -> Unit) {
    val colors = UstcTheme.colors
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: (() -> Unit) -> Unit = { then ->
        scope.launch { state.hide() }.invokeOnCompletion { cause ->
            if (cause == null) {
                onDismiss()
                then()
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = colors.surfaceHigh, contentColor = colors.onSurface) {
        DialogBars(lightNavigation = !colors.isDark)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { content(close) }
    }
}

/** A decision that must interrupt, such as deleting: Material's alert dialog, the [action] in urgent red. */
@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    action: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String = "取消",
    extra: Pair<String, () -> Unit>? = null,
) {
    val colors = UstcTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Row {
                extra?.let { (label, run) -> TextButton(onClick = run) { Text(label, style = UstcTheme.typography.labelLarge) } }
                TextButton(onClick = onConfirm) { Text(action, style = UstcTheme.typography.labelLarge, color = colors.urgent) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss, style = UstcTheme.typography.labelLarge) } },
        title = { Text(title) },
        text = { Text(message) },
        containerColor = colors.surfaceHigh,
        titleContentColor = colors.onSurface,
        textContentColor = colors.onSurfaceVariant,
    )
}

/**
 * The dialog windows draw under the system bars: the bars stay transparent, their icons light over
 * the moss bar or the dimmed page, and dark over a light sheet or form ([lightNavigation]).
 */
@Composable
private fun DialogBars(lightNavigation: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.navigationBarColor = AndroidColor.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = lightNavigation
        }
    }
}

/** A sheet's heading, with an optional line under it. */
@Composable
internal fun SheetTitle(text: String, supporting: String? = null, supportingColor: androidx.compose.ui.graphics.Color = UstcTheme.colors.onSurfaceVariant) {
    Text(
        text,
        style = UstcTheme.typography.titleLarge,
        color = UstcTheme.colors.onSurface,
        modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
    )
    if (supporting != null) {
        Text(supporting, style = UstcTheme.typography.bodyMedium, color = supportingColor, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp))
    }
}

/** One choice in a sheet, as the add sheet draws them: the text alone, so the node reads as the label. */
@Composable
internal fun SheetAction(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = UstcTheme.typography.bodyLarge,
        color = UstcTheme.colors.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp),
    )
}

/** A group heading inside a form, in the brand green like the settings groups. */
@Composable
internal fun FormLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = UstcTheme.typography.titleSmall,
        color = UstcTheme.colors.primary,
        modifier = modifier.semantics { heading() },
    )
}

/**
 * A field that opens a picker: the outlined text field's 8dp shape and control-outline edge, 56dp
 * tall. [description] is what TalkBack reads instead of the bare value.
 */
@Composable
internal fun PickerField(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    style: TextStyle = UstcTheme.typography.bodyLarge,
) {
    val colors = UstcTheme.colors
    val shape = RoundedCornerShape(UstcDimens.fieldCorner)
    Box(
        modifier
            .heightIn(min = UstcDimens.rowMinHeight)
            .clip(shape)
            .border(UstcDimens.hairline, colors.outline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = style, color = colors.onSurface)
    }
}
