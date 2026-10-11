#!/usr/bin/env python3
"""Check the "监听的应用" selection on a debug device.

The debug fixture normally bypasses the selection. Here it is switched to "strict" so it behaves
like any third-party app: first unselected (its task notification must be ignored), then selected
(the same kind of notification must become a task whose source is the app's real label). Only
this run's marker tasks are read and deleted; the selection, strict switch and allowlist are
restored at the end.
"""
from __future__ import annotations

import argparse
import os
import re
import shlex
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
import uuid
from contextlib import closing
from pathlib import Path

PACKAGE = "cn.edu.ustc.scheduler"
INSTRUMENTATION = f"{PACKAGE}/.DeviceChecks"
FIXTURE = f"{PACKAGE}.fixture/.PostReceiver"
LISTENER = f"{PACKAGE}/{PACKAGE}.MessageListener"
TITLE = "自动测试监听应用群"


class Device:
    def __init__(self, adb: str, serial: str):
        self.prefix = [adb, "-s", serial]

    def shell(self, args: list[str], timeout: float = 90) -> str:
        r = subprocess.run(self.prefix + ["shell", shlex.join(args)], capture_output=True, timeout=timeout)
        return r.stdout.decode("utf-8", "replace") + r.stderr.decode("utf-8", "replace")

    def instrument(self, phase: str, extras: dict[str, str]) -> str:
        args = ["am", "instrument", "-r", "-w", "-e", "phase", phase]
        for k, v in extras.items():
            args += ["-e", k, v]
        out = self.shell(args + [INSTRUMENTATION])
        if f"PASS: {phase}" not in out or not re.search(r"INSTRUMENTATION_CODE:\s*-1", out):
            raise RuntimeError(f"{phase} failed: {out[-300:]}")
        return out

    def rebind(self):
        self.shell(["cmd", "notification", "disallow_listener", LISTENER])
        time.sleep(1)
        self.shell(["cmd", "notification", "allow_listener", LISTENER])
        time.sleep(3)

    def post(self, text: str, notification_id: int):
        if "result=0" not in self.shell(["am", "broadcast", "-n", FIXTURE, "--es", "title", TITLE, "--es", "text", text, "--ei", "notification_id", str(notification_id)]):
            raise RuntimeError("fixture broadcast failed")

    def tasks(self, marker: str) -> list[tuple]:
        payload = subprocess.run(self.prefix + ["exec-out", "run-as", PACKAGE, "cat", "databases/scheduler.db"], capture_output=True, timeout=30).stdout
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "s.db"
            path.write_bytes(payload)
            try:
                with closing(sqlite3.connect(path.as_uri() + "?mode=ro&immutable=1", uri=True)) as db:
                    return db.execute("SELECT id, source FROM tasks WHERE instr(original_text, ?) > 0", (marker,)).fetchall()
            except sqlite3.Error:
                return []


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", default=os.environ.get("ADB_SERIAL"), required=os.environ.get("ADB_SERIAL") is None)
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--report", default="artifacts/listen-device.log")
    args = parser.parse_args()
    device = Device(shutil.which(args.adb) or args.adb, args.serial)
    lines: list[str] = []
    failures = 0
    created: list[str] = []

    def say(line: str):
        print(line, flush=True)
        lines.append(line)

    def wait_for(marker: str, seconds: float) -> list[tuple]:
        end = time.time() + seconds
        rows: list[tuple] = []
        while time.time() < end:
            rows = device.tasks(marker)
            if rows:
                break
            time.sleep(1.5)
        return rows

    added_group = False
    try:
        added_group = "added=true" in device.instrument("allowlist_allow", {"title": TITLE})
        say(device.instrument("listen_config", {"strict": "true", "fixture": "off"}).split("stream=", 1)[-1].strip().splitlines()[0])
        device.rebind()
        marker = "LSN" + uuid.uuid4().hex[:8].upper()
        device.post(f"明天18:00前提交自动测试报告 {marker}", 7101)
        rows = wait_for(marker, 8)
        created += [r[0] for r in rows]
        ok = not rows
        say(f"{'PASS' if ok else 'FAIL'}: 未选中的应用 → {len(rows)} 项（应为 0）")
        failures += 0 if ok else 1

        say(device.instrument("listen_config", {"fixture": "on"}).split("stream=", 1)[-1].strip().splitlines()[0])
        device.rebind()
        marker = "LSN" + uuid.uuid4().hex[:8].upper()
        device.post(f"明天18:00前提交自动测试报告 {marker}", 7102)
        rows = wait_for(marker, 15)
        created += [r[0] for r in rows]
        ok = len(rows) == 1 and rows[0][1].startswith("蜗壳 · 测试通知 · ")
        say(f"{'PASS' if ok else 'FAIL'}: 选中的应用 → {len(rows)} 项，来源“{rows[0][1] if rows else '-'}”")
        failures += 0 if ok else 1
    finally:
        if created:
            try:
                device.instrument("cleanup", {"task_ids": ",".join(created)})
                say(f"PASS: 清理 {len(created)} 项测试任务")
            except Exception as error:  # noqa: BLE001
                say(f"FAIL: 清理失败 {error}；任务 ID：{','.join(created)}")
                failures += 1
        device.instrument("listen_config", {"strict": "false", "fixture": "off"})
        if added_group:
            device.instrument("allowlist_remove", {"title": TITLE})
        device.instrument("allowlist_forget_fixture", {})
        say("PASS: 监听设置、白名单和最近出现的群已恢复")
        device.rebind()
        Path(args.report).parent.mkdir(parents=True, exist_ok=True)
        Path(args.report).write_text("\n".join(lines) + "\n", encoding="utf-8")
    say("PASS: listen apps" if failures == 0 else f"FAIL: {failures} 项未通过")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
