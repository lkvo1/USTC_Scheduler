# 测试与真机检查手册

怎么跑本项目的各类测试，跑之前要准备什么，跑坏了怎么恢复。测试结果记在 [开发日志](../log/README.md)，验证状态汇总在 [验收状态](acceptance.md)。

把下文的 `SERIAL` 换成 `adb devices` 列出的设备序列号（也可以设环境变量 `ADB_SERIAL`）。

## 不需要手机的测试

```bash
./gradlew :core:rules:test           # RuleParser、DailyPlanner（CoreTest）
./gradlew :app:testDebugUnitTest     # Kotlin 单元测试（群白名单策略等）
./gradlew :app:lintDebug
bash scripts/test-core.sh            # 不用 Gradle、只用 JDK 跑核心规则
python3 -m unittest discover -s tests/device -p 'test_*.py' -v   # 设备脚本自身的逻辑
```

纯规则代码在 `core/rules/src/main/java`，它们的测试在 `core/rules/src/test/java`。

`test-core.sh` 在 Linux、macOS 和 Windows 的 Git Bash 上都能跑。设置了 `JAVA_HOME` 时，它用 `$JAVA_HOME/bin` 下的 `javac` 和 `java`，避免 PATH 上的两个工具来自不同版本的 JDK。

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
3. 手机解锁、亮屏。测试期间不要编辑任务。

fixture（包名 `cn.edu.ustc.scheduler.fixture`）是独立的测试应用，只发合成通知。只有 debug 版主应用接受它，来源会标成“调试通知（模拟消息）”。它不冒充 QQ 或微信。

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
2. 每次 `adb install` 平板上都会弹安装确认，不点会报 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`。主应用申请了通知读取，可能比 fixture 多一层风险提示。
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
| `ui` | 真实点击：新建（Material 日期、时间选择器的默认值明天 18:00）、从详情面板编辑、完成/恢复、详情面板删除再二次确认、从加号输入通知文字、切换图片处理后返回预览并保存、ACTION_SEND 提取、PROCESS_TEXT 无日期任务（分享和选中文字直接打开提取对话框）。2026-10-19 起对话框是 Compose，按文字、测试标签 `task_title` 和截止字段的描述找控件 | 节点不可访问时直接失败，不用固定坐标。提取对话框按“任务识别方式”判断，所以测文字提取前先备份识别设置、临时切到默认关键词规则，结束时恢复（测试文字不会发给用户的 AI）；中途被杀掉时再跑一次 `triage_restore` |
| `alarm` | 约 10 秒后的任务由 AlarmManager 触发提醒 | |
| `daily` | 直接发早晚广播，检查生成的通知 | 不验证真实时钟调度 |
| `daily_clock` | 把早晚计划临时设为下一个整点，真实等待 | 只能在整点前 15 秒到 15 分钟内运行，见下文 |
| `reminder_lifecycle` | 去重保持、完成取消、恢复后真实再提醒、早晚通知 PendingIntent（从设置页打开，等设置页的“账号”分组，再在计划面板上点“知道了”） | 不改系统通知权限 |
| `reminder_snapshot` | 两个 TaskStore 实例的完成/删除与恢复/发送竞争 | 会实际等旧截止和新截止 |
| `import_deletion` | 隔离库 schema 2→3 迁移和删除后抑制 | 只用隔离数据库 |
| `wellbeing` | 各写一条合成心情签到、合成担心和合成的路（第 99 条，页面不显示），经 Keystore 加密读回比对后删除，检查累计天数和待处理担心数恢复、心情页面已注册 | 2026-10-16 加入，还没在真机上跑过；不碰用户的记录和开关 |
| `verify_requested_calendar` | 只读核验指定任务和标记（`-e task_id ... -e marker ...`，marker 至少 8 个字符） | 要求来源是真实 QQ/微信自动导入，不修改任何数据 |
| `cleanup` | 删除指定任务（`-e task_ids ...`） | 只用于测试遗留 |
| `seed_screens` | 截图用的合成数据：7 个任务（来源“自动测试”，今天的、明天的、三天后的、一项没日期、一项今天已完成），输出 `SEED <id>`；设备上没有校园登录、也没有缓存快照时，再写一份合成课表（学期名“合成学期（截图用）”，今明两天各 3 节课和 1 场讲座） | 2026-10-19 加入，给界面截图用，主要在模拟器上跑。任务用 `cleanup` 按输出的 id 删除；写入快照后要强停应用再打开才会读到 |
| `unseed_screens` | 删除 `seed_screens` 写的合成课表 | 只删学期名是合成学期的快照，真实快照不动 |
| `snapshot` | 输出本机任务标题 | 会暴露个人数据，只在必要时用，不作为常规日志 |
| `background_status` | 后台任务是否排上、参数（周期、弹性、网络、开机保留）和上次运行的结果；没排上时带上 `schedule_error` | 只读，不会自己排任务。2026-10-20 加入，见下文“后台任务” |
| `background_seed_campus` | 没有校园登录时写一份合成的统一身份认证凭据，让后台任务真的发起校园同步 | 已有真实登录时失败、不写；只在测试设备或模拟器上用 |
| `background_unseed_campus` | 删除上面那份合成凭据 | 本机凭据不是合成的就不动 |

用 Python 包装运行并写报告：

```bash
python3 scripts/test-device.py -s SERIAL --phases ui reminder_lifecycle import_deletion --report artifacts/device-xxx.log
```

## 模拟器

2026-10-19 起这台电脑装了模拟器（`D:\DevTools\Android\Sdk\emulator`）和 Android 15 的 AOSP x86_64 镜像，手写了两个虚拟设备：`ustc_phone`（1080×2400，420dpi）和 `ustc_tablet`（2560×1600，320dpi，横屏）。WHPX 硬件加速可用。

```bash
D:/DevTools/Android/Sdk/emulator/emulator.exe -avd ustc_phone -port 5554 -no-snapshot -no-audio -no-boot-anim
```

- 镜像是 userdebug，`adb root` 后 `setprop persist.sys.timezone Asia/Shanghai`、`setprop persist.sys.locale zh-CN` 再 `stop; start`；时区没生效时用 `service call alarm 3 s16 Asia/Shanghai`。
- 装完 debug 包后授予通知、日历权限，`cmd notification allow_listener cn.edu.ustc.scheduler/cn.edu.ustc.scheduler.MessageListener`，`appops set cn.edu.ustc.scheduler SCHEDULE_EXACT_ALARM allow`，再跑 `seed_screens`。
- Git Bash 里 `adb shell ... /sdcard/...` 要加 `MSYS_NO_PATHCONV=1`，否则路径会被改写。
- 模拟器自带的日历小部件（`com.android.calendar`）会因空字段崩溃，和本应用无关。
- 模拟器只说明布局和颜色；手势、刷新率和后台行为仍要真机验证。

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

要求开始时两项日历权限都已授予。会临时撤销权限、检查本地删除和补偿队列，再恢复原权限、核对补同步并清理。撤权会杀掉应用进程，跑完要检查通知监听是否还连着。

### 强停后重开

```bash
python3 scripts/test-reopen-device.py -s SERIAL
```

强行停止主应用，再打开，等本轮 UUID 的真实提醒。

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

### 后台任务

```bash
python scripts/test-background-device.py -s SERIAL --adb D:/DevTools/Android/Sdk/platform-tools/adb.exe --seed-campus --report artifacts/background-device-<设备>.log
# 在模拟器上另外验证开机后重排（会取消任务再重启设备）：
python scripts/test-background-device.py -s SERIAL --adb ... --seed-campus --check-boot --report artifacts/background-device-<设备>-boot.log
```

要求通知读取已授权。脚本依次：`background_seed_campus`（加 `--seed-campus` 时）→ `background_status` 确认任务已排上 → 确认这次 instrumentation 让通知监听断开 → 立刻 `cmd jobscheduler run -f cn.edu.ustc.scheduler 4101`，在全新进程里跑一次后台任务 → 读 `shared_prefs/background_sync.xml` 里这次运行的结果，要求通知监听是“已重新连接”、`dumpsys notification` 的 Live notification listeners 里有本应用；加了 `--seed-campus` 时还要求校园同步真的发起了（合成凭据会被统一身份认证当成过期登录，结果是“需要重新登录”，只发一个请求、不涉及密码）→ `--check-boot` 时取消任务、重启、不打开应用检查任务回来了 → 清理：`background_unseed_campus`，再跑一次后台任务把监听连回来。只输出状态词。

- AOSP 的通知服务在监听的绑定断开后约 10 秒会自己重绑一次（国产系统不会），后台任务的组件切换在它启动后约 4 秒。脚本读通知服务的日志（只看本应用监听的几行）：重绑前有 “enabling notification listener” 的才算任务做的，系统自己先重绑时再试一次。
- 刚开机时系统的广播很慢，组件切换引起的包变化广播 10 多秒后才到通知服务，所以开机检查放在最后，清理时最多等 60 秒。
- 跑完以后模拟器的时区可能回到 GMT，用 `service call alarm 3 s16 Asia/Shanghai` 改回来。
- 只想看排没排上、不想断开监听，用 `adb -s SERIAL shell cmd jobscheduler get-job-state cn.edu.ustc.scheduler 4101`（`waiting` 表示在等下一次运行，`unknown` 表示没有这个任务）。
- 早晚计划闹钟这条路径没有脚本。模拟器上 `adb root` 后可以 `am broadcast -n cn.edu.ustc.scheduler/.ReminderReceiver -a cn.edu.ustc.scheduler.EVENING` 直接触发（接收器不导出，普通 shell 发不了），会发一条真实的晚间复盘通知。

### 通知权限

`scripts/test-notification-permissions-device.py` 只修改 `POST_NOTIFICATION` appop。在 API 30 上这不会让 `canNotify` 变成 false，所以它只作为诊断保留：

```bash
python3 scripts/test-notification-permissions-device.py -s SERIAL --report artifacts/notification-permissions-device-diagnostic-new.log
```

真正有效的检查是运行 `phase notification_permissions`，同时由人在系统设置里关闭再打开本应用的通知总开关，20 秒内完成握手。

## 桌面图标

安装 debug 包后运行以下命令，核对 Android 读取的自适应图标。Android 13 及以上还会检查主题图层。第二条命令导出系统裁切后的图标。

```bash
adb -s SERIAL shell am instrument -w -e phase launcher_icon cn.edu.ustc.scheduler/.DeviceChecks
adb -s SERIAL exec-out run-as cn.edu.ustc.scheduler cat cache/launcher-preview.png > artifacts/launcher-preview.png
```

## BB 作业提交

在专用 Android 测试设备安装 debug 包，然后运行下列命令。脚本通过本机端口 18769 提供合成作业表单，检查文本提交、系统文件选择器、文件字节、取消操作和提交回执。它不需要校园账号。

```bash
python3 scripts/test-bb-submission-device.py -s SERIAL
```

## 任务识别方式

```bash
python scripts/test-triage-device.py -s SERIAL --adb D:/adb/platform-tools/adb.exe --report artifacts/triage-device-<版本>.log
```

脚本在电脑上起一个假的 AI/Jev 服务（OpenAI 兼容、Anthropic、Gemini、`/alpha/decisions`、`/v1/systemone`，密钥为 `bad-key` 时返回 401），用 `adb reverse tcp:18765 tcp:18765` 让平板访问。debug 包的网络安全配置只对 `127.0.0.1`、`localhost` 放行明文，release 不受影响。

它用 debug 阶段 `triage_config` 切换模式（`-e mode KEYWORD|LLM|JEV`、`llm_protocol`、`llm_base`、`llm_model`、`llm_key`、`jev_provider`、`jev_base`、`jev_model`、`jev_key`、`reset true`），每种模式发 fixture 通知，按本轮标记查任务库，并核对假服务器收到的路径、模型、鉴权头和固定提示词。用户开了“只收集勾选的群”时，脚本用 `allowlist_allow` 临时勾选合成测试群，结束时 `allowlist_remove` 取消，再用 `allowlist_forget_fixture` 把合成群从“最近出现的群”里删掉，最后恢复测试前的识别配置和密钥。`triage_log` 输出识别记录（不含原文）。

切换设置会重启主进程，脚本每次都会重新连接通知监听。0.18.0 起还会发一封带截止时间的合成 BB 回执，核对没有日程和模型请求。最后一组检查失败内容已加密、识别记录处于等待状态，再只把本轮通知设为到期，由 Android 调度后台任务。若队列还有其他待处理内容，这一步会中止。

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

## 跑坏了怎么恢复

- Doze：脚本旁边有同名 `.json` 恢复记录。只有记录表明本轮强制了 idle 且没解除时，才执行 `adb -s SERIAL shell dumpsys deviceidle unforce`，再确认 `dumpsys deviceidle get force` 为 false、`get deep` 为 ACTIVE。不要解除别的任务设置的强制 idle。
- AppOp：按报告里的原模式恢复，例如 `adb -s SERIAL shell cmd appops set cn.edu.ustc.scheduler POST_NOTIFICATION default`，再用 `get` 确认。原模式不一定是 allow。
- 合成任务没清掉：只用日志或恢复记录里的 UUID，`adb -s SERIAL shell am instrument -r -w -e phase cleanup -e task_ids <UUID> cn.edu.ustc.scheduler/.DeviceChecks`，要看到 `PASS: cleanup` 和 code -1。找不到 UUID 就人工核对，不要批量删除。
- 通知总开关：在系统设置的本应用页面核对并恢复，不能用 AppOp 查询代替。
- 早晚时刻：用上面的 `daily_clock_restore`。
- 服务连接：instrumentation 和强停可能断开通知监听，打开主界面会自动重连，没连上再到系统设置里关掉再打开。只恢复测试前本来就开着的授权，不扩大授权范围。

## 真实 QQ/微信联调

1. 在 QQ/微信里确认系统通知总开关、“普通消息”频道打开；QQ 客户端里“设置 → 消息通知”的“系统消息通知”和“通知显示消息预览”也要打开。记下原状态，联调后恢复。
2. 让用户往测试群发一条带唯一标记和明确截止时间的消息。
3. 用 `verify_requested_calendar` 只读核验导入的任务和日历。
4. 通过应用界面正常删除测试任务，不删 QQ/微信里的消息。
5. 日志里不写群号、群名、成员和聊天原文。
