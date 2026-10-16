# 测试与真机检查手册

怎么跑本项目的各类测试，跑之前要准备什么，跑坏了怎么恢复。测试结果记在 [开发日志](../log/README.md)，验证状态汇总在 [验收状态](acceptance.md)。

把下文的 `SERIAL` 换成 `adb devices` 列出的设备序列号（也可以设环境变量 `ADB_SERIAL`）。

## 不需要手机的测试

```bash
./gradlew :core:rules:test           # RuleParser、DailyPlanner（193 条）、ChatAnalyzer（14 条）、LiveCloudThrottle（23 条）
./gradlew :app:testDebugUnitTest     # Kotlin 单元测试（群白名单策略等）
./gradlew :app:lintDebug
bash scripts/test-core.sh            # 不用 Gradle、只用 JDK 跑核心规则
bash scripts/test-chat.sh            # 聊天规则、模型地址校验、实时节流
python3 -m unittest discover -s tests/device -p 'test_*.py' -v   # 设备脚本自身的逻辑
```

纯规则代码在 `core/rules/src/main/java`，它们的测试在 `core/rules/src/test/java`。`ModelClientEndpointTest` 依赖 `android.jar`，仍在 `tests/chat/`。

两个 shell 脚本在 Linux、macOS 和 Windows 的 Git Bash 上都能跑。设置了 `JAVA_HOME` 时，它们用 `$JAVA_HOME/bin` 下的 `javac` 和 `java`，避免 PATH 上的两个工具来自不同版本的 JDK。

`test-chat.sh` 需要 API 35 的 `android.jar`，按 `local.properties`、SDK 环境变量、项目内 `.tools/android-sdk` 的顺序查找，也可以直接设 `ANDROID_JAR`。它不联网，也不用密钥。

单独跑聊天规则测试：

```bash
javac -encoding UTF-8 -d /tmp/ustc-chat-tests core/rules/src/main/java/cn/edu/ustc/scheduler/ChatAnalyzer.java core/rules/src/test/java/cn/edu/ustc/scheduler/ChatAnalyzerTest.java
java -cp /tmp/ustc-chat-tests cn.edu.ustc.scheduler.ChatAnalyzerTest
```

源码改动后要重跑相关测试，并把实际输出保存到 `artifacts/`。

### 在 Windows 上运行

- 仓库要放在纯英文路径下（例如 `D:\USTC_Scheduler`）。
- Python 脚本已经显式用 UTF-8 解码 adb 输出；中文 Windows 的默认编码是 GBK，自己写新脚本时也要传 `encoding='utf-8'`。终端里再设 `PYTHONIOENCODING=utf-8`，否则打印中文时可能报错。
- 在 Git Bash 里直接写 `adb shell ... /sdcard/...` 时，路径会被改写成 Windows 路径，命令前加 `MSYS_NO_PATHCONV=1`。
- 如果 Python 找不到 Git Bash 里的 adb，通知脚本加 `--adb D:/path/to/adb.exe`。
- `gradlew clean` 报无法删除 `build/intermediates/lint-cache` 时，先 `./gradlew --stop` 再重跑。

## 准备真机

1. 构建并安装 debug 版主应用和 fixture：

   ```bash
   ./gradlew :app:assembleDebug :fixture:assembleDebug
   adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
   adb -s SERIAL install -r fixture/build/outputs/apk/debug/fixture-debug.apk
   ```

2. 在主应用里打开通知读取、自动提取、日历权限，确保应用能发通知。Android 13 以上也要给 fixture 通知权限。
3. 手机解锁、亮屏。测试期间不要编辑任务，也不要复制别的内容（有的检查会临时用剪贴板）。

fixture（包名 `cn.edu.ustc.scheduler.fixture`）是独立的测试应用，能发合成通知、显示合成聊天页。只有 debug 版主应用接受它，来源会标成“调试通知（模拟消息）”。它不冒充 QQ 或微信。

所有检查只创建带“自动测试”或“调试通知（模拟消息）”来源的合成任务，结束时按本轮 UUID 定向清理，不会批量删除其他任务。

## 华为和鸿蒙设备

在 MatePad Pro（HarmonyOS 4.2，API 31）上验证过。和 P780 不同的地方：

1. 侧载应用的通知默认是关的。`adb -s SERIAL shell cmd appops set cn.edu.ustc.scheduler POST_NOTIFICATION allow`（fixture 同样）之后 `platform_status` 里 notifications 变成 true；也可以在应用信息的“通知管理”里打开“允许通知”。
2. 主应用和 fixture 都要在“设置 → 应用和服务 → 应用启动管理”里改成手动管理，并打开自启动、关联启动、后台活动。不改的话，应用进程不在时系统拒绝绑定通知监听（logcat：`Service starting has been prevented by iaware or trustsbase`），发给 fixture 的广播也会被丢掉，而 `am broadcast` 仍然返回 `result=0`。这个确认框截图截不到，要用 uiautomator 的节点树确认三个开关的状态。
3. 通知监听是否真的连上，看 `adb -s SERIAL shell dumpsys notification` 里 “Live notification listeners” 下有没有本应用，设置里“已授权”不代表已连接。重新连接：

   ```bash
   adb -s SERIAL shell cmd notification disallow_listener cn.edu.ustc.scheduler/cn.edu.ustc.scheduler.MessageListener
   adb -s SERIAL shell cmd notification allow_listener cn.edu.ustc.scheduler/cn.edu.ustc.scheduler.MessageListener
   ```

4. 平板是 2560×1600，`ui` 阶段在竖屏下通过；在 MatePad 上没有跑过横屏，小米平板横屏见下一节。
5. 从电脑安装（`adb install`）时，平板可能弹出“风险提示 · 继续安装”，不点的话安装报 `INSTALL_FAILED_ABORTED: User rejected permissions`。
6. 通知脚本的合成群（“自动测试课程群”“自动测试批量课程群”）在“只收集勾选的群”模式下会被挡掉，跑之前用 `allowlist_allow` 临时勾选，跑完 `allowlist_remove`。

## 小米和 HyperOS 设备

在 Xiaomi Pad 8（HyperOS 3.0，Android 16 / API 36）上验证过（2026-10-12）：

1. 开发者选项里要打开三项：USB 调试；USB 安装（`adb install` 要用，可能要求登录小米账号）；USB 调试（安全设置）（`ui` 阶段要模拟点击）。没开 USB 调试时，Windows 里平板只显示成 MTP 设备，`adb devices` 是空的。
2. 每次 `adb install` 平板上都会弹安装确认，不点会报 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`。主应用申请了通知读取和无障碍，可能比 fixture 多一层风险提示。
3. 主应用要打开“后台弹出界面”：设置 → 应用设置 → 应用管理 → 蜗壳日程 → 权限。不开的话，`ui` 强制停止 App 后无法从后台打开主界面，会卡在“启动主界面”。logcat 里是 `MIUILOG- Permission Denied Activity`。可以用 `adb -s SERIAL shell appops get cn.edu.ustc.scheduler 10021` 查看状态，`allow` 才行。
4. 覆盖安装（`adb install -r`）后几秒内，HyperOS 会把运行时权限清掉，日历和通知变回 false。装完先等几秒，再 `pm grant`，然后用 `dumpsys package cn.edu.ustc.scheduler | grep granted=` 确认生效。
5. 横屏下 `ui` 阶段通过（2026-10-12 起，“待完成”筛选和“新建日程”会自动滚动到屏幕内）。竖屏没跑过。

## instrumentation 阶段

跑 `ui`、`reminder_lifecycle` 之前先 `adb -s SERIAL shell am force-stop cn.edu.ustc.scheduler`。如果应用里还开着别的页面（比如设置的子页面），启动主界面时会回到那个页面，阶段会因为找不到页签而超时。

入口是 `DeviceChecks`：

```bash
adb -s SERIAL shell am instrument -w -e phase <阶段名> cn.edu.ustc.scheduler/.DeviceChecks
```

成功的标志是 `PASS` 加上 `INSTRUMENTATION_CODE: -1`。中途的 PASS 行不能抵消后面的 FAIL。

| 阶段 | 检查内容 | 注意 |
| --- | --- | --- |
| `platform_status` | 预检：解锁、亮屏、通知/日历/精确闹钟权限、安全锁状态 | 只读 |
| `core` | SQLite 入库、去重、日历归属/标题/时间、提前提醒、改期、完成恢复、删除 | 不代替界面操作 |
| `ui` | 真实点击：新建（日期/时间选择器默认值）、编辑、完成/恢复、二次确认删除、ACTION_SEND 提取、PROCESS_TEXT 无日期任务、分享进收件箱、本地分析并复制 | 剪贴板只在内存里暂存并恢复。节点不可访问时直接失败，不用固定坐标 |
| `alarm` | 约 10 秒后的任务由 AlarmManager 触发提醒 | |
| `daily` | 直接发早晚广播，检查生成的通知 | 不验证真实时钟调度 |
| `daily_clock` | 把早晚计划临时设为下一个整点，真实等待 | 只能在整点前 15 秒到 15 分钟内运行，见下文 |
| `reminder_lifecycle` | 去重保持、完成取消、恢复后真实再提醒、早晚通知 PendingIntent | 不改系统通知权限 |
| `reminder_snapshot` | 两个 TaskStore 实例的完成/删除与恢复/发送竞争 | 会实际等旧截止和新截止 |
| `import_deletion` | 隔离库 schema 2→3 迁移和删除后抑制 | 只用隔离数据库 |
| `model` | 64 条内存 HTTPS 契约 | 假密钥、假连接，不访问真实服务 |
| `wellbeing` | 各写一条合成心情签到、合成担心和合成的路（第 99 条，页面不显示），经 Keystore 加密读回比对后删除，检查累计天数和待处理担心数恢复、心情页面已注册 | 2026-10-16 加入，还没在真机上跑过；不碰用户的记录和开关 |
| `verify_requested_calendar` | 只读核验指定任务和标记（`-e task_id ... -e marker ...`，marker 至少 8 个字符） | 要求来源是真实 QQ/微信自动导入，不修改任何数据 |
| `cleanup` | 删除指定任务（`-e task_ids ...`） | 只用于测试遗留 |
| `snapshot` | 输出本机任务标题 | 会暴露个人数据，只在必要时用，不作为常规日志 |

用 Python 包装运行并写报告：

```bash
python3 scripts/test-device.py -s SERIAL --phases ui reminder_lifecycle import_deletion --report artifacts/device-xxx.log
```

## 电脑端脚本

以下脚本都需要 Python 3，不会自动授权或改设置（日历权限脚本除外），并且必须显式指定设备。

### 外部通知链路

```bash
python3 scripts/test-notification-device.py -s SERIAL
python3 scripts/test-notification-batch-device.py -s SERIAL
# adb 不在 PATH 时加 --adb /absolute/path/to/adb
```

通知从主应用进程外由 fixture 发出，因为在主应用进程里跑 instrumentation 会暂停通知监听。单条脚本依次检查：任务通知被处理并建立带日历 ID 的唯一任务；同一通知再次处理不重复；闲聊反例被处理但不建任务；最后用 `verify_calendar` 核对日历，在 `finally` 里用 `cleanup` 删除本轮任务。批量脚本检查 Inbox 两任务、MessagingStyle 按消息时间解析和重复更新。

脚本把数据库复制到临时目录，只按本轮 UUID 做参数化查询，不输出其他任务；设置只读三个计数。复制时遇到瞬时读取失败会重试。当前数据库不是 WAL 模式，以后启用 WAL 需要改快照方式。通知计数是全局的，测试时尽量别让其他 QQ/微信消息进来。

如果跑过主应用的 instrumentation 后通知监听没反应，到系统设置里重新连接本应用的通知读取，再重跑。

### 日历权限撤销与恢复

```bash
python3 scripts/test-calendar-permissions-device.py -s SERIAL
```

要求开始时两项日历权限都已授予。会临时撤销权限、检查本地删除和补偿队列，再恢复原权限、核对补同步并清理。撤权会杀掉应用进程，跑完要检查通知监听和无障碍服务是否还连着。

### 强停后重开

```bash
python3 scripts/test-reopen-device.py -s SERIAL
```

强行停止主应用，再打开，等本轮 UUID 的真实提醒。P780 强停会把系统无障碍服务关掉，跑完到设置里重新开启。

### 短时强制 Doze

```bash
python3 scripts/test-doze-device.py -s SERIAL --report artifacts/doze-device.log
```

手机要解锁、亮屏。脚本强制进入 deep IDLE，等本轮提醒出现，再解除强制并清理。初始已经是强制 idle、屏幕关着、准备太慢或提醒提前出现，都判为不通过。不会关屏或模拟拔电。

### 真实整点

```bash
python3 scripts/test-device.py -s SERIAL --phases daily_clock --report artifacts/daily-clock-device.log
# 中途中断、存在待恢复记录时：
python3 scripts/test-device.py -s SERIAL --phases daily_clock_restore --report artifacts/daily-clock-restore.log
```

只能在下一个整点前 15 秒到 15 分钟内运行。原来的小时设置（以及键是否存在）先写进 `daily_clock_check_recovery`，恢复时等通知接收器的工作结束再重排，避免被覆盖。有未完成的恢复记录时拒绝开始新一轮。

### 真实重启

```bash
python3 scripts/test-reboot-device.py -s SERIAL --report artifacts/reboot-device.log
```

会真的重启设备，只在允许中断的测试设备上跑。要求初始已解锁、无安全锁、通知/精确闹钟/日历条件齐全。重启后在打开应用或跑任何 instrumentation 之前先观察提醒，之后才核对数据和清理。失败时保留恢复 JSON，不要先打开主界面再把提醒算作通过。

### 通知权限

`scripts/test-notification-permissions-device.py` 只修改 `POST_NOTIFICATION` appop。在 API 30 上这不会让 `canNotify` 变成 false，所以它只作为诊断保留：

```bash
python3 scripts/test-notification-permissions-device.py -s SERIAL --report artifacts/notification-permissions-device-diagnostic-new.log
```

真正有效的检查是运行 `phase notification_permissions`，同时由人在系统设置里关闭再打开本应用的通知总开关，20 秒内完成握手。

## 任务识别方式

```bash
python scripts/test-triage-device.py -s SERIAL --adb D:/adb/platform-tools/adb.exe --report artifacts/triage-device-<版本>.log
```

脚本在电脑上起一个假的 AI/Jev 服务（OpenAI 兼容、Anthropic、Gemini、`/alpha/decisions`、`/v1/systemone`，密钥为 `bad-key` 时返回 401），用 `adb reverse tcp:18765 tcp:18765` 让平板访问。debug 包的网络安全配置只对 `127.0.0.1`、`localhost` 放行明文，release 不受影响。

它用 debug 阶段 `triage_config` 切换模式（`-e mode KEYWORD|LLM|JEV`、`llm_protocol`、`llm_base`、`llm_model`、`llm_key`、`jev_provider`、`jev_base`、`jev_model`、`jev_key`、`reset true`），每种模式发 fixture 通知，按本轮标记查任务库，并核对假服务器收到的路径、模型、鉴权头和固定提示词。用户开了“只收集勾选的群”时，脚本用 `allowlist_allow` 临时勾选合成测试群，结束时 `allowlist_remove` 取消，再用 `allowlist_forget_fixture` 把合成群从“最近出现的群”里删掉，最后 `triage_config -e reset true` 恢复关键词模式、清空密钥。`triage_log` 输出识别记录（不含原文）。

切换设置的阶段在主应用进程里运行，结束后监听会断开，脚本每次都会重新连接。

## 监听的应用

```bash
python scripts/test-listen-device.py -s SERIAL --adb D:/adb/platform-tools/adb.exe --report artifacts/listen-device-<版本>.log
```

debug 包里 fixture 默认绕过“监听的应用”的选择。脚本用 `listen_config -e strict true` 让它像普通第三方应用：先不选它，发一条带截止的通知，应该不导入；再选上，同样的通知应该导入，来源是 fixture 的应用名“蜗壳 · 测试通知 · 群名”。结束时恢复选择、关掉 strict、取消临时勾选的群，并清掉“最近出现的群”里的合成群。`cleanup` 阶段允许删除来源以“蜗壳 · 测试通知”开头的任务（只有 strict 模式会产生）。

## BB 作业（真实账号）

需要先在应用里登录统一身份认证。打开“今天”或“日程”页会在超过 12 小时未同步时自动同步，也可以在“设置 → 校园账号 → 立即同步”。核对方法：

- `adb exec-out run-as cn.edu.ustc.scheduler cat files/campus/snapshot.json`，看 `sources` 里 `bb` 的状态和 `bb` 数组的条数、`submitted` 分布。
- 任务库里 `import_key LIKE 'bb:%'` 的任务数应与上面一致，`calendar_event_id` 大于 0 表示写进了系统日历。只看计数和状态，不要把作业标题和课程名写进日志。

## 群白名单检查（手动）

还没有脚本，按下面的步骤做，记录写进 `artifacts/group-allowlist-<版本>.log`。全程只用 fixture，不碰真实群。

1. 确认通知监听已连接。用 fixture 以两个标题各发一条闲聊通知（闲聊不会建任务）：

   ```bash
   adb -s SERIAL shell "am broadcast -n cn.edu.ustc.scheduler.fixture/.PostReceiver --es title '白名单测试甲群' --es text '收到，谢谢大家' --ei notification_id 501"
   ```

2. 设置 → 选择要收集的群：两个群都在列表里。`adb -s SERIAL exec-out run-as cn.edu.ustc.scheduler cat shared_prefs/group_allowlist.xml` 里应该只有包名、群名和时间。
3. 打开“只收集勾选的群”，只勾甲群。两个群各发一条带唯一标记和截止时间的通知。
4. 把 `databases/scheduler.db` 用 `run-as` 复制出来，按标记查 `tasks`：甲群一条、带日历 ID，乙群没有。
5. 关掉“只收集勾选的群”，乙群再发一条，应该能导入。
6. 恢复：取消勾选、切回全部、清空最近列表；用 `cleanup` 阶段按任务 ID 删除测试任务。

## 浮层检查

浮层检查以 fixture 为目标进程，避免在主应用进程里跑 instrumentation 打断无障碍服务。它用 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES` 获取 UiAutomation，保留主应用已经绑定的服务。

运行前：“显示聊天辅助入口”已打开，无障碍服务已连接，两个云开关都关着。

```bash
adb -s SERIAL shell am instrument -r -w cn.edu.ustc.scheduler.fixture/.OverlayChecks
```

| 检查 | 通过条件 |
| --- | --- |
| 深层正文与入口 | 正文、草稿、密码在深度 29，可编辑节点的子节点在深度 30，P780 上共 40 个节点（MatePad Pro 上 39 个），正文 important=false。卡片包含合成正文并标注非 AI |
| 草稿子树 | fixture 确实暴露了带哨兵的可编辑节点和子节点，卡片里都没有 |
| 密码节点 | fixture 确实暴露了 `isPassword=true` 的非可编辑节点，卡片里没有它的哨兵 |
| 片段固定 | 卡片展开后把消息改成新内容，等过轮询周期，卡片仍是原内容 |
| 复制 | 剪贴板内容和卡片里的回复参考完全一致 |
| 收起再展开 | 显示当前的新片段 |
| 拖动 | 650ms 拖动后位置变化，入口没被关闭 |
| 离页清理 | 切到主应用后浮层消失，且不再出现 |

拖动步骤如果注入失败，按下事件没有后续，浮层会当成长按，把“显示聊天辅助入口”关掉，下一轮就会报入口超时。失败后先到设置页把它重新打开再重跑。MatePad Pro 上第一次运行全部通过，之后几次重跑都在拖动注入处失败，原因还没查清。

剪贴板原内容只在内存里暂存，`finally` 里恢复（原来为空时清空，Android 26/27 写空文本）。测试进程被外部杀掉时 `finally` 不会执行，这时清理状态要按未验证处理。

关屏与唤醒（只在无安全锁设备上跑）：

```bash
adb -s SERIAL shell am start -n cn.edu.ustc.scheduler/.MainActivity
adb -s SERIAL shell am instrument -r -w cn.edu.ustc.scheduler.fixture/.ScreenLifecycleChecks
```

要求设备无安全锁、亮屏、未锁定，主应用在前台，否则拒绝运行。它关屏后确认 `isInteractive=false`，并在 WindowManager 里确认本应用的浮层窗口已经移除，唤醒后确认浮层恢复。遇到非安全锁屏会调用 `requestDismissKeyguard`，遇到安全锁则拒绝并报告。

## 跑坏了怎么恢复

- Doze：脚本旁边有同名 `.json` 恢复记录。只有记录表明本轮强制了 idle 且没解除时，才执行 `adb -s SERIAL shell dumpsys deviceidle unforce`，再确认 `dumpsys deviceidle get force` 为 false、`get deep` 为 ACTIVE。不要解除别的任务设置的强制 idle。
- AppOp：按报告里的原模式恢复，例如 `adb -s SERIAL shell cmd appops set cn.edu.ustc.scheduler POST_NOTIFICATION default`，再用 `get` 确认。原模式不一定是 allow。
- 合成任务没清掉：只用日志或恢复记录里的 UUID，`adb -s SERIAL shell am instrument -r -w -e phase cleanup -e task_ids <UUID> cn.edu.ustc.scheduler/.DeviceChecks`，要看到 `PASS: cleanup` 和 code -1。找不到 UUID 就人工核对，不要批量删除。
- 通知总开关：在系统设置的本应用页面核对并恢复，不能用 AppOp 查询代替。
- 早晚时刻：用上面的 `daily_clock_restore`。
- 服务连接：instrumentation 和强停可能断开通知监听或无障碍服务。只恢复测试前本来就开着的授权，不扩大授权范围。
- 无障碍服务：主应用进程被杀（包括通知脚本最后的 `cleanup`）后，系统把服务当作崩溃，不再自动绑定。在系统设置里关掉再打开；用 adb 时先记下 `settings get secure enabled_accessibility_services` 的原值，去掉本应用再加回来，测完恢复原值。所以浮层检查最好排在主应用的 instrumentation 和通知脚本之前。
- 不要用 `uiautomator dump` 判断无障碍状态。每次 dump 系统都会先解绑本应用的无障碍服务，约 1.3 秒后重绑，dump 读到的往往是“已授权但服务未连接”。看截图，或者看 `dumpsys activity services cn.edu.ustc.scheduler` 里有没有 `ChatAssistantService`。

## 真实 QQ/微信联调

1. 在 QQ/微信里确认系统通知总开关、“普通消息”频道打开；QQ 客户端里“设置 → 消息通知”的“系统消息通知”和“通知显示消息预览”也要打开。记下原状态，联调后恢复。
2. 让用户往测试群发一条带唯一标记和明确截止时间的消息。
3. 用 `verify_requested_calendar` 只读核验导入的任务和日历。
4. 通过应用界面正常删除测试任务，不删 QQ/微信里的消息。
5. 日志里不写群号、群名、成员和聊天原文。
