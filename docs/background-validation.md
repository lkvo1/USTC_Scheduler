# 后台与通知恢复验证

本文分别记录 P780 / Android 11 / API 30 真机与项目专用 Android 15 / API 35 模拟器的已执行结果。短时合成测试不替代真实 QQ/微信、真实云模型、自然长期省电或其他机型验收；API 35 真实重启结果也不外推到有安全锁的 USB 手机。

## 0.1.4 通知设置入口与真实 QQ 联调状态

[build-0.1.4.log](../artifacts/build-0.1.4.log) 中主应用 debug/release、lint 成功，0 errors / 18 warnings；fixture 未重建。[安装记录](../artifacts/phone-0.1.4-install.log) 确认 P780 为 0.1.4/code 5，无障碍 Bound、NLS connected、自动导入开启、云双开关关闭、早晚时刻 08:00/21:00。[通知说明验证](../artifacts/notification-guide-0.1.4.log) 实际通过设置说明和 QQ/微信对应系统页面入口，没有在入口验证中修改第三方频道。本页此前的提醒、Doze 和重启结果保留原版本，不称为 0.1.4 重新测试。

真实 QQ 联调准备另发现原通知总开关与普通消息频道均关闭，已临时开启；原状态记录在本地 `artifacts/qq-settings-recovery.json`，当前 `restore_required=true`，尚待恢复。开始前与临时开启后截图分别位于本地 `artifacts/qq-notifications-before.png`、`artifacts/qq-notifications-test-enabled.png`。截至 2026-10-03 12:22 手机再次被安全锁锁定，已请求用户解锁并发送指定消息；真实测试标记仍未观察到。通知监听连接不能代替实际接收证据，也不证明 QQ 消息已进入任务和日历。文档不保存群聊标识、成员或聊天内容。

联调收尾应依据恢复记录，在 QQ 自身系统通知设置中恢复原总开关及普通消息频道状态，再核对并更新恢复记录；不能用本应用的通知开关或 AppOp 查询代替 QQ 实际设置。新增 `verify_requested_calendar` 只读检查明确指定的真实导入任务及测试标记，目前没有正向执行结果；不以此实现代替待验的真实接入链路。

## 已确认：0.1.4 默认 08:00 早间通知事后送达证据

[daily-morning-0.1.4.log](../artifacts/daily-morning-0.1.4.log) 记录 P780 / API 30 的只读活动通知快照：0.1.4 最后安装更新时间为 **2026-10-03 01:23:48**，于当日 **12:22:33** 回查到本应用 `daily:morning`，创建时间为 **08:00:01.661**。标题匹配、本地规则标签存在，通知可见性为 PRIVATE。采集仅用只读 dumpsys，没有发送广播、改系统时钟或修改提醒小时。

这证明默认 08:00 早间通知当日实际送达；未核对完整任务正文，也没有连续监测整夜或 Doze，不能外推长期后台可靠性。默认 21:00 晚间通知仍待验。安全锁只记录状态，不引用私人锁屏截图。

## 已通过：短时强制 Doze

[doze-device.log](../artifacts/doze-device.log) 已执行通过；对应恢复元数据为本地 `artifacts/doze-device.json`，最终记录 `status=passed`、`reminder_observed_in_idle=true`、`force_released=true`、`task_cleaned=true`、`recovery_required=false`。

本次实际顺序：

1. 确认初始未强制 idle、屏幕开启，保存 idle、电池和服务授权元数据。
2. 创建本轮唯一 UUID 的合成任务，截止为约 25 秒后，实查对应系统日历。
3. 保持屏幕开启，进入并确认 `force=true`、`deep=IDLE`；进入时本轮通知尚未出现。
4. 每次查询通知前后均核对仍为强制 deep IDLE，仅在内存匹配本包及本轮 `task:UUID` 的活动通知，实际收到真实提醒。
5. `finally` 执行 `unforce`，确认 `force=false`、`deep=ACTIVE`，并定向清理本轮任务、日历事件和提醒。

该检查没有重启、关屏、修改安全锁、模拟拔电、更改电池、加入省电白名单或更改服务授权。它证明本设备在本次短时强制 IDLE 中送达了一条合成提醒，不证明自然进入 Doze、数小时省电、厂商进程清理、配额耗尽或手机重启后的结果。

运行方法：

```bash
python3 scripts/test-doze-device.py -s SERIAL --report artifacts/doze-device.log
```

必须明确设备序列号或 `ADB_SERIAL`，手机已解锁且屏幕开启，应用已有所需日历和通知权限。初始已经强制 idle、屏幕关闭、准备阶段太慢或提醒提前出现时，脚本拒绝将其判为通过；不会尝试关屏或模拟拔电。不要同时操作其他测试。

## 已通过：API 30 实际系统通知总开关关闭后恢复

**0.1.3 / code 4 已再次通过**：[notification-settings-0.1.3.log](../artifacts/notification-settings-0.1.3.log) 最终 `RESULT: PASS`，[设备端输出](../artifacts/notification-settings-0.1.3-output.log) 为 code -1。同样操作真实 Settings 总开关，没有写 AppOp：关闭后实际 canNotify=false、失败发送不记已提醒，恢复后仅由同一 MainActivity.onResume 重排，再等待真实 AlarmManager 送达。本轮唯一 UUID `711012a0-9294-47a6-ae87-bc0258b99bd5` 已定向清理，原开关、通知和测试设置恢复。

新版 [device-0.1.3.log](../artifacts/device-0.1.3.log) 的 core、reminder_snapshot、reminder_lifecycle 与平台预检也均 PASS/code -1：跨存储实例完成/删除与恢复/派发竞争后无遗留通知、标记或 PendingIntent；旧截止不提醒，新截止由真实闹钟提醒，通知/标记及日历时间为最新值。[收尾服务检查](../artifacts/phone-0.1.3-services.log) 确认原授权保留、无障碍 Bound、通知监听连接、自动导入开启、云双开关关闭。这些测试不包括真实 QQ/微信接入。

首次通过记录保留：P780 / Android 11 已解锁后，使用 **0.1.2 安装包**完成真实 Android Settings 总开关验证。[notification-permissions-settings-device.log](../artifacts/notification-permissions-settings-device.log) 最终 `RESULT: PASS`，[设备端输出](../artifacts/notification-permissions-settings-device-output.log) 为 `INSTRUMENTATION_CODE: -1`。实际操作的是经截图确认的本应用通知总开关，没有写 AppOp；[开始前截图](../artifacts/notification-settings-run-before.png) 和 [关闭后截图](../artifacts/notification-settings-run-denied.png) 保留为现场证据。

0.1.2 首轮使用唯一合成任务 `b5adf278-ac85-4dc6-90e0-e9dbafd7dacf`，两版实际验证顺序相同：

1. 保持同一个 MainActivity 实例并退到后台，在系统设置中关闭原先开启的通知总开关，设备端确实观察到 `canNotify=false`。
2. 移除合成任务的初始提醒，触发一次 Receiver 并等待处理结束；确认禁止期间没有本轮活动通知，也没有写入“已提醒”标记。
3. 将总开关恢复为原先开启状态，回到原 MainActivity；检查实例没有重建，只依赖既有 `onResume` 路径重新安排未来任务，恢复阶段没有直接调用调度器或重新保存任务。
4. 等待真实 AlarmManager 到期并查询到本 UUID 提醒；定向清理任务，恢复原通知和测试设置，总开关保持原先开启状态。

0.1.2 设备端原编译提示仍写“恢复原 appop”，但操纵方法以宿主记录及截图为准，实际为 Settings 总开关；0.1.3 源码及复跑输出已将提示改为“恢复原通知设置”。本轮证明该 API 30 手机的通知总开关恢复路径，不能外推 Android 13+ 运行时通知权限、不同机型或真实 QQ/微信接入。

第一次手动往返操作超过测试的 20 秒握手窗口，[失败输出](../artifacts/notification-permissions-settings-device-raw.log) 保留，开关已恢复且无本轮残留。之后按已观察的控件位置连续操作并取得上述 PASS。早先读取设置页曾受手机自动安全锁屏阻塞；该阻塞已在本轮解锁后解除，没有修改或绕过安全锁。

### 历史 AppOp 诊断失败

[首次诊断](../artifacts/notification-permissions-device.log) 失败于未达到 `restore` 阶段；随后 [白名单诊断复测](../artifacts/notification-permissions-device-diagnostic.log) 明确定位到 `step=deny` 后“等待超时：canNotify 实际变为 false”，code 0。两次均恢复原 `default` 模式并清理本轮 UUID，日志保留，不覆盖。

`test-notification-permissions-device.py` 仍是 API 30 AppOp 诊断入口。它只修改 `POST_NOTIFICATION` 模式；在本机没有触发 `canNotify=false`，未进入恢复验证，不能将该脚本等同于上述真实 Settings 操作。原诊断运行方式如下，另取报告名避免覆盖旧证据：

```bash
python3 scripts/test-notification-permissions-device.py -s SERIAL --report artifacts/notification-permissions-device-diagnostic-new.log
```

诊断只输出固定步骤/断言、已知错误类别及数值 instrumentation code，不复制任意设备正文。Android 11 的 [NotificationManagerService 源码](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-11.0.0_r1/services/core/java/com/android/server/notification/NotificationManagerService.java#L3098) 中，`areNotificationsEnabledForPackage()` 查询包的通知 importance，单独修改 AppOp 不足以保证总开关实际关闭。失败有受控超时及 code 0，事件核验没有观察到 AppOp 直接杀死本应用或本应用崩溃的依据。该历史诊断失败与后续真实总开关通过分别记录。

## 已通过：真实 00:00 配置时刻的早晚通知

[daily-clock-device.log](../artifacts/daily-clock-device.log) 在 **2026-10-03 00:00（Asia/Shanghai）** 实际通过，`INSTRUMENTATION_CODE: -1`。本轮 `configured_hour=0`、`target_epoch_ms=1790956800000`：系统时钟未修改，也没有直接广播提醒；真实 AlarmManager 发出了两类通知，发布时间不早于该整点，标题及正文与发出日期的本机计划均已核对。

测试前早晚小时键均不存在，对应默认 08:00 / 21:00。本轮结束后恢复键原先不存在的状态、重新安排原时刻的后续提醒并恢复原通知。运行方法：

```bash
python3 scripts/test-device.py -s SERIAL --phases daily_clock --report artifacts/daily-clock-device.log
```

只能在下个真实整点前 15 秒至 15 分钟内运行。检查先将原小时设置及键是否存在持久保存在 `daily_clock_check_recovery`，保留原通知于设备内存，然后将两类计划暂时配置为下个整点，通过正常调度等待真实系统时钟经过该时刻。

恢复时先等待通知接收器队列里的工作结束，再恢复小时设置和重排，避免本轮接收器尚未完成的后续调度覆盖已恢复的时刻。成功后清除恢复记录；有未完成记录时拒绝开始新一轮测试。

这证明本次将早晚两类通知都设为真实 00:00 时的送达与内容一致，不证明自然长时间后台状态。后续 0.1.4 默认 08:00 已有上述事后送达回查，未比较完整正文或连续监测整夜；默认 21:00 仍待验。

## 已通过：API 35 无安全锁关屏与唤醒

[screen-api35.log](../artifacts/screen-api35.log) 为 22 条断言 PASS、code -1。新 AVD 初始亮屏且无安全锁；实际关屏后 `isInteractive=false`，WindowManager 中的本应用浮层窗口已移除，唤醒后合成 fixture 浮层重新出现，最后清理并恢复亮屏主应用。

唤醒时设备已未锁定，没有调用 `requestDismissKeyguard`，因此没有验证其回调分支，也不证明真实安全锁、真实 QQ/微信或 USB 手机的锁屏行为。独立 [overlay-api35.log](../artifacts/overlay-api35.log) 的 65 条普通浮层断言通过，与这里的关屏检查分别记录。

## 已通过：0.1.2 / API 35 新 AVD 的真实重启提醒

[reboot-emulator.log](../artifacts/reboot-emulator.log) 已完整通过；本地 `artifacts/reboot-emulator.json` 最终记录 `status=passed`、`recovery_required=false`。仅限本轮新建、无安全锁的 API 35 AVD，运行 0.1.2 / code 3：

1. 更早的 [平台快照](../artifacts/platform-api35.log) 中精确闹钟权限为 false；本次重启测试前已授予并实查通知、精确闹钟、日历条件齐全，用户已解锁且 `secure_lock=false`。不能把早期 false 当作本次测试前提，也不宣称新安装默认获此权限。
2. 创建唯一 UUID 的合成任务和真实系统日历事件，截止延时 180 秒。
3. 执行一次真实重启，确认内核 boot_id 变化、`sys.boot_completed=1`、原用户 `RUNNING_UNLOCKED`。
4. **没有启动 MainActivity，也没有运行任何重启后的 instrumentation**，先观察到本包、本 UUID 的真实活动提醒，排除打开主界面后重排造成的假通过。
5. 之后才核对持久任务和 Calendar Provider 的标题/截止时间一致，并定向清理本轮任务。

运行入口为 `python3 scripts/test-reboot-device.py -s SERIAL --report artifacts/reboot-device.log`，必须显式指定设备；脚本拒绝初始未解锁、有安全锁或缺少通知/精确闹钟/日历条件的设备。会真正重启，应仅在允许中断的专用测试设备上运行。失败时先保留观察结果与恢复 JSON，依据本轮 UUID 做定向恢复，不能先启动主界面再把通知判为重启自动恢复。

收尾已将新 AVD 的精确闹钟 appop 恢复初始 `default`，[platform-api35-restored.log](../artifacts/platform-api35-restored.log) 实查 `exact_alarms=false`。模拟器已正常关闭释放内存，项目 AVD 文件保留。此恢复动作不改变前述“测试运行时已授予精确闹钟”的前提。

## 故障恢复与测试后的服务检查

测试影响本应用通知及短时设备 idle 状态。USB 断连、脚本中断或系统服务异常时，先恢复本轮改变的状态，再进行其他测试。

- Doze 脚本保存与日志同名的 `.json` 恢复记录，含本轮 UUID、原 idle/电池/服务授权元数据及恢复标志，文件权限为仅当前用户可读写。若已有 `recovery_required=true`，脚本拒绝覆盖。只在记录确认本轮尝试强制 idle 且尚未解除时执行 `adb -s SERIAL shell dumpsys deviceidle unforce`，再查询 `dumpsys deviceidle get force` 与 `dumpsys deviceidle get deep`，应分别为 `false`、`ACTIVE`。不要解除其他任务原先已存在的强制 idle。
- 历史 AppOp 诊断脚本的 `finally` 尝试恢复原 appop。若报告未恢复，按报告里的**原模式**执行 `adb -s SERIAL shell cmd appops set cn.edu.ustc.scheduler POST_NOTIFICATION 原模式`，再用同一命令的 `get` 查询确认。不能一律写 `allow`，原模式可能是 `default`。
- 合成任务清理失败时，只使用本次日志/恢复记录中的 UUID：`adb -s SERIAL shell am instrument -r -w -e phase cleanup -e task_ids 本轮UUID cn.edu.ustc.scheduler/.DeviceChecks`，同时要求 `PASS: cleanup` 和 `INSTRUMENTATION_CODE: -1`。没有得到可验证 UUID 时保留恢复记录，人工核对本轮合成记录，不枚举或批量删除其他任务。
- 真实 Settings 测试需在本应用设置页核对并恢复原总开关状态，不能用 AppOp 查询代替。设备端检查正常结束会恢复原活动通知和相关测试设置；设备进程异常终止时，不能只凭开关或 AppOp 恢复就声称原通知也已完整恢复。保留失败结果，检查本应用状态。
- `daily_clock` 的正常退出和异常路径均会恢复原小时设置并重排。若设备进程中断，执行 `python3 scripts/test-device.py -s SERIAL --phases daily_clock_restore --report artifacts/daily-clock-restore.log`，读取持久化恢复记录并恢复原时刻/键是否存在，重新调度后清除记录；要求 `PASS: daily_clock_restore` 与 code -1。接收器工作未结束或写入失败会保留记录供重试。原通知正文只在设备内存中，整个进程异常结束后不能声称原活动通知也已恢复；须另外核对，不将未完成测试记作通过。
- instrumentation 可能打断通知监听或无障碍连接。测试后按此前授权元数据检查本应用原有服务，只恢复此前已允许的授权/连接，不扩大授权范围。本设备已有“测试后重新连接原已授权通知监听，外部批量通知随后通过”的证据，见 [notification-batch-v3-rebound.log](../artifacts/notification-batch-v3-rebound.log)；这不是无条件后台自动恢复的证明。

## 尚未运行：有安全锁 USB 手机的真实重启

本轮只读预检确认手机存在安全锁，`secure=true`。重启后无法无人完成首次解锁，因此没有执行重启，也没有关闭、更换或绕过安全锁。需要用户能够完成重启后的解锁，才能验证实际重启、解锁、任务保留及后续提醒；当前只保留待验状态。

已有 [强停后重开证据](../artifacts/reopen-device.log)、短时强制 Doze 及无安全锁 API 35 AVD 重启均不能替代这台手机的重启验收。[phone-0.1.2-install.log](../artifacts/phone-0.1.2-install.log) 仅确认新版本安装、原服务重连/无障碍 Bound、08/21 小时及云双开关关闭状态保留；当次手机安全锁未改、未解锁，也没有重启。后续已解锁并通过上述实际通知总开关测试，但仍未执行该手机的重启。真实安全锁浮层清理、自然长期省电、真实 QQ/微信和真实云模型仍未由本页测试验证。
