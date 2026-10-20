#!/usr/bin/env python3
"""Check the periodic background job of the debug Android app on a device or emulator.

1. Optionally (--seed-campus) saves a synthetic campus credential, only on a device without
   any campus login, so the run really starts a campus sync. CAS answers it like an expired
   login: one request to id.ustc.edu.cn, no password. Never use this against a real login.
2. `background_status`: the job is pending with the expected parameters.
3. That instrumentation leaves the notification listener unbound, as a killed process does on
   many phones. The script confirms it is unbound, at once forces the job with
   `cmd jobscheduler run -f`, and waits for the run's record in shared_prefs/background_sync.xml.
4. The run must have reconnected the listener (and, when seeded, run the campus sync). Stock
   Android rebinds a listener by itself about 10 s after its binding died, which phones that
   kill apps do not; the job's component toggle comes about 4 s after it starts. The notification
   service's log (only lines about this app's listener) tells the two apart: a rebind after
   "enabling notification listener" is the toggle's. When the system came first, the script
   tries once more.
5. Cleanup removes the synthetic credential, then forces the job once more so the listener is
   bound again after the cleanup instrumentation.

--check-boot additionally (after step 4) cancels the job, reboots the device and checks that
BootReceiver scheduled it again before anything opens the app. Only on a test device or emulator.

Only status words are printed: no notification text, task titles or account data.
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
import xml.etree.ElementTree as ElementTree


PACKAGE = "cn.edu.ustc.scheduler"
INSTRUMENTATION = f"{PACKAGE}/.DeviceChecks"
LISTENER = f"{PACKAGE}/{PACKAGE}.MessageListener"
JOB_ID = 4101
PREFS = "shared_prefs/background_sync.xml"
RUN_TIMEOUT = 180.0
BOOT_JOB_WAIT = 60.0
REBIND_ATTEMPTS = 2
# Cleanup only needs the listener back in the end; after a reboot the toggle's broadcast is slow.
CLEANUP_LISTENER_WAIT = 60.0
LISTENER_LOG_TAG = "NotificationManagerService$NotificationListeners"
SYNC_RAN = {"SYNCED", "NEED_LOGIN", "FAILED"}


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

    def run(self, args: list[str], timeout: float) -> subprocess.CompletedProcess:
        try:
            return subprocess.run(self.prefix + args, capture_output=True, text=True, encoding="utf-8",
                                  errors="replace", timeout=timeout, check=False)
        except subprocess.TimeoutExpired as exc:
            raise AdbTimeout("ADB 查询或操作超时（未输出设备返回内容）") from exc
        except OSError as exc:
            raise CheckFailed("无法启动 ADB，请检查 PATH 或 --adb") from exc

    def shell(self, args: list[str], timeout: float) -> subprocess.CompletedProcess:
        # Quote device-shell arguments, without invoking a host shell.
        return self.run(["shell", shlex.join(args)], timeout)

    def instrument(self, phase: str) -> subprocess.CompletedProcess:
        return self.shell(["am", "instrument", "-r", "-w", "-e", "phase", phase, INSTRUMENTATION], timeout=30.0)

    def app_running(self) -> bool:
        return self.shell(["pidof", PACKAGE], timeout=8.0).stdout.strip() != ""

    def listener_live(self) -> bool:
        result = self.shell(["dumpsys", "notification"], timeout=15.0)
        if result.returncode != 0:
            raise CheckFailed("通知服务查询失败（未输出通知内容）")
        return listener_live(result.stdout)

    def job_states(self) -> set[str]:
        result = self.shell(["cmd", "jobscheduler", "get-job-state", PACKAGE, str(JOB_ID)], timeout=8.0)
        return job_states(result.stdout)

    def force_job(self) -> None:
        result = self.shell(["cmd", "jobscheduler", "run", "-f", PACKAGE, str(JOB_ID)], timeout=15.0)
        if result.returncode != 0 or "Running job" not in result.stdout:
            raise CheckFailed("cmd jobscheduler run 没有启动后台任务")

    def device_time(self) -> str:
        return self.shell(["date", "+%m-%d %H:%M:%S.000"], timeout=8.0).stdout.strip()

    def listener_log(self, since: str) -> str:
        """The notification service's listener log since [since]; parsed, never printed."""
        result = self.shell(["logcat", "-d", "-T", since, "-s", LISTENER_LOG_TAG], timeout=15.0)
        return result.stdout if result.returncode == 0 else ""

    def cancel_job(self) -> None:
        self.shell(["cmd", "jobscheduler", "cancel", PACKAGE, str(JOB_ID)], timeout=8.0)

    def read_record(self) -> dict[str, str]:
        result = self.run(["exec-out", "run-as", PACKAGE, "cat", PREFS], timeout=8.0)
        return parse_record(result.stdout) if result.returncode == 0 else {}

    def reboot(self, timeout: float) -> None:
        self.run(["reboot"], timeout=30.0)
        self.run(["wait-for-device"], timeout=timeout)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                if self.shell(["getprop", "sys.boot_completed"], timeout=8.0).stdout.strip() == "1":
                    return
            except AdbTimeout:
                pass
            time.sleep(2.0)
        raise CheckFailed("重启后没有在时限内启动完成")


def instrumentation_passed(result: subprocess.CompletedProcess, phase: str) -> bool:
    return (result.returncode == 0 and f"PASS: {phase}" in result.stdout
            and re.search(r"^INSTRUMENTATION_CODE:\s*-1\s*$", result.stdout, re.MULTILINE) is not None
            and "FAIL" not in result.stdout and "INSTRUMENTATION_FAILED" not in result.stderr)


def pass_line(output: str, phase: str) -> str:
    """The phase's own PASS line; it holds only status words and parameters."""
    for line in output.splitlines():
        index = line.find(f"PASS: {phase}")
        if index >= 0:
            return line[index:].strip()
    return f"PASS: {phase}"


def listener_live(output: str) -> bool:
    """True only for this app's listener directly under "Live notification listeners"."""
    target = "ComponentInfo{" + LISTENER + "}"
    section_indent: int | None = None
    for line in output.splitlines():
        stripped = line.strip()
        if not stripped:
            continue
        indent = len(line) - len(line.lstrip())
        if re.fullmatch(r"Live notification listeners \(\d+\):", stripped):
            section_indent = indent
            continue
        if section_indent is None:
            continue
        if indent <= section_indent:
            section_indent = None
            continue
        if stripped.startswith(target + " "):
            return True
    return False


def rebind_source(log: str) -> str:
    """How this app's listener was bound again: "toggle" when the binding followed a package-change
    rebind (the job toggled the component), "system" for the service's own delayed rebind, and
    "unknown" when the log has no such lines (builds without verbose listener logging)."""
    enabling = False
    for line in log.splitlines():
        if "enabling notification listener" in line and "ComponentInfo{" + LISTENER + "}" in line:
            enabling = True
        elif "binding: Intent" in line and f"cmp={PACKAGE}/.MessageListener" in line:
            return "toggle" if enabling else "system"
    return "unknown"


def job_states(output: str) -> set[str]:
    words = set(re.findall(r"[a-z-]+", output.strip().lower()))
    return words & {"pending", "active", "ready", "waiting", "unknown", "deferred", "not-ready"}


def parse_record(xml_text: str) -> dict[str, str]:
    """The job's own prefs: times and outcome names only."""
    try:
        root = ElementTree.fromstring(xml_text)
    except ElementTree.ParseError:
        return {}
    record: dict[str, str] = {}
    for child in root:
        name = child.get("name")
        if name in ("started_at", "finished_at") and child.tag == "long":
            record[name] = child.get("value", "")
        elif name in ("listener", "campus", "mail") and child.tag == "string":
            text = (child.text or "").strip()
            if re.fullmatch(r"[A-Z_]{1,20}", text):
                record[name] = text
    return record


def finished_at(record: dict[str, str]) -> int:
    try:
        return int(record.get("finished_at", "0"))
    except ValueError:
        return 0


def wait_until(predicate, timeout: float, step: float = 1.0) -> bool:
    deadline = time.monotonic() + timeout
    while True:
        try:
            if predicate():
                return True
        except AdbTimeout:
            pass
        if time.monotonic() >= deadline:
            return False
        time.sleep(step)


def require_phase(adb: Adb, report: Reporter, phase: str) -> str:
    result = adb.instrument(phase)
    if not instrumentation_passed(result, phase):
        raise CheckFailed(f"{phase} 未返回 PASS 和 instrumentation code -1")
    line = pass_line(result.stdout, phase)
    report.emit(line)
    return line


def force_run(adb: Adb, report: Reporter, timeout: float) -> dict[str, str]:
    """Forces one run once the instrumentation process has gone, and returns its record."""
    if not wait_until(lambda: not adb.app_running(), 15.0, 0.5):
        raise CheckFailed("instrumentation 结束后应用进程仍在，无法从全新进程运行后台任务")
    before = finished_at(adb.read_record())
    adb.force_job()
    report.emit("PASS: 已用 cmd jobscheduler run -f 启动后台任务")
    record: dict[str, str] = {}

    def done() -> bool:
        nonlocal record
        record = adb.read_record()
        return finished_at(record) > before

    if not wait_until(done, timeout):
        raise CheckFailed("后台任务没有在时限内写下本次运行的记录")
    report.emit("PASS: 后台任务运行结束 listener={} campus={} mail={}".format(
        record.get("listener", "无"), record.get("campus", "无"), record.get("mail", "无")))
    return record


def check_rebind(adb: Adb, report: Reporter, timeout: float) -> dict[str, str]:
    """Forces the job right after an instrumentation left the listener unbound."""
    for attempt in range(1, REBIND_ATTEMPTS + 1):
        if attempt > 1:
            require_phase(adb, report, "background_status")
        if not wait_until(lambda: not adb.app_running(), 15.0, 0.2):
            raise CheckFailed("instrumentation 结束后应用进程仍在，无法从全新进程运行后台任务")
        if adb.listener_live():
            report.emit("INFO: 通知监听已被系统自己重新绑定，再试一次")
            continue
        report.emit("PASS: 通知监听已断开（已授权但未绑定）")
        mark = adb.device_time()
        record = force_run(adb, report, timeout)
        source = rebind_source(adb.listener_log(mark))
        if source == "system" or record.get("listener") == "CONNECTED":
            report.emit("INFO: 系统自己的延时重绑抢在了后台任务前面，再试一次")
            continue
        if record.get("listener") != "RECONNECTED":
            raise CheckFailed("后台任务没有把通知监听重新连上")
        if not wait_until(adb.listener_live, 10.0):
            raise CheckFailed("系统的 Live notification listeners 里没有本应用")
        how = "系统日志显示由组件切换触发" if source == "toggle" else "系统日志里没有重绑来源"
        report.emit(f"PASS: 后台任务重新连上了通知监听（dumpsys 可见，{how}）")
        return record
    raise CheckFailed("每次都是系统自己先重绑了通知监听，没能看到后台任务的重连")


def run_check(adb: Adb, report: Reporter, seed_campus: bool, check_boot: bool, timeout: float = RUN_TIMEOUT) -> int:
    failed = False
    seeded = False
    try:
        report.emit("Running background job check（只输出状态词，不读取通知正文或账号数据）…")
        if seed_campus:
            seeded = True
            require_phase(adb, report, "background_seed_campus")
        require_phase(adb, report, "background_status")
        record = check_rebind(adb, report, timeout)
        if seed_campus:
            if record.get("campus") not in SYNC_RAN:
                raise CheckFailed("合成校园凭据下后台任务没有发起校园同步")
            report.emit("PASS: 后台任务发起了校园同步（合成凭据，结果按过期登录处理）")
        # Last: right after a boot the system delivers broadcasts slowly, and the component toggle's
        # package-change broadcast can then reach the notification service later than its own rebind.
        if check_boot:
            adb.cancel_job()
            if "unknown" not in adb.job_states():
                raise CheckFailed("取消后后台任务仍在，无法验证开机重排")
            report.emit("PASS: 已取消后台任务，准备重启")
            adb.reboot(240.0)
            if not wait_until(lambda: adb.job_states() - {"unknown"} != set(), BOOT_JOB_WAIT, 2.0):
                raise CheckFailed("重启后后台任务没有被 BootReceiver 重新排上")
            report.emit("PASS: 重启后没打开应用，后台任务已重新排上")
    except CheckFailed as exc:
        failed = True
        report.emit(f"FAIL: {exc}")
    except KeyboardInterrupt:
        failed = True
        report.emit("FAIL: 测试中断，将尝试清理")
    finally:
        if seeded:
            try:
                require_phase(adb, report, "background_unseed_campus")
            except CheckFailed as exc:
                failed = True
                report.emit(f"FAIL: {exc}；请再跑一次 background_unseed_campus")
        try:
            # The last instrumentation left the listener unbound; the job binds it again (or finds
            # that the system already did).
            if not adb.listener_live():
                force_run(adb, report, timeout)
                if not wait_until(adb.listener_live, CLEANUP_LISTENER_WAIT):
                    raise CheckFailed("清理后后台任务没有把通知监听重新连上")
                report.emit("PASS: 清理后通知监听已连上")
        except CheckFailed as exc:
            failed = True
            report.emit(f"FAIL: {exc}；打开一次主界面或到系统设置里重新连接")
    if failed:
        return 1
    report.emit("PASS: 后台任务已排上 → 全新进程运行 → 重连通知监听" + (" → 发起校园同步" if seed_campus else "") + " → 清理")
    return 0


def run_timeout(value: str) -> float:
    try:
        number = float(value)
    except ValueError as exc:
        raise argparse.ArgumentTypeError("请输入0到540之间的秒数") from exc
    if not 0 < number <= 540:
        raise argparse.ArgumentTypeError("最多等540秒（后台任务自己在8分钟内结束）")
    return number


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-s", "--serial", default=os.environ.get("ADB_SERIAL"))
    parser.add_argument("--report", default="artifacts/background-device.log")
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--seed-campus", action="store_true", help="没有校园登录时写合成凭据，让本轮真的发起校园同步")
    parser.add_argument("--check-boot", action="store_true", help="取消任务后重启设备，检查开机重排（只在测试设备上用）")
    parser.add_argument("--timeout", type=run_timeout, default=RUN_TIMEOUT, help="每次等后台任务结束的秒数（默认180）")
    args = parser.parse_args(argv)
    try:
        report = Reporter(Path(args.report))
        return run_check(Adb(args.serial, args.adb), report, args.seed_campus, args.check_boot, args.timeout)
    except OSError:
        print("FAIL: 无法写入测试报告（未输出任何设备数据）", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
