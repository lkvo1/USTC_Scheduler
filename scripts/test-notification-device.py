#!/usr/bin/env python3
"""Exercise a debug phone's notification pipeline from outside its app process.

Requires the debug app and its synthetic fixture, notification access, automatic
import, and calendar permission. The script does not grant permissions or change
settings. It inspects only rows containing its newly generated UUID markers, never
prints other tasks/settings, and removes its task IDs through debug instrumentation.
It sends synthetic notifications, not real QQ/WeChat messages.
"""

from __future__ import annotations

import argparse
from contextlib import closing
import os
from pathlib import Path
import re
import shlex
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
from typing import Callable, TypeVar
import uuid
import xml.etree.ElementTree as ET


PACKAGE = "cn.edu.ustc.scheduler"
FIXTURE_RECEIVER = f"{PACKAGE}.fixture/.PostReceiver"
INSTRUMENTATION = f"{PACKAGE}/.DeviceChecks"
TITLE = "自动测试课程群"
COUNTER_KEYS = frozenset(("notification_count", "imported_count", "last_notification_at"))
T = TypeVar("T")


class CheckFailed(Exception):
    """A bounded, human-readable error that contains no app-private text."""


class SnapshotUnavailable(Exception):
    """A temporary file/SQLite snapshot error; retry with a fresh snapshot."""


class Adb:
    def __init__(self, executable: str, serial: str | None, command_timeout: float = 12.0):
        self.prefix = [executable] + (["-s", serial] if serial else [])
        self.command_timeout = command_timeout

    def _run(self, transport: str, args: list[str], *, timeout: float | None = None) -> bytes:
        # adb invokes a device shell. Quote for THAT shell; never use shell=True on the host.
        command = self.prefix + [transport, shlex.join(args)]
        try:
            result = subprocess.run(command, capture_output=True, timeout=timeout or self.command_timeout, check=False)
        except subprocess.TimeoutExpired as exc:
            raise SnapshotUnavailable("ADB 命令超时") from exc
        except OSError as exc:
            raise CheckFailed("无法启动 ADB；请检查 --adb 路径") from exc
        if result.returncode != 0:
            # Do not echo arbitrary device stderr or raw private file contents.
            raise SnapshotUnavailable(f"ADB 命令未成功（退出码 {result.returncode}）")
        return result.stdout

    def file(self, relative: str) -> bytes:
        return self._run("exec-out", ["run-as", PACKAGE, "cat", relative])

    def post(self, message: str, notification_id: int) -> None:
        output = self._run("shell", ["am", "broadcast", "--include-stopped-packages", "-n", FIXTURE_RECEIVER,
                                     "--es", "text", message, "--es", "title", TITLE,
                                     "--ei", "notification_id", str(notification_id)]).decode("utf-8", "replace")
        if "Broadcast completed: result=0" not in output:
            raise CheckFailed("fixture 广播未成功完成；请确认测试通知应用已安装")

    def instrument(self, phase: str, task_ids: set[str]) -> None:
        output = self._run("shell", ["am", "instrument", "-r", "-w", "-e", "phase", phase,
                                     "-e", "task_ids", ",".join(sorted(task_ids)), INSTRUMENTATION],
                           timeout=45.0).decode("utf-8", "replace")
        ok = (f"PASS: {phase}" in output
              and re.search(r"^INSTRUMENTATION_CODE:\s*-1\s*$", output, re.MULTILINE)
              and "FAIL" not in output
              and "INSTRUMENTATION_FAILED" not in output)
        if not ok:
            raise CheckFailed(f"设备端 {phase} 验证未通过（仅测试自身 task_ids，未输出设备数据）")


class Probe:
    def __init__(self, adb: Adb, temporary_dir: Path):
        self.adb = adb
        self.database = temporary_dir / "scheduler-snapshot.db"
        self.owned_ids: set[str] = set()

    def counters(self) -> dict[str, int]:
        try:
            root = ET.fromstring(self.adb.file("shared_prefs/settings.xml"))
        except (ET.ParseError, ValueError) as exc:
            raise SnapshotUnavailable("设置快照尚不可读") from exc
        result = {key: 0 for key in COUNTER_KEYS}
        for element in root:
            key = element.get("name")
            if key not in COUNTER_KEYS:
                continue
            try:
                result[key] = int(element.get("value", "0"))
            except ValueError as exc:
                raise SnapshotUnavailable("测试计数暂不可读") from exc
        return result

    def rows(self, marker: str) -> list[tuple[str, int, int]]:
        payload = self.adb.file("databases/scheduler.db")
        if not payload.startswith(b"SQLite format 3\x00"):
            raise SnapshotUnavailable("任务数据库快照尚不可读")
        self.database.write_bytes(payload)
        try:
            with closing(sqlite3.connect(self.database.as_uri() + "?mode=ro&immutable=1", uri=True)) as connection:
                # The SQL query is deliberately restricted to this test's UUID, including cleanup discovery.
                records = connection.execute(
                    "SELECT id, calendar_event_id, due_at FROM tasks "
                    "WHERE instr(original_text, ?) > 0 OR instr(title, ?) > 0",
                    (marker, marker),
                ).fetchall()
        except sqlite3.Error as exc:
            # Copying a live SQLite DB can catch a transaction in progress. Never count this as an empty result.
            raise SnapshotUnavailable("任务数据库正在更新，重试快照") from exc
        rows: list[tuple[str, int, int]] = []
        for task_id, event_id, due_at in records:
            try:
                canonical_id = str(uuid.UUID(task_id))
            except (ValueError, TypeError, AttributeError) as exc:
                raise CheckFailed("测试行含无效任务 ID，停止以避免误清理") from exc
            if canonical_id != task_id:
                raise CheckFailed("测试行任务 ID 格式不受支持，停止以避免误清理")
            self.owned_ids.add(task_id)
            try:
                rows.append((task_id, int(event_id), int(due_at)))
            except (ValueError, TypeError) as exc:
                raise SnapshotUnavailable("测试行时间字段暂不可读") from exc
        return rows


def wait_for(label: str, operation: Callable[[], T], timeout: float, interval: float) -> T:
    deadline = time.monotonic() + timeout
    last_transient = ""
    while True:
        try:
            value = operation()
            if value:
                return value
        except SnapshotUnavailable as exc:
            last_transient = str(exc)
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            suffix = f"；最近状态：{last_transient}" if last_transient else ""
            raise CheckFailed(f"等待超时：{label}{suffix}")
        time.sleep(min(interval, remaining))


def require_one(rows: list[tuple[str, int, int]], label: str) -> None:
    if len(rows) != 1:
        raise CheckFailed(f"{label}：该测试 marker 应有 1 项任务，实际 {len(rows)} 项")


def run_checks(adb: Adb, probe: Probe, positive_marker: str, negative_marker: str,
               timeout: float, interval: float) -> None:
    baseline = wait_for("读取通知处理计数", probe.counters, timeout, interval)
    positive = f"明天18:00前提交测试{positive_marker}实验报告"
    # Each invocation has its own ID; repeat posts use the same ID and exactly the same payload.
    positive_notification_id = int(uuid.uuid4().hex[:7], 16)
    negative_notification_id = positive_notification_id + 1
    adb.post(positive, positive_notification_id)

    def first_import():
        counters = probe.counters()
        rows = probe.rows(positive_marker)
        if len(rows) > 1:
            require_one(rows, "首次通知导入")
        if (counters["notification_count"] > baseline["notification_count"]
                and counters["imported_count"] > baseline["imported_count"]
                and len(rows) == 1 and rows[0][1] > 0 and rows[0][2] > 0):
            return rows
        return None

    first = wait_for("合成通知 → NLS → 任务提取及日历记录", first_import, timeout, interval)
    print("PASS: synthetic fixture 通知被处理，唯一测试任务已保存并获得日历事件 ID", flush=True)

    before_repeat = wait_for("重复通知前的处理计数", probe.counters, timeout, interval)
    adb.post(positive, positive_notification_id)

    def repeat_processed():
        counters = probe.counters()
        if counters["notification_count"] <= before_repeat["notification_count"]:
            return None
        rows = probe.rows(positive_marker)
        require_one(rows, "重复通知去重")
        if rows[0][0] != first[0][0]:
            raise CheckFailed("重复通知更换了测试任务 ID")
        return counters

    wait_for("重复通知确已处理且没有重复建任务", repeat_processed, timeout, interval)
    print("PASS: 重复通知处理计数增加，同一 marker 仍只有 1 项任务", flush=True)

    before_negative = wait_for("反例通知前的处理计数", probe.counters, timeout, interval)
    negative = f"天气不错，祝大家生活愉快 {negative_marker}"
    adb.post(negative, negative_notification_id)

    def negative_processed():
        counters = probe.counters()
        # No zero-row assertion until the notification listener has definitely processed another notification.
        if counters["notification_count"] <= before_negative["notification_count"]:
            return None
        if probe.rows(negative_marker):
            raise CheckFailed("闲聊反例被错误提取为任务")
        require_one(probe.rows(positive_marker), "反例之后原测试任务")
        return counters

    final_counts = wait_for("闲聊反例确已处理且未建任务", negative_processed, timeout, interval)
    print("PASS: 闲聊反例处理计数增加，未新增该反例 marker 的任务", flush=True)
    print("测试期间通知处理计数增量："
          f"{final_counts['notification_count'] - baseline['notification_count']}；"
          f"任务导入计数增量：{final_counts['imported_count'] - baseline['imported_count']}", flush=True)

    # Instrumentation may stop the listener: run it ONLY after all notification delivery assertions.
    adb.instrument("verify_calendar", probe.owned_ids)
    print("PASS: Calendar Provider 实查通过（日历事件存在、未删除且截止时间一致）", flush=True)


def positive_float(value: str) -> float:
    try:
        number = float(value)
    except ValueError as exc:
        raise argparse.ArgumentTypeError("请输入正数") from exc
    if not 0 < number <= 300:
        raise argparse.ArgumentTypeError("必须大于 0 且不超过 300")
    return number


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-s", "--serial", default=os.environ.get("ADB_SERIAL"), help="设备序列号；默认读取 ADB_SERIAL")
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"), help="adb 可执行文件路径")
    parser.add_argument("--timeout", type=positive_float, default=30.0, help="每阶段轮询超时秒数（默认 30）")
    parser.add_argument("--poll-interval", type=positive_float, default=0.4, help="快照轮询间隔秒数（默认 0.4）")
    args = parser.parse_args(argv)
    executable = shutil.which(args.adb)
    if executable is None:
        print("FAIL: 找不到 adb；请设置 PATH 或传入 --adb", file=sys.stderr)
        return 1
    adb = Adb(executable, args.serial)
    positive_marker = "fixture-positive-" + str(uuid.uuid4())
    negative_marker = "fixture-negative-" + str(uuid.uuid4())
    print("来源：synthetic fixture（合成通知）；这项测试不代表真实 QQ / 微信消息已验证。", flush=True)
    failed = False
    with tempfile.TemporaryDirectory(prefix="ustc-notification-check-") as temporary:
        probe = Probe(adb, Path(temporary))
        try:
            run_checks(adb, probe, positive_marker, negative_marker, args.timeout, args.poll_interval)
        except (CheckFailed, SnapshotUnavailable, OSError) as exc:
            failed = True
            print(f"FAIL: {exc}", file=sys.stderr, flush=True)
        except KeyboardInterrupt:
            failed = True
            print("FAIL: 测试被中断，将尝试清理自身测试任务", file=sys.stderr, flush=True)
        finally:
            # A failure can occur after insert but before a complete snapshot; discover only our two UUIDs again.
            for marker in (positive_marker, negative_marker):
                try:
                    # Wrap empty rows so a valid empty snapshot counts as success.
                    wait_for("收集本次测试的清理 ID", lambda m=marker: (probe.rows(m),), min(args.timeout, 5.0), args.poll_interval)
                except (CheckFailed, SnapshotUnavailable, OSError):
                    # Known IDs can still be cleaned; report that discovery was incomplete.
                    failed = True
                    print("FAIL: 无法完整确认本次 marker 的清理 ID，将清理已记录 ID", file=sys.stderr, flush=True)
            try:
                adb.instrument("cleanup", probe.owned_ids)
                print(f"PASS: 已清理本次记录的 {len(probe.owned_ids)} 个测试 task_ids", flush=True)
            except (CheckFailed, SnapshotUnavailable, OSError) as exc:
                failed = True
                print(f"FAIL: 清理未完成：{exc}", file=sys.stderr, flush=True)
                # These are only script-owned IDs, suitable for a narrow manual retry.
                if probe.owned_ids:
                    print("本次测试 task_ids：" + ",".join(sorted(probe.owned_ids)), file=sys.stderr, flush=True)
    if failed:
        return 1
    print("PASS: synthetic fixture → 通知监听 → 提取 → 去重 / 闲聊反例 → 真实日历核对 → 自身任务清理", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
