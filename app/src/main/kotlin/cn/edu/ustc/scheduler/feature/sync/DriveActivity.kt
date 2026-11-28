package cn.edu.ustc.scheduler.feature.sync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.R
import cn.edu.ustc.scheduler.ui.components.ShellTopBar
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DriveActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            UstcTheme {
                val p = DriveSync.prefs(this)
                var user by remember { mutableStateOf(p.getString("user", "").orEmpty()) }
                var library by remember { mutableStateOf(p.getString("library", "蜗壳日程").orEmpty()) }
                var password by remember { mutableStateOf("") }
                var message by remember { mutableStateOf(p.getString("message", "尚未启用").orEmpty()) }
                var busy by remember { mutableStateOf(false) }
                var enabled by remember { mutableStateOf(p.getBoolean("enabled", false)) }
                var last by remember { mutableLongStateOf(p.getLong("last", 0)) }
                DisposableEffect(p) {
                    val listener =
                        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key
                            ->
                            when (key) {
                                "last" -> last = p.getLong("last", 0)
                                "message" -> message = p.getString("message", "").orEmpty()
                                "enabled" -> enabled = p.getBoolean("enabled", false)
                            }
                        }
                    p.registerOnSharedPreferenceChangeListener(listener)
                    onDispose { p.unregisterOnSharedPreferenceChangeListener(listener) }
                }
                var help by rememberSaveable { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                fun act(work: () -> Unit) {
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching(work) }
                        message =
                            result.exceptionOrNull()?.message
                                ?: p.getString("message", "").orEmpty()
                        enabled = p.getBoolean("enabled", false)
                        busy = false
                        if (result.isSuccess) password = ""
                    }
                }
                Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    ShellTopBar("跨设备同步", onBack = ::finish, underStatusBar = false) {
                        IconButton(
                            onClick = { help = true },
                            modifier = Modifier.semantics { contentDescription = "云盘填写指引" },
                        ) {
                            Text("?", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    if (help)
                        AlertDialog(
                            onDismissRequest = { help = false },
                            title = { Text("云盘填写指引") },
                            text = {
                                Column(
                                    Modifier.verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        "在科大云盘的「我的资料库」中新建个人资料库，例如「蜗壳日程」。把它的完整名称填到两端的「个人资料库名称」。再到云盘「设置 → WebDAV 账户」查看下图。"
                                    )
                                    Image(
                                        painterResource(R.drawable.cloud_drive_guide),
                                        "WebDAV 访问页面，① 标出用户名，② 标出密码",
                                        Modifier.fillMaxWidth().aspectRatio(1.67f),
                                    )
                                    Text("① WebDAV 账号　复制「用户名」一行的完整内容，包括 @ 后面的部分。")
                                    Text(
                                        "② WebDAV 专用密码　填写你为 WebDAV 设置的密码。「已设置」表示密码已经生效。忘记时可点「重置密码」，并更新所有使用它的设备。"
                                    )
                                    Text("应用已内置 WebDAV 地址。两端填好后分别点「启用同步」。")
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { help = false }) { Text("知道了") }
                            },
                        )
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("两端使用同一个科大云盘个人资料库。同步日程、完成状态、重复规则、订阅和课程缓存。附件留在下载设备。")
                        OutlinedTextField(
                            library,
                            { library = it },
                            label = { Text("个人资料库名称") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            user,
                            { user = it },
                            label = { Text("WebDAV 账号") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            password,
                            { password = it },
                            label = { Text("WebDAV 专用密码") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        Button(
                            onClick = {
                                act {
                                    DriveSync.configure(
                                        applicationContext,
                                        user.trim(),
                                        library.trim(),
                                        password,
                                    )
                                }
                            },
                            enabled = !busy && user.isNotBlank() && library.isNotBlank(),
                        ) {
                            Text(if (enabled) "保存连接" else "启用同步")
                        }
                        if (enabled)
                            Row {
                                TextButton(
                                    onClick = { act { DriveSync.sync(applicationContext) } },
                                    enabled = !busy,
                                ) {
                                    Text("立即同步")
                                }
                                TextButton(
                                    onClick = { act { DriveSync.pause(applicationContext) } },
                                    enabled = !busy,
                                ) {
                                    Text("暂停")
                                }
                            }
                        Text(if (busy) "正在连接科大云盘…" else message)
                        if (last > 0)
                            Text(
                                "上次成功 " +
                                    java.text.DateFormat.getDateTimeInstance()
                                        .format(java.util.Date(last)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                    }
                }
            }
        }
    }
}
