#!/usr/bin/env python3
"""Optional short forced-deep-idle check on a selected, already awake debug phone.

Requires seed_reopen (25 seconds), verify_calendar, cleanup, and existing calendar/
notification access. Never reboots, turns off the screen, changes the battery,
lock, whitelist, or service permissions. A non-forced, screen-on initial state is
required. If force-idle cannot enter IDLE with the screen still on, this test fails
and attempts unforce; it does not try a screen-off or battery-unplug fallback.

Only proves one short synthetic reminder under the observed forced idle state;
it does not prove natural/long Doze, OEM process killing, reboot, or real chats.
Instrumentation can disconnect accessibility/notification services. Their prior
authorization metadata is saved for the operator to inspect/restore afterwards.

Command semantics: Android DeviceIdleController's force-idle [deep] ignores other
device state, and unforce resumes normal operation. The test verifies the actual
state, not merely the command's success message:
https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android10-c2f2-release/services/core/java/com/android/server/DeviceIdleController.java
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import sys
import time
import uuid


def load_reopen():
    spec = importlib.util.spec_from_file_location("doze_reopen_helpers", Path(__file__).with_name("test-reopen-device.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


base = load_reopen()
CheckFailed = base.CheckFailed
PACKAGE = base.PACKAGE
SERVICE_KEYS = ("accessibility_enabled", "enabled_accessibility_services", "enabled_notification_listeners")


class IdleInterrupted(CheckFailed):
    pass


class ReminderNotObserved(CheckFailed):
    pass


class StateFile:
    """Persist only bounded test/service metadata, never task or notification text."""
    def __init__(self, path: Path, serial: str):
        self.path = path
        self.data = {"run_id": str(uuid.uuid4()), "serial": serial, "package": PACKAGE,
                     "status": "preflight", "task_id": None, "force_attempted": False}
        self.update()

    def update(self, **values):
        self.data.update(values)
        temporary = self.path.with_suffix(self.path.suffix + ".tmp")
        with open(temporary, "w", encoding="utf-8") as target:
            os.chmod(temporary, 0o600)
            json.dump(self.data, target, ensure_ascii=False, indent=2)
            target.write("\n")
        temporary.replace(self.path)


class Adb(base.Adb):
    def read(self, args, timeout=5.0):
        result = self.command(args, timeout)
        if (result.returncode != 0 or result.stderr.strip()
                or re.search(r"(?:^|\n)\s*(?:Error|Exception|SecurityException|Unknown)[: ]", result.stdout)):
            raise CheckFailed("设备控制/状态命令失败（未输出设备返回内容）")
        return result.stdout.strip()

    def idle(self, names=("light", "deep", "force", "screen", "charging", "network")):
        state = {}
        for name in names:
            value = self.read(["dumpsys", "deviceidle", "get", name])
            if name in ("force", "screen", "charging", "network"):
                if value not in ("true", "false"):
                    raise CheckFailed("设备未返回可识别的 idle 布尔状态")
                state[name] = value == "true"
            else:
                if not re.fullmatch(r"[A-Z_]{3,32}", value):
                    raise CheckFailed("设备未返回可识别的 idle 阶段")
                state[name] = value
        return state

    def service_metadata(self):
        user = self.read(["am", "get-current-user"])
        if not re.fullmatch(r"\d{1,5}", user):
            raise CheckFailed("无法确认当前 Android 用户")
        result = {"user_id": int(user)}
        for key in SERVICE_KEYS:
            value = self.read(["settings", "--user", user, "get", "secure", key])
            if len(value) > 16000 or not re.fullmatch(r"[A-Za-z0-9_.$/:\-]*", value):
                raise CheckFailed("服务授权元数据格式不受支持")
            result[key] = value
        return result

    def battery_metadata(self):
        output = self.read(["dumpsys", "battery"])
        result = {"updates_stopped": "UPDATES STOPPED" in output.upper()}
        for key in ("AC powered", "USB powered", "Wireless powered", "present", "status", "level", "scale"):
            match = re.search(r"^\s*" + re.escape(key) + r":\s*(true|false|\d+)\s*$", output, re.MULTILINE)
            if match:
                result[key] = match.group(1)
        if "USB powered" not in result or "status" not in result:
            raise CheckFailed("无法保存电池状态元数据")
        return result

    def force_idle(self):
        output = self.read(["dumpsys", "deviceidle", "force-idle", "deep"], timeout=8.0)
        if "Now forced in to deep idle mode" not in output:
            raise CheckFailed("系统未确认强制 deep idle；不尝试关屏或模拟拔电")

    def unforce(self):
        self.read(["dumpsys", "deviceidle", "unforce"], timeout=8.0)


def require_idle(state):
    if state.get("force") is not True or state.get("deep") != "IDLE" or state.get("screen") is not True:
        raise IdleInterrupted("状态被打断：未持续保持 force=true、deep=IDLE、screen=true；不能据此证明本轮 Doze 提醒")


def wait_for_idle_reminder(adb, task_id, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        require_idle(adb.idle(("force", "deep", "screen")))
        if adb.notification_present(task_id, timeout=5.0):
            # Check both sides of the notification query, including the successful final poll.
            require_idle(adb.idle(("force", "deep", "screen")))
            return
        time.sleep(min(0.5, max(0, deadline - time.monotonic())))
    raise ReminderNotObserved("提醒未到：短时强制 IDLE 内未发现本轮活动通知；可能受 allowWhileIdle 配额或设备策略影响，不能仅据此判定生产缺陷；不自动重试")


def run_check(adb, report, state, timeout=45.0):
    task_id = None
    seed_attempted = False
    force_attempted = False
    failed = False
    restored = False
    cleaned = False
    try:
        before = adb.idle()
        state.update(idle_before=before, battery_before=adb.battery_metadata(), services_before=adb.service_metadata())
        if before["force"]:
            raise CheckFailed("初始 mForceIdle 已为 true；拒绝接管已有强制空闲，不执行 unforce")
        if not before["screen"]:
            raise CheckFailed("屏幕当前未开启；本测试不会唤醒、解锁或修改安全锁")
        report.emit("PASS: 已保存原 idle、电池和服务授权元数据；初始 force=false、screen=true")

        seed_started = time.monotonic()
        seed_attempted = True
        state.update(seed_attempted=True)
        result = adb.instrument("seed_reopen")
        task_id = base.seed_id(result.stdout)
        state.update(task_id=task_id, status="seeded" if task_id else "seed-unconfirmed")
        if task_id is None or not base.instrumentation_passed(result, "seed_reopen"):
            raise CheckFailed("seed_reopen 未返回有效 UUID、PASS 和 instrumentation code -1")
        report.emit(f"PASS: 本轮合成任务 {task_id}（25 秒截止）")
        result = adb.instrument("verify_calendar", task_id)
        if not base.instrumentation_passed(result, "verify_calendar"):
            raise CheckFailed("本轮任务的真实日历核验未通过")
        if adb.notification_present(task_id, timeout=5.0):
            raise CheckFailed("进入 IDLE 前测试通知已经出现，不能当作 Doze 投递证据")
        if time.monotonic() - seed_started >= 15:
            raise CheckFailed("准备阶段已用时过长，25 秒截止余量不足；不强制进入 IDLE")

        # Mark ownership BEFORE invoking the mutation, including timeout/unknown outcomes.
        force_attempted = True
        state.update(force_attempted=True, status="forcing-idle")
        adb.force_idle()
        idle = adb.idle(("force", "deep", "screen"))
        require_idle(idle)
        # The seed creates dueAt >= seed_started + 25s. Reject a slow transition and
        # an already-delivered reminder rather than accepting a pre-idle notification.
        if time.monotonic() - seed_started >= 20 or adb.notification_present(task_id, timeout=5.0):
            raise CheckFailed("不能确认测试通知在进入 IDLE 后才投递，停止本轮验证")
        state.update(idle_confirmed=idle, status="waiting-in-idle")
        report.emit("PASS: 屏幕保持开启，已确认 force=true、deep=IDLE；本轮通知尚未出现")
        wait_for_idle_reminder(adb, task_id, timeout)
        state.update(reminder_observed_in_idle=True)
        report.emit("PASS: 强制 deep IDLE 期间发现本包、本轮 task:UUID 的真实活动通知")
    except CheckFailed as exc:
        failed = True
        state.update(failure_kind="idle_interrupted" if isinstance(exc, IdleInterrupted)
                     else "reminder_not_observed" if isinstance(exc, ReminderNotObserved) else "check_failed")
        report.emit(f"FAIL: {exc}")
    except KeyboardInterrupt:
        failed = True
        report.emit("FAIL: 测试中断；立即解除本轮强制 idle 并尝试定向清理")
    except OSError:
        failed = True
        print("FAIL: 元数据/报告写入失败；仍会尝试解除本轮强制 idle", file=sys.stderr)
    finally:
        if force_attempted:
            try:
                adb.unforce()
                after = adb.idle(("force", "deep", "screen", "charging"))
                if after["force"] or after["deep"] != "ACTIVE":
                    raise CheckFailed("unforce 后未确认 force=false、deep=ACTIVE，需人工恢复")
                restored = True
                state.update(idle_after=after)
                report.emit("PASS: finally 已 unforce，并确认 force=false、deep=ACTIVE")
            except (CheckFailed, OSError):
                failed = True
                print("FAIL: 解除强制 idle 未获确认；请执行 dumpsys deviceidle unforce 并检查状态", file=sys.stderr)
        if task_id is not None:
            try:
                result = adb.instrument("cleanup", task_id)
                if not base.instrumentation_passed(result, "cleanup"):
                    raise CheckFailed("本轮任务清理未确认")
                cleaned = True
                report.emit("PASS: 已定向清理本轮任务、日历事件和提醒")
            except (CheckFailed, OSError):
                failed = True
                print(f"FAIL: 需定向清理 task_ids={task_id}", file=sys.stderr)
        try:
            unknown_seed = seed_attempted and task_id is None
            state.update(status="failed" if failed else "passed", force_released=restored,
                         task_cleaned=cleaned, seed_outcome_unknown=unknown_seed,
                         recovery_required=(force_attempted and not restored) or (task_id is not None and not cleaned) or unknown_seed,
                         recovery_commands={"unforce": "dumpsys deviceidle unforce" if force_attempted and not restored else None,
                                            "cleanup_task_ids": task_id if task_id is not None and not cleaned else None})
            if unknown_seed:
                report.emit("FAIL: seed 未返回可验证 UUID；可能已有合成任务，需人工核对恢复报告，未枚举或删除其他任务。")
        except OSError:
            failed = True
            print("FAIL: 无法更新恢复报告；请保留已有元数据并确认 force=false", file=sys.stderr)
    if not failed:
        report.emit("PASS: 短时强制 Doze → 本轮真实提醒 → unforce → 定向清理；不代表自然长时省电或重启已验证")
    report.emit("测试后请按已保存元数据检查/恢复原有服务授权与连接；本脚本不修改服务授权。")
    return 1 if failed else 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-s", "--serial", default=os.environ.get("ADB_SERIAL"))
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--report", default="artifacts/doze-device.log")
    parser.add_argument("--timeout", type=base.poll_timeout, default=45.0)
    args = parser.parse_args(argv)
    if not args.serial:
        parser.error("必须明确 --serial 或 ADB_SERIAL，以便定向恢复设备状态")
    report_path = Path(args.report)
    state_path = report_path.with_suffix(".json")
    try:
        if state_path.exists() and json.loads(state_path.read_text()).get("recovery_required"):
            raise CheckFailed("已有未完成恢复报告；请先处理或指定新的 --report 路径，避免覆盖恢复信息")
        report = base.Reporter(report_path)
        state = StateFile(state_path, args.serial)
        return run_check(Adb(args.serial, args.adb), report, state, args.timeout)
    except (CheckFailed, OSError, ValueError) as exc:
        print(f"FAIL: {exc}" if isinstance(exc, CheckFailed) else "FAIL: 无法初始化测试报告", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
