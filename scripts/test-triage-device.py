#!/usr/bin/env python3
"""Run every notification-triage mode on a debug device against a fake AI server on this PC.

The fake server speaks OpenAI Chat Completions, Anthropic Messages, Gemini generateContent and
the Jev decisions API (both /alpha/decisions and /v1/systemone). The device reaches it through
`adb reverse`; the debug build allows cleartext only to 127.0.0.1. Synthetic fixture
notifications go through the real NotificationListener, so each case exercises:
listener -> TriageService -> judge -> TaskStore. Only tasks carrying this run's markers are
read or deleted. At the end the original triage configuration is restored.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shlex
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import uuid
from contextlib import closing
from datetime import datetime, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PACKAGE = "cn.edu.ustc.scheduler"
INSTRUMENTATION = f"{PACKAGE}/.DeviceChecks"
FIXTURE = f"{PACKAGE}.fixture/.PostReceiver"
LISTENER = f"{PACKAGE}/{PACKAGE}.MessageListener"
TITLE = "自动测试识别群"
TASK_WORDS = re.compile("提交|截止|考试|报名")


class FakeAi(BaseHTTPRequestHandler):
    """Decides "task" when the notification text contains a task word. Records every request."""
    seen: list[dict] = []

    def log_message(self, *_):
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = json.loads(self.rfile.read(length) or b"{}")
        auth = self.headers.get("Authorization", "") or self.headers.get("x-api-key", "") or self.headers.get("x-goog-api-key", "")
        path = self.path.split("?")[0]
        text, kind = self._text(path, body)
        FakeAi.seen.append({"path": path, "auth": auth, "kind": kind, "text": text,
                            "model": body.get("model", ""), "prompt_head": self._prompt(path, body)[:20]})
        if "bad-key" in auth:
            return self._send(401, {"error": {"message": "invalid key"}})
        task = bool(TASK_WORDS.search(text))
        marker = (re.search(r"[A-Z]{3}[0-9A-F]{8}", text) or [""])[0]
        due = (datetime.now() + timedelta(days=1)).strftime("%Y-%m-%d") + " 18:00"
        answer = json.dumps({"is_task": task, "tasks": [{"title": f"合成任务 {marker}", "due": due, "priority": "normal", "notes": "fake"}] if task else []},
                            ensure_ascii=False)
        if kind == "openai":
            return self._send(200, {"choices": [{"message": {"role": "assistant", "content": answer}}]})
        if kind == "anthropic":
            return self._send(200, {"content": [{"type": "text", "text": answer}]})
        if kind == "gemini":
            return self._send(200, {"candidates": [{"content": {"parts": [{"text": answer}]}}]})
        if kind == "jev":
            return self._send(200, {"answers": {
                "is_task": {"type": "noul", "noul": 0.92 if task else 0.08},
                "category": {"type": "choice", "choice": "homework" if task else "other", "confidence": 0.8},
                "urgency": {"type": "score", "score": 3.0, "confidence": 0.7}}, "usage": {"cost": 0}})
        return self._send(404, {})

    @staticmethod
    def _prompt(path, body):
        if path.endswith("/chat/completions"):
            return body["messages"][-1]["content"]
        if path.endswith("/messages"):
            return body["messages"][0]["content"]
        if ":generateContent" in path:
            return body["contents"][0]["parts"][0]["text"]
        return ""

    def _text(self, path, body):
        if path.endswith("/alpha/decisions") or path.endswith("/v1/systemone"):
            return body.get("state", {}).get("message", {}).get("text", ""), "jev"
        kind = "openai" if path.endswith("/chat/completions") else "anthropic" if path.endswith("/messages") else "gemini" if ":generateContent" in path else "?"
        prompt = self._prompt(path, body) if kind != "?" else ""
        return prompt.split("通知内容：\n", 1)[-1], kind

    def _send(self, code, payload):
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class Device:
    def __init__(self, adb: str, serial: str):
        self.prefix = [adb, "-s", serial]

    def run(self, *args: str, timeout: float = 60) -> str:
        result = subprocess.run(self.prefix + list(args), capture_output=True, timeout=timeout)
        return result.stdout.decode("utf-8", "replace") + result.stderr.decode("utf-8", "replace")

    def shell(self, args: list[str], timeout: float = 60) -> str:
        return self.run("shell", shlex.join(args), timeout=timeout)

    def instrument(self, phase: str, extras: dict[str, str]) -> str:
        args = ["am", "instrument", "-r", "-w", "-e", "phase", phase]
        for k, v in extras.items():
            args += ["-e", k, v]
        out = self.shell(args + [INSTRUMENTATION], timeout=90)
        if f"PASS: {phase}" not in out or not re.search(r"INSTRUMENTATION_CODE:\s*-1", out):
            raise RuntimeError(f"{phase} failed: {out[-400:]}")
        return out

    def rebind(self):
        self.shell(["cmd", "notification", "disallow_listener", LISTENER])
        time.sleep(1)
        self.shell(["cmd", "notification", "allow_listener", LISTENER])
        time.sleep(3)

    def post(self, text: str, notification_id: int, mail: bool = False):
        out = self.shell(["am", "broadcast", "-n", FIXTURE, "--es", "title", TITLE, "--es", "text", text,
                          "--ei", "notification_id", str(notification_id), "--ez", "mail", str(mail).lower()])
        if "result=0" not in out:
            raise RuntimeError("fixture broadcast failed")

    def tasks(self, marker: str) -> list[tuple]:
        payload = subprocess.run(self.prefix + ["exec-out", "run-as", PACKAGE, "cat", "databases/scheduler.db"], capture_output=True, timeout=30).stdout
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "s.db"
            path.write_bytes(payload)
            try:
                with closing(sqlite3.connect(path.as_uri() + "?mode=ro&immutable=1", uri=True)) as db:
                    return db.execute("SELECT id, title, due_at, notes FROM tasks WHERE instr(original_text, ?) > 0", (marker,)).fetchall()
            except sqlite3.Error:
                return []


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", default=os.environ.get("ADB_SERIAL"), required=os.environ.get("ADB_SERIAL") is None)
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--port", type=int, default=18765)
    parser.add_argument("--report", default="artifacts/triage-device.log")
    args = parser.parse_args()
    adb = shutil.which(args.adb) or args.adb
    device = Device(adb, args.serial)
    report: list[str] = []

    def say(line: str):
        print(line, flush=True)
        report.append(line)

    server = ThreadingHTTPServer(("127.0.0.1", args.port), FakeAi)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    device.run("reverse", f"tcp:{args.port}", f"tcp:{args.port}")
    base = f"http://127.0.0.1:{args.port}"
    created: list[str] = []
    failures = 0
    notification_id = 7000

    cases = [
        ("关键词规则（必须含日期）", {"reset": "true", "mode": "KEYWORD"}, [("task", "明天18:00前提交自动测试报告"), ("chat", "我在开会，晚点回复")], None),
        ("AI · OpenAI 兼容", {"reset": "true", "mode": "LLM", "llm_protocol": "OPENAI", "llm_base": base + "/v1", "llm_model": "fake-model", "llm_key": "fake-key"},
         [("task", "明天18:00前提交自动测试报告"), ("chat", "明天天气不错呀"), ("skip", "哈哈好的收到"),
          ("receipt", "Submission received\nYour assignment was received. Confirmation number: FIX-1234\n原作业明天截止，请提交报告")], "openai"),
        ("AI · Anthropic", {"reset": "true", "mode": "LLM", "llm_protocol": "ANTHROPIC", "llm_base": base, "llm_model": "fake-model", "llm_key": "fake-key"},
         [("task", "后天中午12点前提交自动测试材料")], "anthropic"),
        ("AI · Gemini", {"reset": "true", "mode": "LLM", "llm_protocol": "GEMINI", "llm_base": base, "llm_model": "fake-model", "llm_key": "fake-key"},
         [("task", "明天18:00前提交自动测试报告")], "gemini"),
        ("Jev · OpenRouter", {"reset": "true", "mode": "JEV", "jev_provider": "OPENROUTER", "jev_base": base, "jev_key": "fake-key"},
         [("task", "明天18:00前提交自动测试报告"), ("chat", "明天见啦")], "jev"),
        ("Jev · 博查（/v1/systemone）", {"reset": "true", "mode": "JEV", "jev_provider": "BOCHA", "jev_base": base, "jev_key": "fake-key"},
         [("task", "明天18:00前提交自动测试报告")], "jev"),
        ("AI 密钥错误 → 加密留存，恢复后只导入一次", {"reset": "true", "mode": "LLM", "llm_protocol": "OPENAI", "llm_base": base + "/v1", "llm_model": "fake-model", "llm_key": "bad-key"},
         [("retry", "明天18:00前提交自动测试报告")], "openai"),
    ]
    waiting_marker = None
    added_group = False
    backed_up = False
    try:
        backup = device.instrument("triage_backup", {})
        backed_up = True
        say("已备份当前识别设置：" + backup.split("triage_backup", 1)[-1].strip().splitlines()[0])
        allow = device.instrument("allowlist_allow", {"title": TITLE})
        added_group = "added=true" in allow
        say("测试群白名单：" + ("临时勾选合成测试群" if added_group else "合成测试群原本已允许") + ("（当前为“只收集勾选的群”）" if "mode=SELECTED" in allow else ""))
        for name, extras, posts, expected_kind in cases:
            say(f"== {name}")
            say(device.instrument("triage_config", extras).split("stream=", 1)[-1].strip().splitlines()[0])
            device.rebind()
            before = len(FakeAi.seen)
            markers = []
            for kind, text in posts:
                marker = ("TRG" if kind in ("task", "retry") else "CHT") + uuid.uuid4().hex[:8].upper()
                notification_id += 1
                device.post(f"{text} {marker}", notification_id, mail=kind == "receipt")
                markers.append((kind, marker))
                if kind == "retry":
                    waiting_marker = marker
                time.sleep(1.5)
            for kind, marker in markers:
                deadline = time.time() + (15 if kind == "task" else 8)
                rows = []
                while time.time() < deadline:
                    rows = device.tasks(marker)
                    if rows or kind != "task":
                        if kind == "task":
                            break
                    time.sleep(1.5)
                created += [r[0] for r in rows]
                ok = (len(rows) == 1) if kind == "task" else (len(rows) == 0)
                detail = f"{len(rows)} 项" + (f"，标题“{rows[0][1]}”，{'有' if rows[0][2] else '无'}截止时间，备注“{rows[0][3][:40]}”" if rows else "")
                say(f"{'PASS' if ok else 'FAIL'}: {kind} 通知 → {detail}")
                failures += 0 if ok else 1
            calls = FakeAi.seen[before:]
            if expected_kind:
                kinds = sorted({c["kind"] for c in calls})
                prompts_ok = all(c["prompt_head"].startswith("判断该通知是否是任务日程") for c in calls if c["kind"] != "jev")
                skipped = sum(1 for kind, m in markers if kind == "skip" and not any(m in c["text"] for c in calls))
                receipts = [m for kind, m in markers if kind == "receipt"]
                receipt_calls = sum(any(m in c["text"] for c in calls) for m in receipts)
                if receipts:
                    say(f"{'PASS' if not receipt_calls else 'FAIL'}: 含截止时间的 BB 回执没有发送给识别服务")
                    failures += int(receipt_calls > 0)
                expected_calls = sum(1 for kind, _ in markers if kind not in ("skip", "receipt"))
                ok = kinds == [expected_kind] and len(calls) == expected_calls and prompts_ok and skipped == sum(1 for k, _ in markers if k == "skip")
                say(f"{'PASS' if ok else 'FAIL'}: 假服务器收到 {len(calls)} 次 {kinds} 请求（应为 {expected_calls}），固定提示词 {'正确' if prompts_ok else '不对'}，预筛跳过 {skipped} 条")
                say("    路径/模型/密钥头：" + "; ".join(f"{c['path']} {c['model'] or '-'} {'bad' if 'bad-key' in c['auth'] else 'ok' if c['auth'] else 'none'}" for c in calls))
                failures += 0 if ok else 1
            else:
                ok = len(calls) == 0
                say(f"{'PASS' if ok else 'FAIL'}: 关键词模式没有访问网络（{len(calls)} 次）")
                failures += 0 if ok else 1
            if waiting_marker:
                history = device.instrument("triage_log", {})
                if "AI 接口 | task=false | n=0 | waiting=true" not in history or "改用关键词规则" in history:
                    raise RuntimeError("失败记录必须显示 AI 等待重试")
                device.instrument("retry_fixture", {"marker": waiting_marker})
                say("PASS: 首次失败后原文加密留存，已安排下次重试")
                device.instrument("triage_config", {"llm_key": "fake-key"})
                device.instrument("retry_fixture", {"marker": waiting_marker, "action": "due"})
                run = device.shell(["cmd", "jobscheduler", "run", "-f", PACKAGE, "4117"])
                if "Running job" not in run:
                    raise RuntimeError(f"Android did not start the retry job: {run}")
                deadline = time.monotonic() + 35
                while time.monotonic() < deadline:
                    rows = device.tasks(waiting_marker)
                    if rows:
                        break
                    time.sleep(0.5)
                device.instrument("retry_fixture", {"marker": waiting_marker, "action": "finished"})
                created += [row[0] for row in rows]
                ok = len(rows) == 1 and waiting_marker in rows[0][1]
                say(f"{'PASS' if ok else 'FAIL'}: 进程重启后系统后台重试，生成 {len(rows)} 项任务并移除队列记录")
                failures += 0 if ok else 1
                waiting_marker = None
            log = device.instrument("triage_log", {})
            for line in log.splitlines():
                if line.startswith("LOG ") or "stream=LOG" in line:
                    say("    " + line.split("LOG ", 1)[-1][:160])
    finally:
        if waiting_marker:
            try:
                device.instrument("retry_fixture", {"marker": waiting_marker, "action": "discard"})
            except RuntimeError:
                pass
        if created:
            try:
                device.instrument("cleanup", {"task_ids": ",".join(created)})
                say(f"PASS: 清理本轮 {len(created)} 项测试任务")
            except Exception as error:  # noqa: BLE001
                say(f"FAIL: 清理失败 {error}")
                failures += 1
        if added_group:
            try:
                device.instrument("allowlist_remove", {"title": TITLE})
                say("PASS: 已取消勾选合成测试群，白名单恢复原状")
            except Exception as error:  # noqa: BLE001
                say(f"FAIL: 恢复白名单失败 {error}")
                failures += 1
        try:
            out = device.instrument("allowlist_forget_fixture", {})
            say("PASS: 已从“最近出现的群”里删掉合成测试群（" + (re.search(r"removed=\d+", out) or ["?"])[0] + "）")
        except Exception as error:  # noqa: BLE001
            say(f"FAIL: 清理最近出现的群失败 {error}")
            failures += 1
        try:
            if backed_up:
                out = device.instrument("triage_restore", {})
                say("PASS: 识别设置已恢复为测试前的状态：" + out.split("triage_restore", 1)[-1].strip().splitlines()[0])
            else:
                device.instrument("triage_config", {"reset": "true"})
                say("PASS: 没有备份，识别设置已恢复为关键词规则、无密钥")
        except Exception as error:  # noqa: BLE001
            say(f"FAIL: 恢复设置失败 {error}")
            failures += 1
        device.rebind()
        device.run("reverse", "--remove", f"tcp:{args.port}")
        server.shutdown()
        Path(args.report).parent.mkdir(parents=True, exist_ok=True)
        Path(args.report).write_text("\n".join(report) + "\n", encoding="utf-8")
    say("PASS: all triage cases" if failures == 0 else f"FAIL: {failures} 项未通过")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
