# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 项目概况

蜗壳日程（USTC Scheduler）是给科大学生用的原生 Android 日程助手：监听 QQ/微信等应用的系统通知并提取任务，同步统一身份认证、教务课表、第二课堂和 BB 作业，写系统日历、安排提醒、推送早晚计划。包名 `cn.edu.ustc.scheduler`，minSdk 26，compile/targetSdk 35，字节码 Java 17。当前版本以 `app/build.gradle.kts` 里的 `versionName`/`versionCode` 为准（README 开头的版本号可能滞后）。

文档、界面文字、开发日志都用中文；代码注释用英文。

## 构建和测试

需要 JDK 17+（JDK 23 也能跑 Gradle）、Android SDK Platform 35 / Build Tools 35.0.0，`local.properties` 里写 `sdk.dir`（Windows 用正斜杠，不提交）。**仓库必须放在纯英文路径下**，AGP 在 Windows 上遇到中文路径会拒绝构建。Windows 上用 `gradlew.bat`，Git Bash 里可以用 `./gradlew`。

```bash
./gradlew :core:rules:test :core:campus:test :core:triage:test :core:mail:test :core:update:test :tools:update-publisher:test :app:testDebugUnitTest   # 全部 JVM 单元测试
./gradlew :app:assembleDebug :fixture:assembleDebug   # 主应用和测试用 fixture 应用
./gradlew :app:lintDebug                              # lint abortOnError=true；警告基线：调试代码里 2 条 ApplySharedPref、4 条 UseKtx，加上依赖版本提示
```

单个测试（Kotlin 模块用标准 JUnit 4 过滤）：

```bash
./gradlew :core:campus:test --tests 'cn.edu.ustc.scheduler.campus.CasClientTest'
./gradlew :core:triage:test --tests '*TriageTest*'
./gradlew :app:testDebugUnitTest --tests '*GroupAllowlistPolicyTest*'
```

`:core:rules` 的测试特殊：`CoreTest` 是自带 `main()` 的断言套件，遇到第一个失败就抛 `AssertionError`；`RulesRegressionTest` 只是用 JUnit 包了一层，所以最小粒度是整个套件（`--tests '*RulesRegressionTest.ruleParserAndDailyPlanner'`）。新规则断言加进这个套件里，保持它能脱离 Gradle 单独运行。

不经 Gradle 的脚本：

```bash
bash scripts/test-core.sh   # 只用 javac/java 跑 RuleParser + DailyPlanner
python3 -m unittest discover -s tests/device -p 'test_*.py' -v   # 真机脚本自身的逻辑
```

`test_reboot_script` 里有个 1 毫秒超时的用例会偶发失败，和改动无关。

真机检查（debug 构建才有）：`adb shell am instrument -w -e phase <阶段> cn.edu.ustc.scheduler/.DeviceChecks`，或用 `python3 scripts/test-device.py -s SERIAL --phases ...`。成功标志是 `PASS` 加 `INSTRUMENTATION_CODE: -1`。阶段列表、各 `scripts/test-*-device.py` 的用法、华为/鸿蒙和小米/HyperOS 设备的额外设置和故障恢复都在 `docs/testing/device-checks.md`，跑真机前先读它。几条容易踩的坑：

- 跑 `ui`、`reminder_lifecycle` 前先 `adb shell am force-stop cn.edu.ustc.scheduler`，否则会回到上次停留的子页面而超时。
- 小米/HyperOS：主应用要开“后台弹出界面”，否则 `ui` 卡在“启动主界面”；`adb install -r` 后几秒内运行时权限会被清掉，要等几秒再 `pm grant` 并确认 `granted=true`。
- 主应用的 instrumentation（包括脚本最后的 `cleanup`）会断开通知监听；0.7.2 起打开主界面会自动重连（`ListenerConnection`），后台任务和早晚计划闹钟也会（`cmd jobscheduler run -f cn.edu.ustc.scheduler 4101` 立刻跑一次后台任务），没连上再去系统设置里重新连接。
- 群白名单是“只收集勾选的群”时，合成测试群会被挡掉，要用 `allowlist_allow` / `allowlist_remove` 阶段临时放行。

## 架构

### Gradle 模块

| 模块 | 类型 | 内容 |
| --- | --- | --- |
| `:app` | Android 应用，Java + Kotlin | Activity、Service、Receiver、Compose 页面 |
| `:core:rules` | 纯 Java `java-library` | `Task`、`RuleParser`（中文截止日期规则）、`DailyPlanner` |
| `:core:campus` | 纯 Kotlin/JVM | `CasClient`、`EamsClient`（课表、考试安排 `ExamParser`）、`YoungClient`（第二课堂）、`BbClient`、`CampusSync`、自写 `CookieJar` |
| `:core:triage` | 纯 Kotlin/JVM，`api` 依赖 `:core:rules` | `TriageEngine` 与 `KeywordJudge` / `LlmJudge`（OpenAI 兼容、Anthropic、Gemini）/ `JevJudge` |
| `:core:mail` | 纯 Kotlin/JVM | 只读 IMAP 读科大邮箱（Coremail）：`MailClient`、`ImapSession`、`Mime`（编码词、GBK、`BODYSTRUCTURE`）、`MailText`（正文清理） |
| `:core:designsystem` | Android 库，Compose | Material 3 主题（“蜗壳 · 生长纹”配色）和组件（`TabPage`、`SubpageScaffold`、`GroupedSection`、`ToggleRow`、`Feedback`…） |
| `:core:update` | 纯 Kotlin/JVM | 应用内更新：签名清单 `update.json`（ECDSA P-256）、强制规则 `UpdatePolicy`、`UpdateClient` 拉取和下载校验 |
| `:tools:update-publisher` | Kotlin JVM 应用 | 发布用桌面工具（`keygen` / `package` / `check`），不进 APK |
| `:fixture` | Android 应用，Java | 发合成通知的测试应用 |

纯 JVM 模块里的网络流程都对着本地假服务器测试（`FakeCampusServer`、`FakeApi`、`FakeUpdateServer`、`FakeImapServer`）。`:core:campus`、`:core:triage`、`:core:update` 对 `org.json` 是 `compileOnly`（Android 自带，打进 APK 会重复），测试里才是 `testImplementation`，不要改成 `implementation`。依赖版本统一在 `gradle/libs.versions.toml`。

### Java / Kotlin 分工（见 `docs/architecture/kotlin-migration.md`）

- 新功能和界面一律 Kotlin + Compose，放在 `app/src/main/kotlin/.../feature/<功能>/`。旧 Java 类（`MainActivity`、`TaskStore`、`CalendarBridge`、`ReminderScheduler`、`ReminderReceiver`、`BootReceiver`、`MessageListener`）只在要大改时才转 Kotlin，不为转换而转换。
- 给 Java 调的 Kotlin 入口用 `object` + `@JvmStatic`；不向 Java 暴露 `suspend` 函数，需要时另写阻塞或回调版本。
- `:core:rules` 和 `:app` 用同一个包名，跨模块也能用 Java 包级访问（目前没有用到）。把 `:core:rules` 的类改成 Kotlin 时要注意可见性。
- 四个页签都是整页 Compose：今天 `feature/home`、日程 `feature/schedule`、收件箱 `feature/inbox`、设置 `feature/settings`。每个包里有纯逻辑（`HomeModel`、`ScheduleModel`、`SystemStatus.missingSetup`，都有 JVM 单元测试）、无状态的 `*Screen` 和给 Java 的 `*Embed` 入口。页面骨架用 `:core:designsystem` 的 `TabPage`（苔绿顶区）。`MainActivity` 只放导航（`feature/shell` 的 `ShellEmbed`：手机底部导航栏，600dp 起侧边导航栏）和 Snackbar 消息层（`Feedback`），并实现 `HomeActions` / `TaskActions` / `InboxActions` / `SettingsActions`。任务的对话框和面板都是 Compose，在 `feature/task`：`TaskDialogs` 一次开一个（记录 / 编辑和“从文字提取日程”在手机上是全屏对话框、600dp 起居中；详情、过了截止、早晚计划、提醒时刻是底部面板；删除和清理演示数据是 `AlertDialog`；日期时间用 Material 3 选择器），组合在 `TaskDialogs.host` 里，这个 View 在 `onCreate` 放进内容根 `shell`，`render()` 只替换旁边的页面，所以页面重建不打断正在填的表单。每次任务变化整页重建，所以要跨重建保留的页面状态（日程的清单/月历和筛选、收件箱的草稿、设置页的滚动位置）存在 `MainActivity` 字段里，输入框的按键不触发重建。
- `UiChecks` 靠无障碍文字定位：页签描述“今天”“日程”、加号“添加任务”、任务行“日程详情：…”、勾选圈“完成任务：…”“恢复任务：…”、分享文字后的“从文字提取日程”；对话框里的按钮和标题都按文字找（“记录一件重要的事”“记录重复任务”“选择截止日期与时间”“选择截止日期”“选择截止时间”“确定”“保存”“编辑”“删除”“删除这项日程？”“提取并预览”“识别到 1 项日程”“保存日程”），名称输入框用测试标签 `task_title`、重复任务的一句话用 `repeat_text`（`testTagsAsResourceId`，报告成 view id），选好的截止时间用字段描述“截止日期：10月20日 周二”“截止时间：18:00”。`ReminderLifecycleChecks` 按文字点计划面板的“知道了”。改界面时保留这些文字。页面要用普通竖向滚动（报告成 ScrollView）而不是 LazyColumn，测试才能滚动查找。选中的分段/筛选在无障碍里不可点击，测试用 `select()`。
- 其他 Compose 页面（群白名单、监听的应用、任务识别方式、校园账号、科大邮箱、24 小时视图）是独立 Activity。界面方向和已定的设计决策见 `docs/modules/ui-design.md`。
- 界面按 [impeccable](https://impeccable.style/) 做（技能装在 `.claude/skills/impeccable`）：产品事实在 `PRODUCT.md`，设计系统在 `DESIGN.md`，今天页等主界面的方向说明在 `.impeccable/surfaces/`。改界面前先读 `DESIGN.md`；新页面沿用“蜗壳 · 生长纹”，不要退回卡片堆叠和 iOS 式排版。这台电脑上 impeccable 的下载走不了代理，技能包要用 curl 下载后通过 `IMPECCABLE_BUNDLE_PATH` 安装。
- 例外：统一身份认证登录页 `CasLoginActivity` 故意用普通 View 承载 WebView。放在 Compose 的 `AndroidView` 里时，学校页面输入框里每个字都插到最前面（“PB”变“BP”），系统浏览器里同一页面正常；不要改回 Compose。

### 数据流

通知导入：`MessageListener`（NotificationListenerService）→ 按 `ListenApps` 过滤包名 → `GroupAllowlistStore` 记录会话并检查白名单 → `TriageService.judge`（关键词 / AI / Jev，云模式失败可退回关键词）→ `TaskStore.importParsedNotification` → `CalendarBridge` 写“蜗壳日程”本地日历 + `ReminderScheduler` 排提前 15 分钟的提醒。

重复任务（见 `docs/modules/recurring-tasks.md`）：规则存在 SharedPreferences `recurring`，一句话由 `RecurrenceParser`（本机规则）识别；`RecurringTasks.sync` 只把未来 7 天内的每一次（没有就下一次）经 `upsertExternal` 建成普通任务，键 `repeat:<规则 id>:<日期>T<时刻>`、来源“重复任务”；打开应用、回到前台、早晚计划闹钟、开机后补建。删掉一次＝跳过那周；在设置里停止规则会删掉还没到时间的那一次。

邮箱：`MailRepository`（单线程 `object`）→ `MailClient` 用客户端专用密码登录 `mail.ustc.edu.cn:993`，`EXAMINE INBOX` 只读、按 UID 增量、`BODY.PEEK` 只取正文部分 → 每封新邮件“主题 + 正文”交给 `TriageService.judge`（以邮件时间为参照）→ `TaskStore.importParsedNotification`，来源“邮箱 · 发件人”。处理过的邮件按 Message-ID 记在 `mail` 设置里；服务器拒绝密码后不自动重试（学校曾封禁连续登录失败的地址）。见 `docs/modules/mail.md`。

校园数据：`CampusRepository`（单线程 `object`，暴露 `StateFlow<CampusState>`）→ `CampusSync` 依次跑 CAS、教务课表、考试安排、第二课堂、BB，单个源失败保留上次结果 → 快照以 JSON 文件缓存（`SnapshotCodec`）。BB 作业只取当前学期的课（REST 接口：学期、选课、成绩列；没设截止时间的从作业说明里识别，REST 不可用时退回日程表），经 `TaskStore.upsertExternal` 变成普通任务，键为 `bb:<成绩列 id>`（等于日程表的 itemSourceId）；完整同步后用快照里的 `bbKnown` 移除 BB 上已经没有的作业。教务同步得到的第 1 教学周周一会传给 `RuleParser.Options`，用于换算“第 8 周周三”。用户在账号页开启“过期后自动重新登录”时，TGC 失效后 `CampusRepository.relogin` 用保存的学号密码经 `CasLogin` 在后台登录一次（两个同步线程共用 `loginLock`）；密码被拒、要验证码或短信验证就设 `auto_login_blocked` 停止自动登录，直到用户手动登录或重新保存密码。

后台任务（`feature/background`，见 `docs/modules/notification-listener.md`）：JobScheduler 周期任务（id 4101，每 2 小时、弹性 1 小时、要有网络、开机后保留），在打开应用、开机、升级后由 `BackgroundSync.schedule` 排上，已有同样参数的任务就不重排（重排会推迟下一次）。每次运行在全新进程里：`CampusRepository.refresh(force = false, maxAgeMillis = 6 小时)`（页面仍是 12 小时）和 `MailRepository.refresh(force = false)` 在各自的单线程里跑，同时 `ListenerConnection.ensureAndWait` 在已授权但没连上时请求重连；等两个同步结束（最多 8 分钟），结果写进 `background_sync` 设置。从不强制同步，所以邮箱密码被拒、`auto_login_blocked` 之后不会重试。早晚计划闹钟（`ReminderReceiver`）发完通知也调 `ensureAndWait`，只等到组件切换做完（5 秒）。纯规则在 `BackgroundPolicy`（JVM 单元测试）。

### TaskStore 的约束

SQLite（schema 3）是唯一的真相来源，日历和提醒失败不影响本地保存。改它时注意：

- 锁顺序固定为“实例 `synchronized` → 全局 `WRITE_LOCK`”。`ReminderScheduler.scheduleCurrent` / `cancelCurrent` 只能在持有 `WRITE_LOCK` 时调用（有 `Thread.holdsLock` 检查）。恢复提醒只传任务 ID，在锁内重读当前任务（`rescheduleReminder`、`withCurrentTask`）。
- 导入入口语义不同：`importText`（用户主动，不查忽略表，内置关键词规则）、`importParsedText`（用户主动，任务由 `TriageService.judgePasted` 按识别方式提取好；粘贴框、分享、选中文字走这里）、`importNotification` / `importParsedNotification`（自动导入，遵守 `ignored_imports`）、`upsertExternal`（外部数据源，按键更新；BB 传 `honorDeletions=false`，以 BB 为准，用户删掉的作业只要 BB 上还有就会加回来，助教管理和考试安排仍遵守删除；考试的键是 `exam:<课堂号>:<课程名>:<考试类型>`，规则在 `ExamTasks`）。自动导入按来源、标题、原文、截止时间算 SHA-256 指纹，`import_key` 唯一约束防并发重复。所有导入（`insertLocked`）存之前还查同名同时间（到分钟）的已有任务，有就跳过（`TaskMatch`、`findDuplicate`；提取预览标出、保存提示跳过了几项）。
- `delete(id)` 会把自动导入任务的指纹记进 `ignored_imports`，同一通知不会再导入；`delete(id, false)` 只给测试清理和 `removeExternal` 用；`removeExternal` 在 BB 完整同步后移除 BB 上已经没有的作业（规则在 `BbCleanup`），不记入忽略表，作业重新出现时会再导入。
- 每次变更发包内广播 `TaskStore.ACTION_CHANGED`。`dueAt=0` 表示截止时间待确认，不写日历、不排提醒。

### 设置和密钥

SharedPreferences：`settings`（通用设置和计数）、`background_sync`（后台任务上次运行的时间和各项结果、排任务失败的原因，不含账号数据）、`recurring`（重复任务规则）、`group_allowlist`（白名单，会话键是“包名 + `\u001F` + 标题”）、`triage`（识别方式）、`mail`（邮箱地址、游标、处理过的邮件）、`wellbeing`（心情与休息的开关和签到缓存）。心情签到存在单独的 `wellbeing.db`，备注用自己的 Keystore 密钥加密（`WellbeingCipher`）；这个模块的句子集中在 `WellbeingCopy`，单元测试检查不出现感叹号和“应该”。API 密钥和邮箱专用密码用 `SecretStore`、统一身份认证的 `SOURCEID_TGC`（以及开启自动重新登录时的学号密码）用 `CredentialVault`，都是 Android Keystore AES-GCM。已删除功能留下的旧设置（聊天辅助的 `model_key` 等）由 `LegacySettings.clear` 在启动和升级后清掉。会被 instrumentation 切换的设置要用同步 `commit()`，`apply()` 在进程马上被杀时不落盘。

### 发布和应用内更新（见 `docs/modules/app-update.md`）

- release 签名的 keystore、清单签名私钥和密码都在仓库外 `D:\DevTools\keys\`，`local.properties` 的 `releaseSigning=` 指向其中的 properties 文件。不要把它们复制进仓库、日志或对话。
- 发布新版本按 `.claude/skills/publish-release/SKILL.md`（`/publish-release`）走：先提高 `versionCode`/`versionName`，在 `release/releases.json` 最前面写更新说明（`security` / `major` 为真即强制更新），提交后在 Git Bash 里 `bash scripts/publish-update.sh`（`--dry-run` 只构建和签名），最后打 `v<版本名>` tag。脚本会上传到 frp-end 服务器；这是对外发布，要先得到用户同意。
- 更新服务器是 frp-end 上的 Docker 容器 `ustc-scheduler-update`（nginx，HTTP 127.0.0.1:18480、HTTPS 127.0.0.1:18443），外网经 SakuraFrp 的 TCP 直通隧道到 18443（不开自动 HTTPS），地址在 `gradle.properties` 的 `updateBaseUrl`。隧道证书是自签名的，App 只对 `frp-end.com` 固定信任 `res/raw/update_cert_*.pem`（`network_security_config.xml`，debug 配置里有同样一段）；换证书要先发一个信任新证书的版本，服务器上的 `~/ustc-scheduler-update/tls/` 不能删。

### debug 专用部分

- `app/src/debug/`：`DeviceChecks` instrumentation 及各阶段检查类；`debug_network_security.xml` 只对 127.0.0.1 放行明文，用于 `adb reverse` 到电脑上的假 AI/Jev 服务（`scripts/test-triage-device.py`）。release 禁止明文 HTTP。
- 只有 debug 版接受 `cn.edu.ustc.scheduler.fixture` 的通知，来源标成“调试通知（模拟消息）”。
- 后台任务的检查是 `scripts/test-background-device.py`（阶段 `background_status`、`background_seed_campus`、`background_unseed_campus`）。合成校园凭据只在设备上没有校园登录时写入，清理时只删它；AOSP 会在监听断开约 10 秒后自己重绑一次，脚本靠通知服务的日志区分是不是后台任务重连的。
- debug 版默认不检查更新（`BuildConfig.UPDATE_BASE_URL` 为空），真机检查不会被更新弹窗挡住；要测更新时用 `-PupdateDebugBaseUrl=http://127.0.0.1:<端口>/` 构建。
- 真机检查只创建、只清理合成来源的任务（“自动测试”“调试通知（模拟消息）”“蜗壳 · 测试通知”），按本轮 UUID 定向删除，绝不批量删除用户数据。新增合成来源时要同步更新 `DeviceChecks` 里 `cleanup` 的来源白名单；会改用户设置的脚本要先备份、结束时恢复（参考 `triage_backup` / `triage_restore`）。

## Windows 上的注意事项

- Python 脚本解码 adb 输出要显式 `encoding='utf-8'`（中文 Windows 默认 GBK），终端设 `PYTHONIOENCODING=utf-8`。
- Git Bash 里 `adb shell ... /sdcard/...` 前加 `MSYS_NO_PATHCONV=1`；Python 找不到 adb 时给通知脚本加 `--adb`。
- `gradlew clean` 删不掉 `lint-cache` 时先 `./gradlew --stop`。

## 文档约定（docs/README.md）

- 开发记录写进 `docs/log/<当天日期>.md`，按版本分节；架构变化同步更新 `docs/architecture/`，模块接口变化同步更新 `docs/modules/` 里对应文档，需求验证状态在 `docs/testing/acceptance.md`。
- 只把真正跑过的写成“通过”，没测的明确写“未验证”；失败的运行也要记下以及怎么解决的。
- `artifacts/` 不进版本库，证据只写文件名（如 `artifacts/device-0.2.0-core.log`），不写链接。
- 不记录真实群号、群名、成员、聊天原文和密钥。
