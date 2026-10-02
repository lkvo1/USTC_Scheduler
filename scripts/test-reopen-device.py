#!/usr/bin/env python3
"""Verify a seeded reminder after force-stop and reopening the debug Android app.

Only generated test status is printed or saved. Notification dumps remain in
memory; only an active NotificationRecord header for this app and this test's
task UUID can satisfy the check. Requires DeviceChecks seed_reopen and cleanup.
"""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import uuid


PACKAGE = "cn.edu.ustc.scheduler"
INSTRUMENTATION = f"{PACKAGE}/.DeviceChecks"
MAX_POLL_SECONDS = 45.0
UUID_PATTERN = r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"


class CheckFailed(Exception):
    """Safe diagnostics: never constructed from arbitrary device output."""


class AdbTimeout(CheckFailed):
    pass


class Reporter:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        self.messages: list[str] = []
        path.write_text("", encoding="utf-8")

    def emit(self, message: str) -> None:
        self.messages.append(message)
        self.path.write_text("\n".join(self.messages) + "\n", encoding="utf-8")
        print(message, flush=True)


class Adb:
    def __init__(self, serial: str | None, executable: str = "adb"):
        self.prefix = [executable] + (["-s", serial] if serial else [])

    def command(self, args: list[str], timeout: float) -> subprocess.CompletedProcess:
        try:
            # Quote device-shell arguments, without invoking a host shell.
            return subprocess.run(self.prefix + ["shell", shlex.join(args)],
                                  capture_output=True, text=True, encoding="utf-8", errors="replace",
                                  timeout=timeout, check=False)
        except subprocess.TimeoutExpired as exc:
            # Do not interpolate TimeoutExpired: its output may contain private notifications.
            raise AdbTimeout("ADB 查询或操作超时（未输出设备返回内容）") from exc
        except OSError as exc:
            raise CheckFailed("无法启动 ADB，请检查 PATH 或 --adb") from exc

    def instrument(self, phase: str, task_id: str | None = None) -> subprocess.CompletedProcess:
        args = ["am", "instrument", "-r", "-w", "-e", "phase", phase]
        if task_id is not None:
            args += ["-e", "task_ids", task_id]
        return self.command(args + [INSTRUMENTATION], timeout=30.0)

    def force_stop(self) -> None:
        result = self.command(["am", "force-stop", PACKAGE], timeout=8.0)
        if result.returncode != 0 or "Exception" in result.stderr or "Error:" in result.stderr:
            raise CheckFailed("无法强停测试应用")

    def reopen(self) -> None:
        result = self.command(["am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity"], timeout=15.0)
        if (result.returncode != 0
                or re.search(r"(?:^|\n)\s*(?:Error|Exception|SecurityException)[: ]", result.stdout + result.stderr)
                or not re.search(r"^Status:\s*ok\s*$", result.stdout, re.MULTILINE)):
            raise CheckFailed("MainActivity 未确认启动成功")

    def notification_present(self, task_id: str, timeout: float) -> bool:
        result = self.command(["dumpsys", "notification"], timeout=timeout)
        if result.returncode != 0:
            raise CheckFailed("通知服务查询失败（未输出通知内容）")
        return contains_active_task_record(result.stdout, task_id)


def seed_id(output: str) -> str | None:
    match = re.search(r"\bPASS:\s*seed_reopen\s+(" + UUID_PATTERN + r")(?=\s|$)", output)
    if match is None:
        return None
    try:
        return str(uuid.UUID(match.group(1)))
    except ValueError:
        return None


def instrumentation_passed(result: subprocess.CompletedProcess, phase: str) -> bool:
    return (result.returncode == 0 and f"PASS: {phase}" in result.stdout
            and re.search(r"^INSTRUMENTATION_CODE:\s*-1\s*$", result.stdout, re.MULTILINE) is not None
            and "FAIL" not in result.stdout and "INSTRUMENTATION_FAILED" not in result.stderr)


def contains_active_task_record(output: str, task_id: str) -> bool:
    """Inspect only direct record-header lines inside Android's active list.

    An archive, snoozed record, enqueued record, another package, or a tag merely
    containing the expected UUID must never count as a delivered reminder.
    """
    try:
        task_id = str(uuid.UUID(task_id))
    except ValueError:
        return False
    package = re.compile(r"\bpkg=" + re.escape(PACKAGE) + r"(?=[\s,)])")
    tag = re.compile(r"\btag=task:" + re.escape(task_id) + r"(?=[\s,)])")
    active_indent: int | None = None
    for line in output.splitlines():
        stripped = line.strip()
        if not stripped:
            continue
        indent = len(line) - len(line.lstrip())
        if stripped == "Notification List:":
            active_indent = indent
            continue
        if active_indent is None:
            continue
        if indent <= active_indent:
            active_indent = None
            continue
        # A NotificationRecord is a direct child, never an extras/body line.
        if (indent == active_indent + 2 and stripped.startswith("NotificationRecord(")
                and package.search(stripped) and tag.search(stripped)):
            return True
    return False


def wait_for_reminder(adb: Adb, task_id: str, timeout: float = MAX_POLL_SECONDS) -> None:
    deadline = time.monotonic() + min(timeout, MAX_POLL_SECONDS)
    while True:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise CheckFailed("重新打开后45秒内未发现本轮 task:UUID 的活动提醒通知")
        try:
            if adb.notification_present(task_id, timeout=max(0.01, min(5.0, remaining))):
                return
        except AdbTimeout:
            pass  # A slow dumpsys is retried without exposing stdout/stderr.
        remaining = deadline - time.monotonic()
        if remaining > 0:
            time.sleep(min(0.5, remaining))


def run_check(adb: Adb, report: Reporter, timeout: float = MAX_POLL_SECONDS) -> int:
    task_id: str | None = None
    failed = False
    try:
        report.emit("Running reopen reminder check（仅合成测试任务，不读取或输出其他通知正文）…")
        result = adb.instrument("seed_reopen")
        # Preserve a returned ID even if the instrumentation exits abnormally afterwards.
        task_id = seed_id(result.stdout)
        if task_id is None or not instrumentation_passed(result, "seed_reopen"):
            raise CheckFailed("seed_reopen 未返回有效 UUID、PASS 和 instrumentation code -1")
        report.emit(f"PASS: seed_reopen {task_id}")
        adb.force_stop()
        report.emit("PASS: 已强停本应用")
        if adb.notification_present(task_id, timeout=5.0):
            raise CheckFailed("强停后本轮通知仍处于活动列表，无法确认提醒是重新打开后恢复的")
        adb.reopen()
        report.emit("PASS: MainActivity 已重新打开")
        wait_for_reminder(adb, task_id, timeout)
        report.emit("PASS: 发现本包、本轮 task:UUID 的活动 NotificationRecord 头记录")
    except CheckFailed as exc:
        failed = True
        report.emit(f"FAIL: {exc}")
    except KeyboardInterrupt:
        failed = True
        report.emit("FAIL: 测试中断，将尝试清理自身测试任务")
    finally:
        if task_id is not None:
            try:
                result = adb.instrument("cleanup", task_id)
                if not instrumentation_passed(result, "cleanup"):
                    raise CheckFailed("cleanup 未返回 PASS 和 instrumentation code -1")
                report.emit("PASS: cleanup（仅本轮测试 UUID）")
            except CheckFailed as exc:
                failed = True
                report.emit(f"FAIL: {exc}；需定向清理 task_ids={task_id}")
        else:
            report.emit("未获得可验证的本轮任务 UUID；未枚举或删除其他任务。")
    if failed:
        return 1
    report.emit("PASS: 强停 → 重新打开 → 恢复真实提醒 → 自身测试任务清理")
    return 0


def poll_timeout(value: str) -> float:
    try:
        number = float(value)
    except ValueError as exc:
        raise argparse.ArgumentTypeError("请输入0到45之间的正数") from exc
    if not 0 < number <= MAX_POLL_SECONDS:
        raise argparse.ArgumentTypeError("轮询最多45秒")
    return number


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", default=os.environ.get("ADB_SERIAL"))
    parser.add_argument("--report", default="artifacts/reopen-device.log")
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--timeout", type=poll_timeout, default=MAX_POLL_SECONDS,
                        help="提醒轮询上限秒数，最多45秒（默认45）")
    args = parser.parse_args(argv)
    try:
        report = Reporter(Path(args.report))
        return run_check(Adb(args.serial, args.adb), report, args.timeout)
    except OSError:
        print("FAIL: 无法写入测试报告（未输出任何设备数据）", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
