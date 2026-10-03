# USTC Scheduler · 蜗壳日程

面向校园群通知的 Android 日程助手：把可读取的通知文字整理成待办与截止日期，生成每日计划和复盘，并提供本地沟通参考、手动云分析与可选实时云建议。

当前交付为原生 Java Android 开发版 **`0.1.5` / versionCode `6`**，主应用 debug/release、fixture debug 与 lint（**0 errors / 18 warnings**）已通过，APK hash 核对及主应用/fixture 手机安装成功；真实 QQ 指定文字聊天的浮层正文已通过，深层 fixture 72 条回归通过。旧版通知、提醒和单元测试保留原版本归属，不自动称为新版重测。最低 Android 8.0（API 26），目标 API 35，安装后可独立运行。编译与最低版本声明不证明所有机型和客户端兼容，范围见 [验收矩阵](docs/acceptance.md)。

已在 **P780、Android 11 / API 30** 验证合成通知到真实日历、去重、任务与分享 UI、日历撤权恢复、提醒和测试聊天浮层。另已通过短时强制 Doze 中的真实提醒，以及 2026-10-03 **真实 00:00** 配置时刻的两类计划通知。`0.1.4` 的 [只读事后回查](artifacts/daily-morning-0.1.4.log) 还确认默认早间通知于当日 **08:00:01.661** 送达，标题、本地规则标签和 PRIVATE 可见性正确；未比较完整任务正文或连续观察整夜/Doze，默认 21:00 仍待验。项目专用 **Android 15 / API 35 模拟器** 已通过 core、完整 UI、模型 64 条内存契约与浮层 65 条断言。上述合成和模拟器检查未使用真实客户端消息或真实云模型；真实 QQ 结果在下方单列。

API 35 模拟器另已通过 22 条关屏/唤醒断言：关屏实际移除浮层，唤醒后恢复并清理；该设备无安全锁且唤醒时已未锁定，不代表安全锁或解除锁定回调验证。**0.1.2 在该新建模拟器上的真实重启提醒已通过**：测试前已授予精确闹钟权限，重启后未打开 MainActivity、未运行 instrumentation 就收到本 UUID 的真实提醒，随后核对任务/日历并清理。

**P780 / API 30 的真实系统通知总开关恢复已通过**：在已解锁手机的 Android 设置中关闭再恢复本应用总开关，确认禁止期间不记已提醒；恢复后仅由同一个主界面的 `onResume` 重排，收到真实未来到期提醒并清理本轮任务。该路径在 `0.1.2` 首次验证，并由 `0.1.3` [实际设置复跑](artifacts/notification-settings-0.1.3.log) 再次通过；历史 AppOp 诊断失败仍保留，二者不是同一机制。自然长时间省电、有安全锁 USB 手机的重启、真实微信及真实云模型仍待验证；真实 QQ 指定通知的成功范围见下文。

## 当前功能

`0.1.4` 已完成 **QQ 9.3.60 / P780 API 30 的一条真实指定新通知 → 唯一任务 → 系统日历** 验证：截止为 2026-10-04 18:00，独立日历和提前 15 分钟提醒行正确，未等待实际响铃。见 [实际 QQ 结果](artifacts/qq-real-0.1.4.log) 和 [只读日历核验](artifacts/qq-calendar-live-0.1.4.log)。测试任务已通过正常界面删除、临时通知设置恢复，QQ 消息未删除；不外推其他群通知样式、客户端版本或微信。

`0.1.5` 已在同台手机的 QQ 9.3.60 指定文字聊天中验证浮层入口、时限提示、展开卡片及指定正文，本地规则标签正确且云按钮禁用；返回“今天”后浮层消失。修复包含深度上限 32、请求系统原先省略的非重要节点，以及跳过编辑框整个子树；仍限制 220 个节点，只把可见节点的 text 作为正文。[真实 QQ 浮层记录](artifacts/qq-chat-live-0.1.5.log) 与 [fixture 72 条回归](artifacts/overlay-0.1.5.log) 分别保存。真实 QQ 的草稿、密码、复制未单独操作，微信和真实云仍待验。设置页也已补齐 QQ 客户端内两个通知选项的指引。

`0.1.1` 修复了恢复任务后漏提醒、早晚通知打开错误页面、旧通知重新生成已删除任务的问题。数据库升级保留原任务和日历删除队列；自动通知删除记录持续生效，明确的手动导入仍然可用。新增的权限恢复、批量通知、浮层和界面验证见 [后续真机验证](docs/extended-validation.md)。

`0.1.2` 的生产变更是串行执行早晚提醒重排，避免用户修改提醒小时与接收器同时调度时，旧时刻覆盖新设置。新版本构建、静态检查及 API 35 的两类广播通知生成已通过；常规生成检查不等于所有并发交错均已覆盖，旧版日志也不自动变成新修复的证明。

`0.1.3` 修复三项问题：“已完成初稿，请明天提交终稿”等前置完成背景不再使新任务漏提取，适用对象条件仍保留；恢复提醒时重新读取任务现状，并与修改、完成、删除及通知发送互斥，避免旧快照覆盖新提醒；手动分析已展开的旧片段后，被取消的当前片段实时请求仍能按原节流规则恢复。本地回归已通过 193 条核心断言、23 条节流、14 条聊天规则及 11 条地址检查，未连接真实模型。[0.1.3 设备回归](artifacts/device-0.1.3.log) 还实查跨存储实例的完成/删除/恢复/发送竞争，旧截止不提醒、新截止由真实闹钟提醒，通知和日历均为最新任务状态。

| 模块 | 已实现行为 |
| --- | --- |
| 信息提取 | 监听 QQ、微信实际发出的通知；本地规则提取任务和常见中文日期；按来源、标题、原文和截止时间去重。支持粘贴文字、系统分享和选中文字后处理。 |
| 日程管理 | 手动新建、编辑、完成、恢复、删除；显示截止倒计时、来源、原文及解析说明；SQLite 本地保存。 |
| 日历与提醒 | 授权后创建独立“蜗壳日程”本地日历；同步任务及提醒。App 默认提前 15 分钟提醒，导入时不足 15 分钟则在截止时提醒。 |
| 每日安排 | 根据已记录任务生成优先清单；默认 08:00 早间计划、21:00 晚间复盘，可修改小时。复盘根据实际标记的完成时间统计。 |
| 沟通辅助 | 应用内粘贴分析；可选 QQ/微信聊天页面浮动入口，读取当前可见文字。输出可能意图、紧急线索、行动建议与回复参考。用户决定是否复制、修改和发送。 |
| 可选云分析 | 用户配置兼容 Chat Completions 的 HTTPS 服务、模型名称和密钥。只开启云服务时手动点击上传；另开启实时云建议后，自动分析白名单聊天页面的稳定可见片段。两个开关默认均关闭。 |

通知提取、每日安排和默认沟通分析均为本地规则，**不等同于大模型分析**。云模型用于沟通片段分析；实时模式只处理当前白名单聊天页面的可见文字，不会补读全部群消息或代发回复。

## 构建与安装

当前最终开发包：[USTC-Scheduler-0.1.5-debug.apk](artifacts/USTC-Scheduler-0.1.5-debug.apk)，SHA-256：`680bd76ceacb31ac40c6cb09f39f4ee60580337d582cdd6504dc802b48f1a110`。[构建日志](artifacts/build-0.1.5.log) 中主应用 debug/release、fixture debug 与 lint 成功；[安装日志](artifacts/phone-0.1.5-install.log) 确认两包 Success、主应用实际 0.1.5/code 6。该 hash 属于包含全部浮层修复的最终包；仅改深度的中间构建另存，不作为当前交付。

0.1.4 历史开发包：[USTC-Scheduler-0.1.4-debug.apk](artifacts/USTC-Scheduler-0.1.4-debug.apk)；SHA-256：`2dc39a3a9c4ac2be6a85f7af7ddae66e4d82582a4a3bd6f6d103924086fdb3ce`。[构建记录](artifacts/build-0.1.4.log) 中主应用 debug/release 与 lint 成功，fixture 未重建。[USB 安装记录](artifacts/phone-0.1.4-install.log) 为 Success，实际版本 0.1.4/code 5；无障碍 Bound、通知监听已连接、自动导入开启、云双开关关闭、早晚时刻为 08:00/21:00。[设置入口验证](artifacts/notification-guide-0.1.4.log) 通过，未在此入口验证中修改第三方通知频道。

0.1.3 历史开发包：[USTC-Scheduler-0.1.3-debug.apk](artifacts/USTC-Scheduler-0.1.3-debug.apk)；SHA-256：`86e9e91f318cab998d3cf7181648154a61bcc635bec22370f6fd6f099d62d3d9`。[构建记录](artifacts/build-0.1.3.log) 中 debug/release、fixture 和 lint 成功，[USB 安装记录](artifacts/phone-0.1.3-install.log) 为 Success，并核对版本 0.1.3/code 4。[设备回归](artifacts/device-0.1.3.log) 四阶段均 code -1；[收尾状态](artifacts/phone-0.1.3-services.log) 确认原授权保留、无障碍 Bound、通知监听已连接、自动导入开启、云双开关关闭。

保留的上一版开发包：[USTC-Scheduler-0.1.2-debug.apk](artifacts/USTC-Scheduler-0.1.2-debug.apk)；SHA-256：`7d51d8ec1178f4f56c263e8e39a2445c66b770a4e1d71f38b9fbf3ec9f2d32e0`。其构建与 lint 记录见 [build-0.1.2.log](artifacts/build-0.1.2.log)。

[USB 手机安装记录](artifacts/phone-0.1.2-install.log) 确认版本 0.1.2/code 3 安装成功，原通知监听与无障碍连接已恢复、无障碍处于 Bound；原早晚 08:00/21:00、云双开关关闭状态已保留。当次没有解锁或修改安全锁；后续手机已解锁，完成上述真实系统通知设置验证。尚无 USB 手机重启证据。

已保留的 `0.1.1` 历史开发包：[USTC-Scheduler-0.1.1-debug.apk](artifacts/USTC-Scheduler-0.1.1-debug.apk)，SHA-256：`382aa19480c8c5c2718223f9791953ebe0847bbc6837bb9b596bf13209d82720`。该值仅属于这个旧版交付文件，不用于后来加入调试检查的构建或 `0.1.2`。开发包使用调试签名，正式发布仍需发布签名配置。

需要 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 和 Platform Tools（含 ADB）。Gradle Wrapper 使用 Gradle 8.11.1，Android Gradle Plugin 为 8.9.2；首次构建需要下载依赖。Android Studio 可以打开本仓库，也可以在仓库根目录执行：

```bash
# 将此路径替换为你电脑上的 Android SDK 路径；local.properties 不提交版本库。
printf 'sdk.dir=/absolute/path/to/android-sdk\n' > local.properties

./gradlew assembleDebug
```

主应用 APK：`app/build/outputs/apk/debug/app-debug.apk`。由于工程同时包含测试 fixture，根任务也会构建它；只构建主应用可用 `./gradlew :app:assembleDebug`。

连接已授权 USB 调试的手机后安装并启动主应用：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n cn.edu.ustc.scheduler/.MainActivity
```

Android Studio 与 `gradlew.bat` 可用于 Windows 构建；规则测试使用 Bash，设备检查使用 Python 3。正式发布还需要独立的签名和发布配置，调试 APK 用于开发与比赛演示。

## 第一次使用

1. 打开“今天”，可先用“记录任务”或“粘贴通知”离线体验；粘贴提取会先展示预览，再确认保存。
2. 在“设置 → 读取群通知”中打开系统通知使用权，并开启“自动提取通知中的任务”。通过下方 QQ/微信通知设置入口检查系统总开关及“普通消息”等频道；QQ 客户端“设置 → 消息通知”中的“系统消息通知”和“通知显示消息预览”也需允许，目标群需能发出带正文的通知。无需扫码登录 QQ/微信，不会替换现有登录。
3. 打开“系统日历”并授予读写权限，应用会补写现有任务。再次点开已授权的“系统日历”可重新同步，并重试此前因权限不足而未删除的日历事件。
4. 打开“日程与每日提醒”；Android 13+ 需要通知权限。Android 12+ 如需精确提醒，还需打开“准时提醒”的特殊权限。系统省电设置可能影响后台运行，可从设置页进入本应用系统设置调整。
5. 需要聊天浮层时，同时打开“显示聊天辅助入口”和系统中的本应用无障碍服务。进入具有可识别输入框的 QQ/微信聊天页后显示入口；点击分析，拖动调整位置，长按收起状态的入口可关闭辅助功能。

权限可按需要开启：不授予通知读取，仍可手动记录、粘贴和分享；不授予日历权限，任务仍会保存在应用内。无障碍服务用于可见聊天文字和浮层，与群通知读取是两项独立权限。

## 可选云模型配置

在“设置 → 配置模型服务”填写服务商提供的 HTTPS 地址、模型名称和 API 密钥。支持完整的 `/chat/completions` 地址，也支持自动补上该路径的服务基础地址。没有内置账号、密钥或免费额度，用户需自行配置所选服务。

“启用云模型服务”和“聊天界面实时云建议”两个开关默认均关闭。只打开前者时，可在“沟通”页面点击“云模型分析”，或在浮层中检查片段后点击上传按钮；不会自动上传。提交的文字会发往配置的服务，可能按该服务规则计费。

同时打开两项、完成接口/模型/密钥配置，并开启聊天辅助和无障碍服务后，QQ/微信当前可见文字会在稳定 3 秒后自动分析，自动请求至少间隔 30 秒，同一当前片段不会重复上传。文字变化、离开聊天、锁屏、关闭功能或修改配置会取消旧自动请求；结果完成后入口显示“AI建议就绪”。已展开的卡片保持原片段，后台结果不会悄悄替换它。自动调用失败继续显示本地规则，同一片段不反复重试，可手动发起分析。

云分析不会读取完整聊天历史或自动发送回复。密钥保存在应用私有存储中，不写入日志；应用禁用备份与配置迁移。关闭云开关、修改配置或离开聊天界面会取消未完成请求，但已发送到服务的内容不能撤回。实时模式的调度策略已有本地测试，真实服务与真实聊天页面的自动调用仍待验证。

## 已知边界

- **通知不是聊天历史接口。** 群免打扰、通知正文隐藏、消息折叠、正在前台聊天等情形都可能导致正文不可获取；当前不会补读历史聊天、语音、图片或附件内容。
- 日期提取是规则。日期明确但未给时刻时暂设为当日 23:59，并在备注中说明；缺少日期、无效日期、重复周期或时间歧义会保留为“待确认”。延期通知不会自动定位并覆盖原任务，需核对旧日程。
- 浮层依赖 QQ/微信的无障碍节点。自绘页面、语音输入状态或不同客户端版本可能无法识别；仍可在应用内粘贴文字分析。规则和模型都不能确定他人的真实意图。
- 本应用提醒与系统日历提醒是两套渠道，可能分别发出通知。没有精确闹钟权限时使用系统非精确调度；强行停止应用、省电策略或关机可能影响提醒。
- 日历同步以本应用记录为准，未实现系统日历编辑结果的反向同步。本地任务和设置没有云同步；卸载前应自行保存需要保留的信息。
- 目前不能以 fixture、规则测试或编译检查替代真实 QQ/微信、真实模型服务、重启及长期后台测试；详见验收矩阵。

## 测试

规则测试不需要手机；聊天服务地址测试需要 SDK 的 `android.jar`，不会请求网络或使用密钥：

```bash
bash scripts/test-core.sh
bash scripts/test-chat.sh
./gradlew :app:lintDebug
```

`test-chat.sh` 按 `local.properties`、SDK 环境变量或本项目 `.tools/android-sdk` 查找 API 35 的 `android.jar`；也可显式设置 `ANDROID_JAR`。它运行聊天规则、地址校验和实时请求节流策略，不证明云端服务可用。

0.1.3 已执行的 [193 条核心断言](artifacts/core-0.1.3.log)、[聊天 14/11/23 条检查](artifacts/chat-0.1.3.log) 和设备编排脚本的 [87 条本地模拟测试](artifacts/device-script-tests-0.1.3.log) 均通过，保留为历史基线，没有另列 0.1.4/0.1.5 的复跑证据；它们不替代真实设备或模型服务执行。

`fixture` 是独立的**测试通知/聊天页面应用**，包名 `cn.edu.ustc.scheduler.fixture`。主应用仅在 DEBUG 构建接受它，来源显示为模拟消息；测试界面不冒充真实 QQ/微信。

```bash
./gradlew :fixture:assembleDebug
adb install -r fixture/build/outputs/apk/debug/fixture-debug.apk
```

安装主应用与 fixture，开启所需权限后，可执行以下真机检查。把 `SERIAL` 替换为 `adb devices` 列出的设备序列号。外部通知脚本需要 Python 3，不会授予权限或修改设置：

```bash
python3 scripts/test-notification-device.py -s SERIAL
python3 scripts/test-notification-batch-device.py -s SERIAL
python3 scripts/test-reopen-device.py -s SERIAL
adb -s SERIAL shell am instrument -w -e phase core cn.edu.ustc.scheduler/.DeviceChecks
adb -s SERIAL shell am instrument -w -e phase ui cn.edu.ustc.scheduler/.DeviceChecks
adb -s SERIAL shell am instrument -w -e phase alarm cn.edu.ustc.scheduler/.DeviceChecks
adb -s SERIAL shell am instrument -w -e phase daily cn.edu.ustc.scheduler/.DeviceChecks
adb -s SERIAL shell am instrument -w -e phase model cn.edu.ustc.scheduler/.DeviceChecks
python3 scripts/test-device.py -s SERIAL --phases ui reminder_lifecycle import_deletion
```

这些检查会创建带“自动测试”或“调试通知（模拟消息）”来源的任务、日历事件及通知，并在结束时清理其任务。外部通知脚本先验证接收、重复和闲聊反例，再调用设备端日历核验和限定 ID 的清理；不在 instrumentation 运行期间等待通知，因为它可能暂停通知监听服务。通知检查还需要 fixture 的通知权限。

`test-reopen-device.py` 会强行停止主应用，再重新打开并等待本次测试 UUID 的真实提醒；结果见 [强停重开日志](artifacts/reopen-device.log)。它只证明重开后恢复提醒，不证明强停期间能提醒、手机重启恢复或 Doze 表现。此 P780 的强停操作还会关闭系统无障碍授权；instrumentation 也可能打断服务连接。测试后应在设置页分别检查授权与已连接状态，必要时重新开启无障碍服务。提醒恢复通过不代表聊天辅助等全部后台服务自动恢复。

`ui` 通过实际界面操作验证任务与分享流程；`daily` 直接触发处理逻辑，不能证明已经跨过真实早晚时间。`model` 使用假密钥与内存 HTTPS 连接，不访问真实模型。首版 [设备检查日志](artifacts/device-final.log)、[合成通知日志](artifacts/notification-final.log) 与 [构建日志](artifacts/build-final.log) 保留为 0.1.0 基线；较新的 [schema 3 UI](artifacts/device-ui-v3.log)、[日历权限恢复](artifacts/calendar-permissions-v3.log)、[API 35 检查](artifacts/device-api35.log) 和 [API 35 浮层](artifacts/overlay-api35.log) 分别记录其版本与设备范围。不要将合成通知链路称为真实 QQ/微信联调通过。

日历撤权恢复检查为 `python3 scripts/test-calendar-permissions-device.py -s SERIAL`。它要求两项权限原先均已授予，会短暂撤销并在结束时恢复，验证本地操作、删除补偿与补同步。浮层检查使用独立 fixture instrumentation，操作步骤和范围见 [说明](docs/overlay-device-checks.md)。不要在这些自动检查运行期间编辑任务或复制其他内容。

真实 QQ 首次消息已在聊天界面可见，但当时没有系统通知或自动导入；随后开启客户端内系统消息通知与正文预览，用户重发后成功。不能把结果归因于单一开关，也不能将首次未发系统通知解释为解析器故障。Android 总开关、普通消息频道、QQ 客户端系统消息通知和正文预览现均按记录恢复关闭，`restore_required=false`；[清理记录](artifacts/qq-live-cleanup.log) 确认测试任务正常 UI 删除、无待删除队列或该任务闹钟引用；删除后未直接再查 Calendar Provider。QQ 消息保留、云始终关闭。只读 `verify_requested_calendar` 本次 PASS/code -1，详见 [后台验证记录](docs/background-validation.md)。

本机曾在主应用 instrumentation 后出现通知监听已连接但没有收到新回调的测试状态。重新连接本应用已授权的通知读取后，升级版的 [批量通知复测](artifacts/notification-batch-v3-rebound.log) 通过；此前的失败日志也保留。需要结合实际通知处理记录判断链路，不能只看授权开关。

补充后台检查见 [后台验证记录](docs/background-validation.md)。这些检查会短暂修改测试状态并恢复，须单独执行：

```bash
python3 scripts/test-doze-device.py -s SERIAL --report artifacts/doze-device.log
python3 scripts/test-device.py -s SERIAL --phases daily_clock --report artifacts/daily-clock-device.log
# 仅在整点测试中断、存在待恢复记录时执行：
python3 scripts/test-device.py -s SERIAL --phases daily_clock_restore --report artifacts/daily-clock-restore.log
```

`daily_clock` 只在下个真实整点前 15 秒至 15 分钟运行，本轮两类计划均临时设为 00:00 后通过；默认 08:00 已由 0.1.4 事后回查确认实际送达，默认 21:00 仍待验；回查不代表整夜连续监测或完整任务正文核对。Doze 检查保持屏幕开启、强制 deep IDLE 后核对本 UUID 真实提醒，再解除强制状态。两者不证明自然长时间省电或重启。API 30 的 AppOp 诊断没有让 `canNotify` 变为 false，失败日志保留；后续基于已观察到的 Android Settings 总开关另行验证并通过，详见 [后台验证记录](docs/background-validation.md)。手机安全锁未修改或绕过。

另有独立 [真实重启日志](artifacts/reboot-emulator.log)：仅限本轮无安全锁且已授予精确闹钟权限的 API 35 新建模拟器，实际 boot_id 变化、原用户解锁，在手动启动应用或任何重启后 instrumentation 之前收到提醒，之后才核对持久数据并清理。USB 安全锁手机没有执行该测试，不能据此宣称所有真机重启恢复通过。

## 代码与说明

- `app/src/main/java/cn/edu/ustc/scheduler/`：界面、任务、通知、日历、提醒、规则和沟通模块。
- `app/src/debug/`：仅调试版包含的真机检查。
- `fixture/`：独立测试应用。
- `tests/`、`scripts/`：规则测试与运行入口。
- [项目原计划](plan.md)、[实现接口](docs/architecture.md)、[提取与安排规则](docs/core-rules.md)、[平台集成](docs/platform-integration.md)、[聊天辅助](docs/chat-assistant.md)、[验收矩阵](docs/acceptance.md)。
