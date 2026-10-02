#!/usr/bin/env python3
"""One real reboot on an explicitly selected, unlocked debug device without a secure lock.

Save service authorization metadata before instrumentation. Seed a host-generated
UUID task and a real calendar event (default deadline: 180 seconds). Run adb
reboot ONCE, require a changed kernel boot_id, sys.boot_completed=1, and the same
user's RUNNING_UNLOCKED state. Never unlock, alter settings, launch MainActivity,
or send a reminder broadcast. After reboot, no instrumentation runs until the
exact task's active notification is observed; only then verify_calendar/cleanup.

Failure after a reboot attempt preserves the synthetic task and a recovery JSON
instead of launching the app and contaminating the observation. The operator can
perform the recorded targeted cleanup after investigation. Service authorization
and connection restoration remain an operator action. No automatic reboot retry.

PASS proves a real reboot followed by this task's reminder without a manual app
launch on this device/build; not locked-device startup, all OEMs, long Doze, or
automatic restoration of accessibility/notification-listener connections.
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import uuid


spec = importlib.util.spec_from_file_location("reboot_doze_helpers", Path(__file__).with_name("test-doze-device.py"))
helpers = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helpers)
base = helpers.base
CheckFailed = base.CheckFailed
PACKAGE = base.PACKAGE


class RecoveryFile(helpers.StateFile):
    def __init__(self, path, serial, task_id):
        self.path = path
        self.data = {"serial": serial, "package": PACKAGE, "task_id": task_id, "status": "preflight",
                     "seed_attempted": False, "reboot_attempted": False, "reminder_observed": False}
        self.update()


def platform_status(result):
    if not base.instrumentation_passed(result, "platform_status"):
        raise CheckFailed("platform_status 未确认成功；需要含 user_unlocked 的最新debug构建")
    match = re.search(r"PASS: platform_status ([^\r\n]+)", result.stdout)
    if match is None:
        raise CheckFailed("平台状态字段缺失")
    values = dict(re.findall(r"\b([a-z_]+)=(true|false|\d+)\b", match.group(1)))
    for name in ("notifications", "exact_alarms", "calendar", "user_unlocked"):
        if values.get(name) != "true":
            raise CheckFailed(f"重启前条件未满足：{name} 必须为 true")
    if values.get("secure_lock") != "false":
        raise CheckFailed("设备有安全锁或安全锁状态不明；拒绝重启，不尝试修改或绕过安全锁")
    return values


def parse_seed(result, expected_id):
    if not base.instrumentation_passed(result, "seed_reboot"):
        raise CheckFailed("seed_reboot 未确认成功；本轮UUID保存在恢复报告中")
    match = re.search(r"PASS: seed_reboot (" + base.UUID_PATTERN
                      + r") due_at=(\d+) calendar_event_id=(\d+)(?=\s|$)", result.stdout)
    if match is None or match.group(1) != expected_id:
        raise CheckFailed("seed_reboot 返回的任务ID/截止时间/日历ID格式不符合约定")
    due_at, event_id = int(match.group(2)), int(match.group(3))
    if due_at <= 0 or event_id <= 0:
        raise CheckFailed("seed_reboot 未确认真实截止时间和日历事件")
    return {"due_at": due_at, "calendar_event_id": event_id}


class Adb(helpers.Adb):
    def seed(self, task_id, delay_seconds):
        return self.command(["am", "instrument", "-r", "-w", "-e", "phase", "seed_reboot",
                             "-e", "task_ids", task_id, "-e", "delay_seconds", str(delay_seconds),
                             base.INSTRUMENTATION], timeout=30.0)

    def boot_id(self):
        value = self.read(["cat", "/proc/sys/kernel/random/boot_id"])
        try:
            if str(uuid.UUID(value)) != value:
                raise ValueError()
        except ValueError as exc:
            raise CheckFailed("无法确认内核 boot_id") from exc
        return value

    def device_time_ms(self):
        value = self.read(["date", "+%s"])
        if not re.fullmatch(r"\d{10,12}", value):
            raise CheckFailed("无法读取设备时间，未尝试修改时钟")
        return int(value) * 1000

    def boot_ready(self, old_boot_id, user_id):
        current = self.boot_id()
        if (old_boot_id is not None and current == old_boot_id) or self.read(["getprop", "sys.boot_completed"]) != "1":
            return None
        if self.read(["am", "get-current-user"]) != str(user_id):
            return None
        # Read-only ActivityManager shell command; no unlock/start-user command.
        if self.read(["am", "get-started-user-state", str(user_id)]) != "RUNNING_UNLOCKED":
            return None
        return current

    def reboot(self):
        try:
            result = subprocess.run(self.prefix + ["reboot"], capture_output=True,
                                    timeout=15.0, check=False)
        except subprocess.TimeoutExpired as exc:
            raise CheckFailed("重启命令超时，结果不明；不会重试，保留恢复报告") from exc
        except OSError as exc:
            raise CheckFailed("无法启动ADB重启命令；未输出设备返回内容") from exc
        if result.returncode != 0:
            raise CheckFailed("重启命令未确认成功；不会重试，保留恢复报告")


def wait_for_boot(adb, old_boot_id, user_id, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            current = adb.boot_ready(old_boot_id, user_id)
            if current:
                return current
        except CheckFailed:
            pass  # Offline ADB and unavailable system services are expected during boot.
        time.sleep(min(1.0, max(0, deadline - time.monotonic())))
    raise CheckFailed("未在时限内确认 boot_id 改变、启动完成且原用户已解锁；不运行应用检查或自动解锁")


def wait_for_reminder(adb, task_id, deadline):
    while time.monotonic() < deadline:
        try:
            if adb.notification_present(task_id, timeout=5.0):
                return
        except base.AdbTimeout:
            pass
        time.sleep(min(0.5, max(0, deadline - time.monotonic())))
    raise CheckFailed("真实重启后未发现本轮 task:UUID 活动通知；未启动MainActivity或instrumentation，保留任务供恢复")


def run_check(adb, report, state, delay_seconds=180, boot_timeout=180, grace_seconds=90):
    task_id = state.data["task_id"]
    seed_attempted = seed_confirmed = reboot_attempted = observed = cleaned = False
    failed = False
    try:
        services = adb.service_metadata()
        state.update(services_before=services, boot_id_before=adb.boot_id())
        status = platform_status(adb.instrument("platform_status"))
        state.update(platform_before=status)
        # Also establish that the shell can read the required unlock state before any reboot.
        old_boot_id = state.data["boot_id_before"]
        if adb.boot_ready(None, services["user_id"]) != old_boot_id:
            raise CheckFailed("重启前无法通过只读shell确认启动完成和当前用户已解锁")
        report.emit("PASS: 原服务授权元数据已保存；user_unlocked=true、secure_lock=false，通知/精确闹钟/日历条件满足")
        seed_attempted = True
        state.update(seed_attempted=True, recovery_required=True, status="seeding")
        seeded_at = time.monotonic()
        seed = parse_seed(adb.seed(task_id, delay_seconds), task_id)
        seed_confirmed = True
        state.update(**seed, seed_confirmed=True, status="seeded")
        if seed["due_at"] - adb.device_time_ms() < 60000:
            raise CheckFailed("重启前截止余量不足60秒；停止本轮，不修改任务时间或自动重试")
        if adb.notification_present(task_id, timeout=5.0):
            raise CheckFailed("重启前本轮通知已出现，无法证明重启恢复")
        report.emit(f"PASS: 已建立本轮任务 {task_id} 与真实日历事件，截止延时 {delay_seconds} 秒")

        # Persist the uncertain-outcome recovery state BEFORE the one allowed reboot.
        reboot_attempted = True
        state.update(reboot_attempted=True, status="rebooting")
        adb.reboot()
        report.emit("PASS: 已发出一次真实 adb reboot；等待启动，全程不启动MainActivity")
        new_boot_id = wait_for_boot(adb, old_boot_id, services["user_id"], boot_timeout)
        state.update(boot_id_after=new_boot_id, status="waiting-for-reminder")
        report.emit("PASS: boot_id 已改变、sys.boot_completed=1、原用户 RUNNING_UNLOCKED；尚未运行任何重启后instrumentation")
        wait_for_reminder(adb, task_id, seeded_at + delay_seconds + grace_seconds)
        observed = True
        state.update(reminder_observed=True, status="verifying")
        report.emit("PASS: 启动完成后、未启动MainActivity或instrumentation前，发现本包本轮UUID真实活动通知")
        result = adb.instrument("verify_calendar", task_id)
        if not base.instrumentation_passed(result, "verify_calendar"):
            raise CheckFailed("重启后任务持久化/真实Calendar Provider核验未通过")
        report.emit("PASS: 重启后任务及真实日历事件的标题、截止时间一致")
    except CheckFailed as exc:
        failed = True
        report.emit(f"FAIL: {exc}")
    except KeyboardInterrupt:
        failed = True
        report.emit("FAIL: 测试中断；不重启重试，按已保存UUID保留恢复信息")
    except OSError:
        failed = True
        print("FAIL: 报告写入失败；请保留已有恢复JSON中的任务UUID", file=sys.stderr)
    finally:
        # After reboot, even failure cleanup must not start the app before the observation.
        if seed_confirmed and (not reboot_attempted or observed):
            try:
                result = adb.instrument("cleanup", task_id)
                if not base.instrumentation_passed(result, "cleanup"):
                    raise CheckFailed("定向清理未确认")
                cleaned = True
                report.emit("PASS: 已调用本轮UUID定向清理，不触碰其他任务")
            except (CheckFailed, OSError):
                failed = True
                print(f"FAIL: 需定向清理 task_ids={task_id}", file=sys.stderr)
        recovery_required = seed_attempted and not cleaned
        try:
            state.update(status="failed" if failed else "passed", task_cleaned=cleaned,
                         recovery_required=recovery_required,
                         recovery_cleanup_task_ids=task_id if recovery_required else None,
                         service_restore_by_operator=True)
            if recovery_required:
                report.emit(f"RECOVERY: 本轮 task_ids={task_id}；由操作员结束观察后定向清理，原服务授权见JSON；不会再次重启")
        except OSError:
            failed = True
            print(f"FAIL: 无法更新恢复报告；本轮 task_ids={task_id}", file=sys.stderr)
    if not failed:
        report.emit("PASS: 真实重启 → 未手动启动应用即恢复实际提醒 → 持久任务/日历核验 → 定向清理")
    report.emit("范围：仅本设备本轮解锁状态下的合成任务；服务授权/连接请按原元数据另行检查恢复。")
    return 1 if failed else 0


def bounded_seconds(minimum, maximum):
    def parse(value):
        try:
            number = int(value)
        except ValueError as exc:
            raise argparse.ArgumentTypeError("秒数必须为整数") from exc
        if not minimum <= number <= maximum:
            raise argparse.ArgumentTypeError(f"秒数必须在{minimum}至{maximum}之间")
        return number
    return parse


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-s", "--serial", required=True, help="必须显式指定；不使用默认设备或环境变量")
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--report", default="artifacts/reboot-device.log")
    parser.add_argument("--delay-seconds", type=bounded_seconds(120, 600), default=180)
    parser.add_argument("--boot-timeout", type=bounded_seconds(10, 300), default=180)
    parser.add_argument("--grace-seconds", type=bounded_seconds(10, 180), default=90)
    args = parser.parse_args(argv)
    if not args.serial.strip():
        parser.error("serial不能为空")
    report_path = Path(args.report)
    state_path = report_path.with_suffix(".json")
    if report_path == state_path:
        parser.error("--report请使用.log后缀，避免覆盖恢复JSON")
    try:
        if state_path.exists() and json.loads(state_path.read_text()).get("recovery_required"):
            raise CheckFailed("已有未完成恢复报告；先处理或指定新的--report，避免覆盖UUID和原授权信息")
        report = base.Reporter(report_path)
        state = RecoveryFile(state_path, args.serial, str(uuid.uuid4()))
        return run_check(Adb(args.serial, args.adb), report, state,
                         args.delay_seconds, args.boot_timeout, args.grace_seconds)
    except (CheckFailed, OSError, ValueError) as exc:
        print(f"FAIL: {exc}" if isinstance(exc, CheckFailed) else "FAIL: 无法初始化恢复报告", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
