# 外部通知链路测试

`scripts/test-notification-device.py` 使用 Python 标准库和电脑端 ADB，验证独立 fixture 应用发布的**合成通知**是否经过真实 Android 通知服务、NotificationListenerService、任务提取、持久化和 Calendar Provider。它不能证明 QQ 或微信当前版本会提供同样的通知内容。

前提：手机已安装 debug 版主应用及 fixture，主应用通知访问、自动提取和日历权限已开启；`DeviceChecks` 包含 `verify_calendar` 与 `cleanup` phases。脚本不会自动授权或修改设置。通知测试在应用进程外触发，避免 instrumentation 暂停通知监听服务；直到通知断言全部完成，才启动日历核对和清理 instrumentation。

```sh
python3 scripts/test-notification-device.py -s DEVICE_SERIAL
# 若 adb 没有放在 PATH：
python3 scripts/test-notification-device.py --adb /absolute/path/to/adb -s DEVICE_SERIAL
# 也可使用 ADB_SERIAL 环境变量。
```

每轮生成独立 UUID，标题固定为“自动测试课程群”。依次检查任务通知被处理且建立带日历 ID 的唯一任务；相同通知再次被处理但任务不重复；闲聊反例确已处理但不创建其 marker 对应任务。最后按具体 task_ids 通过 `verify_calendar` 实查系统日历事件与截止时间，再在 `finally` 中用 `cleanup` 删除本轮发现的任务。任一步骤或清理失败均返回退出码 1；全链路与清理成功才输出最终 PASS。

数据库复制到临时目录，只以参数化查询查本轮 UUID marker 对应的 ID、日历 ID、截止时间，不输出其他任务。设置 XML 只取 `notification_count`、`imported_count`、`last_notification_at`。复制中间状态造成的 SQLite 或 XML 瞬时读取失败会重试，不会当作“没有任务”。临时文件随脚本退出删除。若清理失败，输出也只包含本次测试的 task_ids，便于定向重试。

通知处理计数是全局计数，建议测试时减少其他 QQ/微信消息干扰。数据库快照使用当前非 WAL 数据库；如果后续开启 WAL，需要连同 WAL 做一致性快照，不能直接套用本脚本。

无需连接手机的脚本自身测试：

```sh
python3 -m unittest discover -s tests/device -p 'test_*.py' -v
```
