#!/usr/bin/env python3
"""Verify synthetic Inbox/MessagingStyle batches on an API 30+ debug phone.

Uses the existing external notification probe; never runs instrumentation until
all listener assertions finish. Only this run's UUID-marked task rows are used,
and cleanup remains restricted to their IDs. No real chat is read or printed.
"""
from __future__ import annotations

import argparse
from datetime import datetime, time as wall_time, timedelta
import importlib.util
import os
from pathlib import Path
import shutil
import sys
import tempfile
import uuid
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

_spec = importlib.util.spec_from_file_location(
    "notification_device_common", Path(__file__).with_name("test-notification-device.py"))
common = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(common)


class BatchAdb(common.Adb):
    def device_zone(self) -> ZoneInfo:
        value = self._run("shell", ["getprop", "persist.sys.timezone"]).decode("utf-8", "replace").strip()
        try:
            return ZoneInfo(value)
        except (ValueError, ZoneInfoNotFoundError) as exc:
            raise common.CheckFailed("无法解析设备时区；需要电脑安装对应的 IANA 时区数据") from exc

    def post_batch(self, mode: str, texts: tuple[str, str], timestamps: tuple[int, int], notification_id: int) -> None:
        args = ["am", "broadcast", "--include-stopped-packages", "-n", common.FIXTURE_RECEIVER,
                "--es", "mode", mode, "--es", "title", "自动测试批量课程群",
                "--es", "text", texts[0], "--es", "text2", texts[1],
                "--el", "timestamp1", str(timestamps[0]), "--el", "timestamp2", str(timestamps[1]),
                "--ei", "notification_id", str(notification_id)]
        output = self._run("shell", args).decode("utf-8", "replace")
        if "Broadcast completed: result=0" not in output:
            raise common.CheckFailed("fixture 批量广播未成功，请先安装支持 inbox/messaging 的测试应用")


def relative_deadline(timestamp_ms: int, zone: ZoneInfo) -> int:
    day = datetime.fromtimestamp(timestamp_ms / 1000, zone).date() + timedelta(days=1)
    return int(datetime.combine(day, wall_time(18), zone).timestamp() * 1000)


def require_rows(rows, count: int, label: str):
    if len(rows) > count:
        raise common.CheckFailed(f"{label}：本次 marker 出现重复任务")
    if len(rows) < count or any(event <= 0 or due <= 0 for _, event, due in rows):
        return None
    if len({row[0] for row in rows}) != count or len({row[1] for row in rows}) != count:
        raise common.CheckFailed(f"{label}：不同任务未对应独立任务/日历 ID")
    return frozenset(rows)


def run_checks(adb: BatchAdb, probe, markers: tuple[str, str, str], zone: ZoneInfo,
               timeout: float, interval: float) -> None:
    noon = datetime.now(zone).replace(hour=12, minute=0, second=0, microsecond=0)
    first_at = int(noon.timestamp() * 1000)
    timestamps = (first_at, first_at + 86_400_000)
    expected_dates = {relative_deadline(value, zone) for value in timestamps}
    if len(expected_dates) != 2:
        raise common.CheckFailed("设备时区的本轮时间样本未跨两个日期")
    ids = (int(uuid.uuid4().hex[:7], 16), int(uuid.uuid4().hex[:7], 16))
    # Distinct notification IDs prevent the two styles from replacing each other.
    if ids[0] == ids[1]:
        ids = (ids[0], ids[1] + 1)
    # Inbox has only notification-level time. Absolute dates keep its repeat check stable at midnight.
    inbox_days = (noon.date() + timedelta(days=1), noon.date() + timedelta(days=2))
    inbox = (f"{inbox_days[0].isoformat()} 18:00前提交测试{markers[0]}报告",
             f"{inbox_days[1].isoformat()} 19:00前提交测试{markers[1]}作业")
    identical = f"明天18:00前提交测试{markers[2]}报告"

    def inbox_rows():
        left = require_rows(probe.rows(markers[0]), 1, "Inbox 第一项")
        right = require_rows(probe.rows(markers[1]), 1, "Inbox 第二项")
        if left is None or right is None:
            return None
        merged = left | right
        return require_rows(list(merged), 2, "Inbox 两项")

    def messaging_rows():
        rows = require_rows(probe.rows(markers[2]), 2, "MessagingStyle 同文异日")
        if rows is not None and {row[2] for row in rows} != expected_dates:
            raise common.CheckFailed("MessagingStyle 截止日未分别以各条消息 timestamp 和设备时区解析")
        return rows

    for mode, texts, notification_id, collect in (
            ("inbox", inbox, ids[0], inbox_rows),
            ("messaging", (identical, identical), ids[1], messaging_rows)):
        before = common.wait_for("读取批量通知前计数", probe.counters, timeout, interval)
        adb.post_batch(mode, texts, timestamps, notification_id)

        def first_processed():
            if probe.counters()["notification_count"] <= before["notification_count"]:
                return None
            return collect()

        original = common.wait_for(f"{mode} 两项任务及日历 ID", first_processed, timeout, interval)
        print(f"PASS: {mode} 保存两项本轮任务并分别获得日历 ID", flush=True)
        before_repeat = common.wait_for("读取重复更新前计数", probe.counters, timeout, interval)
        adb.post_batch(mode, texts, timestamps, notification_id)

        def repeat_processed():
            if probe.counters()["notification_count"] <= before_repeat["notification_count"]:
                return None
            current = collect()
            if current is None:
                return None
            if current != original:
                raise common.CheckFailed(f"{mode} 重复更新改变了本轮任务/日历/截止时间")
            return current

        common.wait_for(f"{mode} 重复更新已处理且未新增任务", repeat_processed, timeout, interval)
        print(f"PASS: {mode} 重复更新已处理，任务/日历/截止时间不变", flush=True)

    print("PASS: MessagingStyle 同一正文、相隔一天 timestamp 得到各自正确的截止日", flush=True)
    if len(probe.owned_ids) != 4:
        raise common.CheckFailed("本轮应只有四项测试任务，停止日历核验")
    adb.instrument("verify_calendar", probe.owned_ids)
    print("PASS: 四项本轮任务均通过真实 Calendar Provider 核验", flush=True)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", default=os.environ.get("ADB_SERIAL"))
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--timeout", type=common.positive_float, default=30.0)
    parser.add_argument("--poll-interval", type=common.positive_float, default=0.4)
    args = parser.parse_args(argv)
    executable = shutil.which(args.adb)
    if executable is None:
        print("FAIL: 找不到 adb；请设置 PATH 或传入 --adb", file=sys.stderr)
        return 1
    adb = BatchAdb(executable, args.serial)
    token = str(uuid.uuid4())
    markers = (f"batch-inbox-a-{token}", f"batch-inbox-b-{token}", f"batch-messaging-{token}")
    print("来源：synthetic fixture 批量通知；不代表真实 QQ/微信已验证。", flush=True)
    failed = False
    with tempfile.TemporaryDirectory(prefix="ustc-batch-notification-") as temporary:
        probe = common.Probe(adb, Path(temporary))
        try:
            run_checks(adb, probe, markers, adb.device_zone(), args.timeout, args.poll_interval)
        except (common.CheckFailed, common.SnapshotUnavailable, OSError) as exc:
            failed = True
            print(f"FAIL: {exc}", file=sys.stderr, flush=True)
        except KeyboardInterrupt:
            failed = True
            print("FAIL: 测试中断，将尝试清理本轮任务", file=sys.stderr, flush=True)
        finally:
            for marker in markers:
                try:
                    common.wait_for("收集本轮清理 ID", lambda m=marker: (probe.rows(m),),
                                    min(args.timeout, 5.0), args.poll_interval)
                except (common.CheckFailed, common.SnapshotUnavailable, OSError):
                    failed = True
                    print("FAIL: 本轮 marker 清理 ID 确认不完整，将清理已记录 ID", file=sys.stderr, flush=True)
            try:
                adb.instrument("cleanup", probe.owned_ids)
                print(f"PASS: 仅清理本轮 {len(probe.owned_ids)} 个测试任务", flush=True)
            except (common.CheckFailed, common.SnapshotUnavailable, OSError) as exc:
                failed = True
                print(f"FAIL: 定向清理未完成：{exc}", file=sys.stderr, flush=True)
                if probe.owned_ids:
                    print("本轮 task_ids：" + ",".join(sorted(probe.owned_ids)), file=sys.stderr)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
