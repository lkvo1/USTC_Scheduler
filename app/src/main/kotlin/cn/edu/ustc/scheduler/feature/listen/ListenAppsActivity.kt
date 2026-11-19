package cn.edu.ustc.scheduler.feature.listen

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import cn.edu.ustc.scheduler.ui.components.EmptyState
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.util.concurrent.Executors
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge

/** Separators start at the app name: row padding, icon and the gap after it. */
private val ICON_ROW_INSET = 16.dp + 32.dp + 12.dp

/** Settings page: pick which installed apps' notifications are read for tasks. */
class ListenAppsActivity : ComponentActivity() {
    private class Row(val entry: AppEntry, val icon: ImageBitmap?)

    private val worker = Executors.newSingleThreadExecutor()
    private var rows by mutableStateOf<List<Row>?>(null)
    private var selected by mutableStateOf(emptySet<String>())
    private var query by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        selected = ListenApps.packages(this)
        worker.execute {
            val size = (40 * resources.displayMetrics.density).toInt()
            val loaded = ListenApps.installedApps(this).map { entry ->
                val icon = runCatching { packageManager.getApplicationIcon(entry.packageName).toBitmap(size, size).asImageBitmap() }.getOrNull()
                Row(entry, icon)
            }
            runOnUiThread { rows = loaded }
        }
        setContent { UstcTheme { Screen() } }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun toggle(packageName: String, on: Boolean) {
        ListenApps.setListened(this, packageName, on)
        selected = ListenApps.packages(this)
    }

    @Composable
    private fun Screen() {
        val all = rows
        SubpageScaffold(title = "监听的应用", onBack = ::finish) {
            item(key = "intro") {
                GroupedSection(
                    footer = "蜗壳只读取这里打开的应用发出的系统通知，按“任务与图片识别”中的设置判断是否为任务。" +
                        "新加的应用如果开着“只收集勾选的群”，还要到“选择要收集的群”里勾选它的会话。",
                    rows = listOf({
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("搜索应用") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                    }),
                )
            }
            if (all == null) {
                item(key = "loading") { EmptyState(title = "正在读取已安装的应用", message = "") }
                return@SubpageScaffold
            }
            val filtered = all.filter { query.isBlank() || it.entry.label.contains(query.trim(), true) || it.entry.packageName.contains(query.trim(), true) }
            val on = filtered.filter { it.entry.packageName in selected }
            val off = filtered.filter { it.entry.packageName !in selected }
            // Selected packages that are no longer installed can still be switched off.
            val missing = selected.filter { pkg -> all.none { it.entry.packageName == pkg } && (query.isBlank() || pkg.contains(query.trim(), true)) }
            item(key = "on") {
                GroupedSection(
                    header = "正在监听（${on.size + missing.size}）",
                    dividerInset = ICON_ROW_INSET,
                    rows = (on.map { row -> @Composable { AppRow(row, true) } } +
                        missing.map { pkg -> @Composable { AppRow(Row(AppEntry(pkg, "$pkg（未安装）"), null), true) } })
                        .ifEmpty { listOf(@Composable { Text("还没有选择应用", style = UstcTheme.typography.bodyMedium, color = UstcTheme.colors.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }) },
                )
            }
            item(key = "off") {
                GroupedSection(
                    header = "其他应用（${off.size}）",
                    dividerInset = ICON_ROW_INSET,
                    rows = off.map { row -> @Composable { AppRow(row, false) } },
                )
            }
        }
    }

    @Composable
    private fun AppRow(row: Row, checked: Boolean) {
        val colors = UstcTheme.colors
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = UstcDimens.rowMinHeight)
                .toggleable(value = checked, role = Role.Switch, onValueChange = { toggle(row.entry.packageName, it) })
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row.icon != null) Image(row.icon, contentDescription = null, modifier = Modifier.size(32.dp)) else Spacer(Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.entry.label, style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
                Text(row.entry.packageName, style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}
