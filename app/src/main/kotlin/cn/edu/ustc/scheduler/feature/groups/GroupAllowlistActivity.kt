package cn.edu.ustc.scheduler.feature.groups

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.EmptyState
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.LargeTitleScaffold
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings page where the user picks which QQ/WeChat chats feed task extraction. */
class GroupAllowlistActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = GroupAllowlistStore(this)
        setContent {
            UstcTheme {
                var state by remember { mutableStateOf(GroupAllowlistState.load(store)) }
                GroupAllowlistScreen(
                    state = state,
                    onBack = ::finish,
                    onModeChange = { selectedOnly ->
                        store.mode = if (selectedOnly) CollectMode.SELECTED else CollectMode.ALL
                        state = GroupAllowlistState.load(store)
                    },
                    onToggle = { key, allowed ->
                        store.setAllowed(key, allowed)
                        state = GroupAllowlistState.load(store)
                    },
                    onClearRecent = {
                        store.clearRecent()
                        state = GroupAllowlistState.load(store)
                    },
                )
            }
        }
    }
}

data class GroupAllowlistState(
    val mode: CollectMode,
    val allowed: Set<GroupKey>,
    val recent: List<SeenGroup>,
) {
    companion object {
        fun load(store: GroupAllowlistStore) = GroupAllowlistState(store.mode, store.allowed(), store.recent())
    }
}

@Composable
fun GroupAllowlistScreen(
    state: GroupAllowlistState,
    onBack: () -> Unit,
    onModeChange: (Boolean) -> Unit,
    onToggle: (GroupKey, Boolean) -> Unit,
    onClearRecent: () -> Unit,
) {
    val selectedOnly = state.mode == CollectMode.SELECTED
    val byApp = state.recent.groupBy { it.key.packageName }.toSortedMap(compareBy { appOrder(it) })
    LargeTitleScaffold(title = "选择要收集的群", onBack = onBack, backLabel = "设置") {
        item(key = "mode") {
            GroupedSection(
                footer = if (selectedOnly) {
                    "只有下方勾选的群会被提取任务。没有群名的通知（如部分私聊）不会导入。"
                } else {
                    "所有 QQ、微信群里带任务语义的通知都会被提取。打开后可以只保留需要的群。"
                },
                rows = listOf(
                    {
                        ToggleRow(
                            title = "只收集勾选的群",
                            checked = selectedOnly,
                            onCheckedChange = onModeChange,
                        )
                    },
                ),
            )
        }
        if (state.recent.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    title = "还没有收到群通知",
                    message = "开启通知读取后，收到通知的群会出现在这里。只记录群名和时间，不保存消息内容。",
                )
            }
        } else {
            byApp.forEach { (packageName, groups) ->
                item(key = "app-$packageName") {
                    GroupedSection(
                        header = appLabel(packageName),
                        rows = groups.map { group ->
                            {
                                ToggleRow(
                                    title = group.key.title,
                                    subtitle = "最近 " + formatTime(group.lastSeenAt),
                                    checked = group.key in state.allowed,
                                    enabled = selectedOnly,
                                    onCheckedChange = { onToggle(group.key, it) },
                                )
                            }
                        },
                    )
                }
            }
            item(key = "clear") {
                GroupedSection(
                    footer = "清空后，已勾选的群仍然生效，再次收到通知时会重新出现。",
                    rows = listOf({ ActionRow(title = "清空最近出现的群", onClick = onClearRecent, destructive = true) }),
                )
            }
        }
    }
}

private fun appOrder(packageName: String): Int = when (packageName) {
    "com.tencent.mobileqq" -> 0
    "com.tencent.mm" -> 1
    else -> 2
}

private fun appLabel(packageName: String): String = when (packageName) {
    "com.tencent.mobileqq" -> "QQ"
    "com.tencent.mm" -> "微信"
    "cn.edu.ustc.scheduler.fixture" -> "调试通知（模拟消息）"
    else -> packageName
}

private fun formatTime(at: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(at))

@Preview(showBackground = true)
@Composable
private fun GroupAllowlistPreview() {
    val qq = GroupKey("com.tencent.mobileqq", "数据结构2026秋")
    UstcTheme {
        GroupAllowlistScreen(
            state = GroupAllowlistState(
                mode = CollectMode.SELECTED,
                allowed = setOf(qq),
                recent = listOf(
                    SeenGroup(qq, 1_791_525_000_000),
                    SeenGroup(GroupKey("com.tencent.mobileqq", "社团闲聊"), 1_791_520_000_000),
                    SeenGroup(GroupKey("com.tencent.mm", "课题组"), 1_791_510_000_000),
                ),
            ),
            onBack = {},
            onModeChange = {},
            onToggle = { _, _ -> },
            onClearRecent = {},
        )
    }
}
