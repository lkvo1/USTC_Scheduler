package cn.edu.ustc.scheduler.feature.update

import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.edu.ustc.scheduler.BuildConfig
import cn.edu.ustc.scheduler.update.ApkFile
import cn.edu.ustc.scheduler.update.ForceReason
import cn.edu.ustc.scheduler.update.ReleaseNotes
import cn.edu.ustc.scheduler.update.UpdateManifest
import cn.edu.ustc.scheduler.update.UpdateOffer
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Shows [AppUpdater.ui] over an activity in its own dialog window, so MainActivity rebuilding its
 * content view does not touch it. Also opens the installer's confirmation screen when one arrives.
 */
internal object UpdateDialogHost {
    fun bind(activity: ComponentActivity) {
        var dialog: ComponentDialog? = null
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppUpdater.ui.collect { ui ->
                    val step = ui?.step
                    if (step is UpdateStep.Installing && step.confirm != null) {
                        AppUpdater.confirmationOpened()
                        runCatching { activity.startActivity(step.confirm) }
                    }
                    if (ui != null && ui.visible) {
                        val shown = dialog ?: create(activity).also { dialog = it }
                        // A mandatory update cannot be backed out of; "退出应用" closes the app instead.
                        shown.setCancelable(!ui.offer.forced)
                        if (!shown.isShowing) shown.show()
                    } else {
                        dialog?.dismiss()
                        dialog = null
                    }
                }
            }
        }
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                dialog?.dismiss()
                dialog = null
            }
        })
    }

    private fun create(activity: ComponentActivity): ComponentDialog =
        ComponentDialog(activity, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
            setCanceledOnTouchOutside(false)
            setOnCancelListener { AppUpdater.later() }
            setContentView(ComposeView(activity).apply {
                setContent {
                    UstcTheme {
                        val ui by AppUpdater.ui.collectAsState()
                        ui?.let { UpdateCard(it, BuildConfig.VERSION_NAME, actions(activity)) }
                    }
                }
            })
            window?.setBackgroundDrawable(AndroidColor.TRANSPARENT.toDrawable())
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

    private fun actions(activity: ComponentActivity) = object : UpdateActions {
        override fun download() = AppUpdater.download(activity)
        override fun install() = AppUpdater.install(activity)
        override fun retry() = AppUpdater.retry(activity)
        override fun later() = AppUpdater.later()
        override fun skip() = AppUpdater.skip(activity)
        override fun quit() = activity.finishAffinity()
    }
}

internal interface UpdateActions {
    fun download()
    fun install()
    fun retry()
    fun later()
    fun skip()
    fun quit()
}

@Composable
internal fun UpdateCard(ui: UpdateUi, installedName: String, actions: UpdateActions) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    val offer = ui.offer
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(UstcDimens.cardCorner))
                // A floating window: the elevated surface, as for every other dialog.
                .background(colors.surfaceHigh)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    (if (offer.forced) "需要更新到 " else "发现新版本 ") + offer.versionName,
                    style = type.titleLarge, color = colors.onSurface,
                )
                Text("当前 $installedName · 安装包 ${size(offer.manifest.apk.size)}", style = type.bodySmall, color = colors.onSurfaceVariant)
            }
            offer.force?.let { reason ->
                Text(
                    when (reason) {
                        ForceReason.SECURITY -> "这是安全更新，修复了可能影响账号或数据安全的问题，更新后才能继续使用。"
                        ForceReason.MAJOR -> "这是大版本更新，旧版本不再维护，更新后才能继续使用。"
                    },
                    style = type.bodySmall, color = colors.urgent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(UstcDimens.cardCorner))
                        .background(colors.urgent.copy(alpha = 0.1f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            ReleaseNotesList(offer.pending)
            StepArea(ui, actions)
        }
    }
}

@Composable
private fun ReleaseNotesList(releases: List<ReleaseNotes>) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    if (releases.isEmpty()) return
    Column(
        Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (release in releases) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(release.versionName, style = type.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                    if (release.date.isNotBlank()) Text(release.date, style = type.bodySmall, color = colors.onSurfaceVariant)
                    if (release.security) Tag("安全更新", colors.urgent)
                    if (release.major) Tag("大版本", colors.primary)
                }
                for (note in release.notes) {
                    Row {
                        Text("•  ", style = type.bodyMedium, color = colors.onSurfaceVariant)
                        Text(note, style = type.bodyMedium, color = colors.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text, style = UstcTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
private fun StepArea(ui: UpdateUi, actions: UpdateActions) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    val forced = ui.offer.forced
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val step = ui.step) {
            UpdateStep.Prompt -> {
                PillButton("立即更新", actions::download, Modifier.fillMaxWidth())
                Decline(forced, actions, skip = true)
            }
            is UpdateStep.Downloading -> {
                LinearProgressIndicator(
                    progress = { if (step.total > 0) step.read.toFloat() / step.total else 0f },
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.primary,
                    trackColor = colors.hairline,
                )
                Text("正在下载 ${size(step.read)} / ${size(step.total)}", style = type.bodySmall, color = colors.onSurfaceVariant)
                Decline(forced, actions, later = "取消下载")
            }
            is UpdateStep.Ready -> {
                val hint = when {
                    step.needsPermission -> "需要允许“蜗壳日程”安装应用：点“去开启”，打开开关后返回这里继续。"
                    else -> step.note
                }
                hint?.let { Text(it, style = type.bodySmall, color = colors.onSurfaceVariant) }
                PillButton(if (step.needsPermission) "去开启" else "安装", actions::install, Modifier.fillMaxWidth())
                Decline(forced, actions)
            }
            is UpdateStep.Installing -> {
                Text("请在系统安装界面确认。安装完成后重新打开蜗壳日程即可。", style = type.bodySmall, color = colors.onSurfaceVariant)
                PillButton("重新打开安装界面", actions::install, Modifier.fillMaxWidth(), primary = false)
                Decline(forced, actions)
            }
            is UpdateStep.Failed -> {
                Text(step.message, style = type.bodySmall, color = colors.urgent)
                PillButton("重试", actions::retry, Modifier.fillMaxWidth())
                Decline(forced, actions)
            }
        }
    }
}

/** An optional update offers 以后再说 (and 跳过此版本 before downloading); a mandatory one only 退出应用. */
@Composable
private fun Decline(forced: Boolean, actions: UpdateActions, later: String = "以后再说", skip: Boolean = false) {
    val colors = UstcTheme.colors
    if (forced) {
        TextAction("退出应用", actions::quit, colors.onSurfaceVariant)
    } else {
        Row(Modifier.fillMaxWidth()) {
            if (skip) TextAction("跳过此版本", actions::skip, colors.onSurfaceVariant, Modifier.weight(1f))
            TextAction(later, actions::later, colors.primary, Modifier.weight(1f))
        }
    }
}

@Composable
private fun TextAction(text: String, onClick: () -> Unit, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, style = UstcTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = color, textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(UstcDimens.cardCorner))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
    )
}

private fun size(bytes: Long): String = String.format(Locale.CHINA, "%.1f MB", bytes / 1_048_576.0)

private object PreviewUpdateActions : UpdateActions {
    override fun download() {}
    override fun install() {}
    override fun retry() {}
    override fun later() {}
    override fun skip() {}
    override fun quit() {}
}

private fun previewOffer(force: ForceReason?): UpdateOffer {
    val releases = listOf(
        ReleaseNotes(12, "0.7.0", "2026-11-01", listOf("日程页新增周视图", "修复深色模式下分段控件看不清的问题"), security = force == ForceReason.SECURITY),
        ReleaseNotes(11, "0.6.0", "2026-10-13", listOf("打开应用时自动检查更新")),
    )
    val manifest = UpdateManifest("cn.edu.ustc.scheduler", 12, "0.7.0", ApkFile("apk/a.apk", 10_896_835, "0".repeat(64)), releases)
    return UpdateOffer(manifest, releases, force)
}

@Preview(name = "Update · optional", showBackground = true)
@Composable
private fun UpdateOptionalPreview() {
    UstcTheme(darkTheme = false) { UpdateCard(UpdateUi(previewOffer(null), UpdateStep.Prompt, true), "0.5.0", PreviewUpdateActions) }
}

@Preview(name = "Update · security, downloading · dark", showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun UpdateForcedPreview() {
    UstcTheme(darkTheme = true) {
        UpdateCard(UpdateUi(previewOffer(ForceReason.SECURITY), UpdateStep.Downloading(3_500_000, 10_896_835), true), "0.6.0", PreviewUpdateActions)
    }
}
