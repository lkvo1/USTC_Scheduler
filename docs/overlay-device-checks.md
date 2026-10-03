# 独立 fixture 浮层真机检查

`OverlayChecks` 是 debug instrumentation，目标包为 **`cn.edu.ustc.scheduler.fixture`**。测试运行及结束不会主动停止主应用，也不更改系统无障碍授权；获取 UiAutomation 时使用 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`，以保留主应用已经绑定的服务。它只操作合成 fixture 和蜗壳主应用。

当前最终交付为 **0.1.5/code 6**。[overlay-0.1.5.log](../artifacts/overlay-0.1.5.log) 在 P780 / Android 11 返回 **72 assertions、PASS/code -1**，覆盖深层非重要正文和编辑框子树排除。早期 [overlay-device.log](../artifacts/overlay-device.log) 的 65 条及 API 35 的 65 条保留原版本归属。

另有 [qq-chat-live-0.1.5.log](../artifacts/qq-chat-live-0.1.5.log) 的真实 QQ 9.3.60 指定文字聊天检查：入口及时限提示、卡片展开、指定正文、本地规则标签及云按钮禁用通过，返回“今天”后浮层消失。真实 QQ 草稿、密码、复制未单独操作，不能用下面的 fixture 断言扩大范围；微信、锁屏及真实云模型仍待验。

## 运行前

- 安装主应用和 fixture 的 debug APK。release 主应用不接受 fixture 包作为聊天白名单。
- 手机已解锁，屏幕亮起；“显示聊天辅助入口”已打开，系统无障碍服务已授权且处于已连接状态。
- 确认主应用的 `cloud_enabled` 与 `cloud_live_enabled` 均为 false。本测试不读取或修改主应用私有配置，也不会点击云分析按钮；运行者应先确认云开关关闭。
- 本次在 fixture 前台时只在内存保留原始 `ClipData`，临时写入合成种子并验证回复复制，最后在 `finally` 恢复原始内容；原来没有内容时清空（Android 26/27 写为空文本）。测试不解析、不持久化、不打印原剪贴板内容。运行中不要进行其他复制操作。
- 若此前跑过主应用自身的 instrumentation 或强停测试，先确认聊天服务仍为已连接。此测试不会代替用户重新授权。

```bash
./gradlew :fixture:assembleDebug
adb -s SERIAL install -r fixture/build/outputs/apk/debug/fixture-debug.apk
adb -s SERIAL shell am instrument -r -w cn.edu.ustc.scheduler.fixture/.OverlayChecks
```

将 `SERIAL` 替换为当前测试手机的序列号。最终必须同时出现 `PASS: OverlayChecks ...` 和 `INSTRUMENTATION_CODE: -1`；中途的部分 `PASS` 行不能覆盖后续 `FAIL`。失败只输出阶段标签，不输出聊天节点树、剪贴板正文或其他应用内容。

## 检查内容

| 操作 | 成功判据 |
| --- | --- |
| 深层非重要正文与入口 | 实查正文、草稿和 password 深度 29，editable 子节点深度 30，合计 40 节点；正文 important=false。入口可展开，卡片包含合成 Alpha 并标注非 AI |
| 草稿子树排除 | 先确认 fixture 暴露带哨兵的 editable 节点及非 editable 子节点，再确认卡片不含父节点或子节点草稿；整个编辑框子树跳过 |
| 密码节点排除 | 先确认 fixture 暴露了非 editable、但 `isPassword=true` 的合成节点，再确认浮层不包含其哨兵 |
| 片段固定 | 卡片展开后，在 fixture 主线程把消息改为 Beta，等待超过服务的轮询/合并周期；卡片仍是 Alpha 和原分析 |
| 复制 | 从卡片解析“回复参考”，点击复制，断言剪贴板文本与该回复完全一致；卡片保持展开 |
| 收起与再次展开 | 收起恢复入口，重新点开后展示当前 Beta 片段，不再显示旧 Alpha |
| 拖动 | 对入口注入 650ms 拖动，位置变化，等待后入口仍存在且未被误关闭，再次点开仍成功 |
| 离页清理 | 只启动蜗壳 MainActivity，等待服务检查后浮层不存在，并再次确认没有重新出现 |

测试结束会恢复原剪贴板、清理 fixture 的合成草稿、关闭 fixture 页面并留下蜗壳主应用。它不会发送合成通知、不改 `PostReceiver`、不创建日程、不锁屏、不重启、不停止主应用、不点击系统设置。若测试进程被外部直接杀死，`finally` 无法运行，应将清理状态记为未验证。

UiAutomation 需要读取窗口列表。检查其他窗口时只查看窗口类型/焦点及根节点包名；只遍历 fixture 应用窗口和 `cn.edu.ustc.scheduler` 的 accessibility overlay。不会遍历真实 QQ/微信或其他应用的正文。所有获取的节点和窗口对象在读取后释放。

## 最终修复与真实客户端范围

真实 QQ 正文在深度 24，超过旧服务上限 20；同页完整树 133 节点可读到正文，而压缩树 47 节点不包含正文。最终服务采用深度上限 32 与 `flagIncludeNotImportantViews`，仍限制总量 220、仅收集白名单可见节点的 text，并跳过密码节点和 editable 整个子树。contentDescription 仍只用于输入框/搜索框识别，不加入消息正文。

只提高深度的中间版 `overlay-0.1.5-depth-only.log` 虽有 69 条通过，真实 QQ 仍未捕获正文；最终 72 条结果包含非重要节点与编辑框子节点条件，实际 QQ 正文也经独立视觉核对。两个版本不得混称为同一最终测试。最终 APK SHA-256 为 `680bd76ceacb31ac40c6cb09f39f4ee60580337d582cdd6504dc802b48f1a110`。

真实 QQ 浮层检查结束时原服务授权精确保留、无障碍 Bound、NLS connected，云双开关关闭。QQ 临时通知设置已恢复，测试任务正常 UI 删除；消息未删，私人聊天截图和测试原文不保存在文档中。0.1.4 的真实通知→任务→日历是独立证据，不与 0.1.5 浮层结果混同。

## 不能由这次检查证明的项目

- 真实 QQ 草稿、密码、复制及更多页面/版本；真实微信消息、输入框或密码属性。当前 QQ 正文通过仅限独立记录的指定文字聊天。
- 真正的账号密码字段在各厂商系统中的实现。合成 password 节点是有意构造的策略检查，独立于 editable 过滤；它不是密码控件的完整兼容性测试。
- 锁屏、重启、强停后恢复、长期省电、手动关闭设置及重新授权。
- 真实云模型请求、实时云模式、网络取消以及云结果身份；本次要求两个云开关关闭。
- 所有设备都保留服务连接。即使用了不抑制服务的 UiAutomation 标志，运行结束仍应由主应用设置页或设备状态确认原服务是否连接，不能仅凭测试进程退出推断。

若设备不向 UiAutomation 暴露浮层窗口，或无法读取合成 password 哨兵，该阶段会明确失败；应记录为测试环境/可见性待排查，不能据此跳过检查并声称通过。

## Android 35 与无安全锁关屏检查

2026-10-03 在独立 `emulator-5580`（Android 15 / API 35）运行现有 `OverlayChecks`，同样取得 **65 assertions、PASS、code -1**，日志为 `artifacts/overlay-api35.log`。

另有 debug instrumentation `ScreenLifecycleChecks`，仍以 fixture 为目标进程。在任何关屏或启动 fixture 之前，它要求 `isDeviceSecure=false`、`isKeyguardSecure=false`、设备亮屏且未锁定，以及蜗壳主应用处于前台；条件不符直接拒绝，不为测试改变锁设置或输入凭据。关屏前再次检查安全锁状态。运行前仍需确认本地聊天辅助已连接、两个云开关关闭。

```bash
adb -s emulator-5580 shell am start -n cn.edu.ustc.scheduler/.MainActivity
adb -s emulator-5580 shell am instrument -r -w cn.edu.ustc.scheduler.fixture/.ScreenLifecycleChecks
```

测试先等待合成 fixture 浮层出现，再发送系统休眠键，确认 `PowerManager.isInteractive=false`，并检查 WindowManager 中本应用 `ACCESSIBILITY_OVERLAY` 窗口实际移除。这里不能只依赖无障碍节点不可见；窗口元数据为空或无法解析也不会算通过。窗口信息只在内存中筛选，不打印窗口标题、节点树或正文。

随后发送唤醒键；若系统显示非安全锁屏，调用 `KeyguardManager.requestDismissKeyguard` 并核验成功回调，绝不关闭或绕过安全锁。`finally` 尽力唤醒、清理合成页面、返回原先亮屏的蜗壳主应用，并核对浮层已移除。若运行途中出现安全锁，拒绝 dismissal 并报告恢复失败。

该模拟器实际取得 **22 assertions、PASS、code -1**，见 `artifacts/screen-api35.log`，清理后的主应用截图为 `artifacts/api35-overlay-cleanup.png`。本设备唤醒时已经未锁定，因此**没有执行 dismissal 回调分支**；结果证明无安全锁设备的关屏清理和唤醒恢复，不证明安全锁屏、系统解锁回调、重启或真实 QQ/微信兼容性。`screen-api35-first.log` 保留首次运行，但其一句 dismissal 描述过宽，应以修正后复跑的 `screen-api35.log` 为准。
