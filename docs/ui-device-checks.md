# Debug UI 回归检查

`UiChecks.run(Instrumentation)` 使用系统 `UiAutomation` 和 `AccessibilityNodeInfo` 驱动真实主界面，无额外依赖。测试不调用 `MainActivity` 私有方法，也不会绕过界面去建立、编辑或完成被测任务。

检查流程：

1. 打开主界面，经日程页签新建唯一 UUID 标记的手动任务。
2. 通过 `ACTION_SET_TEXT` 填写名称，打开日期选择器和时间选择器，确认其默认值；保存后核对数据库确为本地明天18:00，实查对应 Calendar Provider 事件的标题、时间和未删除状态。
3. 点击任务详情编辑标题，核对原任务 ID 和系统日历更新。
4. 点击完成、切换已完成筛选、恢复，核对完成时间状态。
5. 通过详情和二次确认删除，核对本地记录与对应日历事件消失。
6. 向 `MainActivity` 发送显式 `ACTION_SEND` 纯文本，真实选择提取入口、打开预览并保存，再核对分享来源、截止时间和系统日历。
7. 通过 `ACTION_PROCESS_TEXT` 传入无日期任务，确认预览明确显示“待确认截止时间”；保存后截止时间仍为 0，不创建日历事件。
8. 通过 `ACTION_SEND` 选择“分析这段沟通”，执行本地分析，核对显示结果与复制内容一致，并返回首页。原剪贴板只在内存保留，测试后恢复，不写入日志。

需要提前解锁手机、安装 debug 版本并授予日历权限。测试不会授权、操作 QQ/微信或调用云服务。每一步轮询真实节点或结果，单步最多15秒；日期选择器等节点不可访问时明确失败，不按成功处理，不使用固定坐标或长时间盲等。

`finally` 只清理本轮捕获的任务 ID，并以本轮三个 UUID marker + 精确来源（手动记录/分享文字）补查部分保存结果。不会删除其他手动或分享任务。系统日历同步由 `TaskStore.delete` 完成。

设备端调度入口由 `DeviceChecks` 的 `phase=ui` 调用。`UiChecks` 自身仅提供方法，不修改入口、Manifest 或主界面。

0.1.1 / versionCode 2 / schema 3 的最终真机复测记录为 [device-ui-v3.log](../artifacts/device-ui-v3.log)：上述完整流程均 PASS，`INSTRUMENTATION_CODE: -1`，设备为 P780 / Android 11。先前的 [device-extended.log](../artifacts/device-extended.log) 保留为扩展 UI 基线。

同版本另有独立 [calendar-permissions-v3.log](../artifacts/calendar-permissions-v3.log)，实测撤回日历权限后本地删除/保存、遗留事件补偿、恢复权限后补同步和定向清理均通过。该权限检查不是 UI 流程，也不证明系统通知重新授权路径。真实 QQ/微信、真实云模型及系统通知权限重新授权仍未实测。

对应安装包 [USTC-Scheduler-0.1.1-debug.apk](../artifacts/USTC-Scheduler-0.1.1-debug.apk) 的 SHA-256 为 `382aa19480c8c5c2718223f9791953ebe0847bbc6837bb9b596bf13209d82720`。
