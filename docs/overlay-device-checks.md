# 独立 fixture 浮层真机检查

`OverlayChecks` 是 debug instrumentation，目标包为 **`cn.edu.ustc.scheduler.fixture`**。测试运行及结束不会主动停止主应用，也不更改系统无障碍授权；获取 UiAutomation 时使用 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`，以保留主应用已经绑定的服务。它只操作合成 fixture 和蜗壳主应用。

当前交付状态：已在 P780 / Android 11 实际运行，`artifacts/overlay-device.log` 返回 **65 assertions、最终 PASS 及 code -1**。以下合成 fixture 场景已通过；真实客户端、锁屏和云模型仍不在本轮证明范围内。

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
| 打开合成聊天页面 | 本地浮层入口存在，可通过真实触摸注入展开；卡片包含合成 Alpha 片段并标注非 AI |
| 草稿排除 | 先确认 fixture 暴露了带哨兵文本的 editable 节点，再确认浮层整个卡片不包含该哨兵 |
| 密码节点排除 | 先确认 fixture 暴露了非 editable、但 `isPassword=true` 的合成节点，再确认浮层不包含其哨兵 |
| 片段固定 | 卡片展开后，在 fixture 主线程把消息改为 Beta，等待超过服务的轮询/合并周期；卡片仍是 Alpha 和原分析 |
| 复制 | 从卡片解析“回复参考”，点击复制，断言剪贴板文本与该回复完全一致；卡片保持展开 |
| 收起与再次展开 | 收起恢复入口，重新点开后展示当前 Beta 片段，不再显示旧 Alpha |
| 拖动 | 对入口注入 650ms 拖动，位置变化，等待后入口仍存在且未被误关闭，再次点开仍成功 |
| 离页清理 | 只启动蜗壳 MainActivity，等待服务检查后浮层不存在，并再次确认没有重新出现 |

测试结束会恢复原剪贴板、清理 fixture 的合成草稿、关闭 fixture 页面并留下蜗壳主应用。它不会发送合成通知、不改 `PostReceiver`、不创建日程、不锁屏、不重启、不停止主应用、不点击系统设置。若测试进程被外部直接杀死，`finally` 无法运行，应将清理状态记为未验证。

UiAutomation 需要读取窗口列表。检查其他窗口时只查看窗口类型/焦点及根节点包名；只遍历 fixture 应用窗口和 `cn.edu.ustc.scheduler` 的 accessibility overlay。不会遍历真实 QQ/微信或其他应用的正文。所有获取的节点和窗口对象在读取后释放。

## 不能由这次检查证明的项目

- 真实 QQ/微信是否正确暴露消息、输入框或密码属性，以及不同客户端版本的行为。
- 真正的账号密码字段在各厂商系统中的实现。合成 password 节点是有意构造的策略检查，独立于 editable 过滤；它不是密码控件的完整兼容性测试。
- 锁屏、重启、强停后恢复、长期省电、手动关闭设置及重新授权。
- 真实云模型请求、实时云模式、网络取消以及云结果身份；本次要求两个云开关关闭。
- 所有设备都保留服务连接。即使用了不抑制服务的 UiAutomation 标志，运行结束仍应由主应用设置页或设备状态确认原服务是否连接，不能仅凭测试进程退出推断。

若设备不向 UiAutomation 暴露浮层窗口，或无法读取合成 password 哨兵，该阶段会明确失败；应记录为测试环境/可见性待排查，不能据此跳过检查并声称通过。
